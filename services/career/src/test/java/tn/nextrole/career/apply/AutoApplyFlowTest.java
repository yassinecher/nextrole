package tn.nextrole.career.apply;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tn.nextrole.platform.test.ServiceIntegrationTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * « Candidatures automatiques » against stubs of account (the Gmail) and ai: what is needed before it starts, the search that
 * prepares and leaves aside, what the person decides, the plan, what leaves and with which files, the report, and the failures.
 * No mail leaves, no AI is called and no company's site is read.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class AutoApplyFlowTest extends ServiceIntegrationTest {

    private static final String PATH = "/api/career/auto-apply";
    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");
    private static final String CONNECTED = "{\"available\":true,\"connected\":true,\"broken\":false,\"sentToday\":0,\"dailyLimit\":20}";
    private static final String NOT_CONNECTED = "{\"available\":true,\"connected\":false,\"broken\":false,\"sentToday\":0,\"dailyLimit\":20}";
    private static final Pattern NUMBERED = Pattern.compile("(?m)^(\\d+)\\. .*? · (.+)$");
    private static final Pattern COMPANY = Pattern.compile("(?m)^Company: (.+)$");

    /** What the AI was asked: the bearer, then the body. */
    private static final List<String> ASKED = new CopyOnWriteArrayList<>();
    /** One sentence the AI adds to the letter for a company (« 503 »: it does not answer, « - »: it writes nothing usable). */
    private static final Map<String, String> LETTERS = new ConcurrentHashMap<>();
    /** What the AI thinks of a company's offer (0 to 100; below 40 it is left aside); 80 for the others. */
    private static final Map<String, Integer> FIT = new ConcurrentHashMap<>();
    /** The mails given to account. */
    private static final List<JsonNode> MAILS = new CopyOnWriteArrayList<>();
    /** What account answers for an address: « 409 gmail_reconnect »; the others are sent. */
    private static final Map<String, String> REFUSED = new ConcurrentHashMap<>();
    private static final Set<String> WITH_GMAIL = ConcurrentHashMap.newKeySet();
    private static final HttpServer STUB = stub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database(registry, "career");
        String base = "http://localhost:" + STUB.getAddress().getPort();
        registry.add("nextrole.career.ai-url", () -> base);
        registry.add("nextrole.career.account-url", () -> base);
        registry.add("career.search.auto-when-empty", () -> "false");
        registry.add("career.apify.token", () -> "");
        // Only what the offers say: no company's site is read
        registry.add("career.contacts.look", () -> "false");
        // The clock is the test's: it calls runDue, leave and reports itself
        for (String timer : List.of("first-check", "every", "first-sending", "sending-every", "first-report", "report-every")) {
            registry.add("career.auto-apply." + timer, () -> "PT24H");
        }
    }

    @AfterAll
    static void stop() {
        STUB.stop(0);
    }

    @Autowired
    AutoApplyService service;
    @Autowired
    Sendings sendings;
    @Autowired
    AutoApplyRepository repo;
    @Autowired
    Rls rls;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    List<EventHandler> handlers;

    @BeforeEach
    void clean() {
        ASKED.clear();
        LETTERS.clear();
        FIT.clear();
        MAILS.clear();
        REFUSED.clear();
    }

    /** The offers are shared by every test of the service: none stays, and nobody is left due for a run. */
    @AfterEach
    void removeOffers() {
        rls.asSystem(() -> {
            jdbc.sql("delete from career.jobs where key like 'auto:%'").update();
            jdbc.sql("delete from career.company_sites where key in ('red tic', 'sucre sale')").update();
            jdbc.sql("update career.auto_apply set enabled = false").update();
        });
    }

    @Test
    void nothingStartsWithoutWhatItNeeds() throws IOException {
        UUID sarra = UUID.randomUUID();
        String token = bearer(sarra, "candidate", "career", "ai");
        assertThat(get(PATH, null).statusCode()).isEqualTo(401);

        JsonNode first = read(get(PATH, token));
        assertThat(first.get("settings").get("enabled").asBoolean()).isFalse();
        assertThat(first.get("settings").get("mode").asString()).as("the person reads each mail first").isEqualTo("review");
        assertThat(first.get("settings").get("cvMode").asString()).isEqualTo("tailored");
        assertThat(first.get("missing").toString()).isEqualTo("[\"gmail\",\"cv\",\"keywords\"]");
        assertThat(first.get("nextRunAt").isNull()).isTrue();
        assertThat(read(get(PATH + "/items", token))).isEmpty();
        assertThat(read(get(PATH + "/left", token))).isEmpty();
        assertThat(read(get(PATH + "/overview", token)).get("prepared").asInt()).isZero();

        // Off, it is saved as typed (cleaned); on, it says what is missing
        JsonNode saved = read(put(PATH, settings(false, "review", 3, "Fleuriste", " fleuriste  ", "x"), token));
        assertThat(saved.get("settings").get("keywords").toString()).isEqualTo("[\"Fleuriste\"]");
        var early = put(PATH, settings(true, "review", 3, "Fleuriste").put("cvMode", "file"), token);
        assertThat(early.statusCode()).isEqualTo(409);
        assertThat(read(early).get("error").asString()).isEqualTo("auto_apply_not_ready");
        assertThat(read(early).get("message").asString())
                .isEqualTo("Avant de commencer : connectez votre Gmail, créez votre CV dans Profil et CV, ajoutez votre CV en PDF.");
        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(409);
        ObjectNode good = settings(false, "review", 3, "Fleuriste");
        for (ObjectNode bad : List.of(settings(false, "now", 3, "Fleuriste"), settings(false, "auto", 11, "Fleuriste"), settings(false, "auto", 0, "Fleuriste"),
                good.deepCopy().put("hours", "night"), good.deepCopy().put("perCompany", 10), good.deepCopy().put("cvMode", "none"),
                good.deepCopy().put("timezone", "Mars/Nord"), good.deepCopy().put("fromHour", 16).put("toHour", 17), good.deepCopy().put("toHour", 23),
                (ObjectNode) good.deepCopy().set("days", JSON.createArrayNode()), (ObjectNode) good.deepCopy().set("days", JSON.createArrayNode().add(9)))) {
            assertThat(put(PATH, bad, token).statusCode()).as(bad.toString()).isEqualTo(400);
        }

        // Their own PDF: a real one of a reasonable size
        assertThat(refusedPdf("Bonjour".getBytes(StandardCharsets.UTF_8), token)).isEqualTo("not_a_pdf");
        assertThat(refusedPdf("%PDF-1.7 then nothing".getBytes(StandardCharsets.UTF_8), token)).isEqualTo("pdf_unreadable");
        assertThat(refusedPdf(pdf(11), token)).isEqualTo("pdf_pages");
        assertThat(refusedPdf(new byte[2 * 1024 * 1024 + 1], token)).isEqualTo("pdf_too_big");
        assertThat(get(PATH + "/cv", token).statusCode()).isEqualTo(404);
        JsonNode withPdf = read(upload(PATH + "/cv", "file", "C:\\Docs\\CV Sarra.PDF", pdf(1), token));
        assertThat(withPdf.get("cvPdf").get("name").asString()).isEqualTo("CV Sarra.pdf");
        var file = get(PATH + "/cv", token);
        assertThat(file.statusCode()).isEqualTo(200);
        assertThat(file.headers().firstValue("Content-Type").orElse("")).isEqualTo("application/pdf");
        assertThat(file.headers().firstValue("Content-Disposition").orElse("")).startsWith("attachment").contains("Sarra.pdf");
        String nour = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        assertThat(get(PATH + "/cv", nour).statusCode()).as("their own CV only").isEqualTo(404);

        // Everything is there: it can start; with a CV made for each offer, their PDF is not needed any more
        WITH_GMAIL.add(sarra.toString());
        createCv(token);
        JsonNode on = read(put(PATH, settings(true, "review", 3, "Fleuriste").put("cvMode", "file"), token));
        assertThat(on.get("settings").get("enabled").asBoolean()).isTrue();
        assertThat(on.get("missing")).isEmpty();
        assertThat(on.get("nextRunAt").isNull()).isFalse();
        assertThat(read(delete(PATH + "/cv", token)).get("settings").get("enabled").asBoolean()).as("nothing leaves without a CV").isFalse();
        read(put(PATH, settings(true, "review", 3, "Fleuriste"), token));
        assertThat(read(delete(PATH + "/cv", token)).get("settings").get("enabled").asBoolean()).isTrue();

        // A job chosen in « Mes métiers » is enough to search
        assertThat(read(put(PATH, settings(false, "review", 3), token)).get("missing").toString()).isEqualTo("[\"keywords\"]");
        rls.asSystem(() -> jdbc.sql("insert into career.paths (user_id, key, title, status, analysis) values (?, 'fleuriste', 'Fleuriste', 'chosen', "
                + "cast('{\"keywords\":[\"Fleuriste\",\"Art floral\"],\"needs\":[]}' as jsonb))").param(sarra).update());
        JsonNode chosen = read(get(PATH, token));
        assertThat(chosen.get("missing")).isEmpty();
        assertThat(chosen.get("jobs").toString()).contains("Fleuriste", "Art floral");
    }

    @Test
    void theApplicationsWaitForThePerson() throws Exception {
        offer("alpha", "Fleuriste", "Alpha Fleurs SARL", 1, "Envoyez votre candidature à rh@alpha-fleurs.test avant vendredi.");
        offer("alpha2", "Fleuriste de mariage", "ALPHA FLEURS Tunisie", 2, "Écrivez à recrutement@alpha-mariage.test.");
        offer("beta", "Fleuriste", "Beta Jardins", 3, "Nos bureaux sont à Tunis. Contact : info@beta-jardins.test");
        offer("gamma", "Fleuriste", "Gamma Roses", 4, "Postulez sur notre site.");
        offer("delta", "Fleuriste", "Delta Plantes", 5, "Message automatique : noreply@delta-plantes.test");
        offer("alpha3", "Fleuriste (H/F)", "Alpha Fleurs", 6, "Même poste, publié ailleurs : rh@alpha-fleurs.test");
        offer("stage", "Stage fleuriste", "Epsilon", 1, "Envoyez votre CV à rh@epsilon.test");
        offer("old", "Fleuriste", "Vieux Bouquets", 20, "Envoyez votre CV à rh@vieux-bouquets.test");
        offer("far", "Soudeur", "Acier Nord", 1, "Envoyez votre CV à rh@acier-nord.test");
        UUID sarra = ready();
        String token = bearer(sarra, "candidate", "career", "ai");
        assertThat(put(PATH, settings(false, "review", 3, "Fleuriste"), token).statusCode()).isEqualTo(200);

        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(202);
        JsonNode view = ended(token);
        assertThat(view.get("lastResult").get("status").asString()).as(view.toString()).isEqualTo("done");
        assertThat(counts(view)).as("the best of each company before the second of any").isEqualTo("offers 3, review 2, site 1, planned 0, failed 0");
        assertThat(view.get("waiting").asInt()).isEqualTo(3);
        assertThat(MAILS).as("nothing leaves before the person says so").isEmpty();
        assertThat(told(sarra)).containsExactly("auto_apply_review 3");

        // The offers are read in one call, then each gets its CV (two calls at once) and its words: in the person's name, with a
        // token good for ai only, and never their contact details. A letter under the score is written once more, told what is
        // missing; a version that is not better is put back.
        assertThat(ASKED.stream().map(AutoApplyFlowTest::task).toList()).containsExactly("apply.select", "cv.offer", "cv.offer", "apply.package",
                "apply.package", "cv.offer", "cv.offer", "apply.package", "apply.package", "cv.offer", "cv.offer", "apply.package", "apply.package");
        assertThat(ASKED.stream().filter(c -> c.contains("apply.package") && c.contains("DEMANDES DU CANDIDAT")).toList()).hasSize(3)
                .allSatisfy(c -> assertThat(c).contains("La lettre doit faire au moins 180 mots"));
        assertThat(ASKED).allSatisfy(call -> {
            String claims = new String(Base64.getUrlDecoder().decode(call.split("[ .]")[2]), StandardCharsets.UTF_8);
            assertThat(claims).contains("\"aud\":\"ai\"", sarra.toString());
            assertThat(call).doesNotContain("sarra@example.test", "20 000 000");
        });

        // What was left aside says why; the same position published twice is one, and an offer about something else is not named
        JsonNode left = read(get(PATH + "/left", token));
        assertThat(left.valueStream().map(l -> l.get("company").asString() + " " + l.get("reason").asString()).sorted().toList())
                .containsExactly("Epsilon student");
        JsonNode run = read(get(PATH + "/runs", token)).get(0);
        assertThat(run.get("byPerson").asBoolean()).isTrue();
        assertThat(run.get("result").get("judged").asInt()).isGreaterThanOrEqualTo(7);

        // Two mails ready, the one to an unclear address marked; one letter for an offer without an address
        JsonNode items = read(get(PATH + "/items", token));
        assertThat(items).hasSize(3);
        JsonNode alpha = of(items, "Alpha Fleurs SARL");
        assertThat(alpha.get("channel").asString()).isEqualTo("mail");
        assertThat(alpha.get("status").asString()).isEqualTo("review");
        assertThat(alpha.get("to").asString()).isEqualTo("rh@alpha-fleurs.test");
        assertThat(alpha.get("subject").asString()).isEqualTo("Candidature : Fleuriste – Sarra Mansour");
        assertThat(alpha.get("body").asString()).startsWith("Bonjour,").endsWith("Cordialement,\n\nSarra Mansour\n+216 20 000 000");
        assertThat(alpha.get("letter").asString()).startsWith("Madame, Monsieur,").contains("Alpha Fleurs").endsWith("Cordialement,\n\nSarra Mansour");
        assertThat(alpha.get("checkWords")).isEmpty();
        assertThat(alpha.get("error").isNull()).isTrue();
        assertThat(alpha.get("fit").get("why").asString()).isEqualTo("Ce poste suit votre parcours.");
        assertThat(alpha.get("contact").get("source").asString()).isEqualTo("offer");
        assertThat(alpha.get("contact").get("url").asString()).isEqualTo("https://jobs.example.test/alpha");
        assertThat(alpha.get("contact").get("status").asString()).isEqualTo("published");
        JsonNode beta = of(items, "Beta Jardins");
        assertThat(beta.get("error").asString()).isEqualTo("check_address");
        JsonNode gamma = of(items, "Gamma Roses");
        assertThat(gamma.get("channel").asString()).isEqualTo("site");
        assertThat(gamma.get("to").isNull()).isTrue();
        assertThat(gamma.get("body").asString()).startsWith("Madame, Monsieur,");
        assertThat(stages(token)).isEqualTo("Alpha Fleurs SARL to_send, Beta Jardins to_send, Gamma Roses to_send");

        // The files as they will leave: the CV made for this offer and the letter
        assertThat(pdfText(item(alpha, "/cv.pdf"), token)).contains("Sarra", "Spring Boot");
        assertThat(pdfText(item(alpha, "/letter.pdf"), token)).contains("Alpha Fleurs SARL", "Madame, Monsieur,");

        // Nobody else sees them or acts on them
        String nour = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        assertThat(read(get(PATH + "/items", nour))).isEmpty();
        assertThat(get(item(alpha, "/cv.pdf"), nour).statusCode()).isEqualTo(404);
        for (String what : List.of("/send", "/approve", "/hold", "/skip", "/bounced")) {
            assertThat(post(item(alpha, what), Map.of(), nour).statusCode()).as(what).isEqualTo(404);
        }
        assertThat(post(PATH + "/items/approve", Map.of("ids", List.of(alpha.get("id").asString())), nour).statusCode()).isEqualTo(404);
        assertThat(post(item(gamma, "/applied"), Map.of(), nour).statusCode()).isEqualTo(404);

        // The person changes the words: what they state and the CV does not show is marked, the rest is left alone
        assertThat(read(put(item(alpha, ""), Map.of("to", "rh at alpha"), token)).get("error").asString()).isEqualTo("bad_address");
        JsonNode edited = read(put(item(alpha, ""), Map.of("to", " Amira.RH@alpha-fleurs.test ", "subject", "Fleuriste\r\nBcc: x@y.test",
                "body", "Bonjour,\r\n\r\nJe connais Kubernetes."), token));
        assertThat(edited.get("to").asString()).isEqualTo("amira.rh@alpha-fleurs.test");
        assertThat(edited.get("subject").asString()).as("one line").isEqualTo("Fleuriste Bcc: x@y.test");
        assertThat(edited.get("body").asString()).isEqualTo("Bonjour,\n\nJe connais Kubernetes.");
        assertThat(edited.get("checkWords").toString()).contains("Kubernetes");
        assertThat(edited.get("contact").get("source").asString()).isEqualTo("person");
        assertThat(edited.get("letter").asString()).isEqualTo(alpha.get("letter").asString());

        // « Approuver »: a moment in the working hours of a working day, and the person can still take it back
        JsonNode planned = read(post(item(alpha, "/approve"), Map.of("body", "Bonjour,\n\nVoici ma candidature."), token));
        assertThat(planned.get("status").asString()).as(planned.toString()).isEqualTo("planned");
        assertThat(planned.get("approvedAt").isNull()).isFalse();
        assertThat(planned.get("checkWords")).isEmpty();
        ZonedDateTime at = at(planned);
        assertThat(at.getDayOfWeek()).isNotIn(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
        assertThat(at.getHour()).isBetween(9, 16);
        assertThat(at).isAfter(ZonedDateTime.now());
        assertThat(read(post(item(alpha, "/hold"), Map.of(), token)).get("status").asString()).isEqualTo("review");
        assertThat(post(item(alpha, "/hold"), Map.of(), token).statusCode()).isEqualTo(409);
        JsonNode two = read(post(PATH + "/items/approve", Map.of("ids", List.of(alpha.get("id").asString(), beta.get("id").asString(),
                gamma.get("id").asString())), token));
        assertThat(two).as("the mails only").hasSize(2);
        assertThat(Math.abs(Duration.between(at(two.get(0)), at(two.get(1))).toMinutes())).isGreaterThanOrEqualTo(SendPlan.APART);
        assertThat(MAILS).isEmpty();

        // Its moment comes: not on a closed day, not when it is already late, then once
        AutoApplyRepository.Item due = row(alpha);
        sendings.leave(due, due.sendAt().atZoneSameInstant(TUNIS).with(java.time.temporal.TemporalAdjusters.next(DayOfWeek.SUNDAY)));
        sendings.leave(due, due.sendAt().atZoneSameInstant(TUNIS).plusMinutes(50));
        assertThat(MAILS).isEmpty();
        assertThat(row(alpha).status()).isEqualTo("planned");
        due = row(alpha);
        sendings.leave(due, due.sendAt().atZoneSameInstant(TUNIS));
        sendings.leave(due, due.sendAt().atZoneSameInstant(TUNIS));
        assertThat(MAILS).hasSize(1);
        JsonNode mail = MAILS.getFirst();
        assertThat(mail.get("userId").asString()).isEqualTo(sarra.toString());
        assertThat(mail.get("purpose").asString()).isEqualTo("application");
        assertThat(mail.get("to").asString()).isEqualTo("amira.rh@alpha-fleurs.test");
        assertThat(mail.get("text").asString()).isEqualTo("Bonjour,\n\nVoici ma candidature.");
        assertThat(mail.get("attachments").valueStream().map(a -> a.get("name").asString()).toList())
                .containsExactly("CV - Sarra Mansour.pdf", "Lettre - Sarra Mansour.pdf");
        assertThat(text(Base64.getDecoder().decode(mail.get("attachments").get(0).get("base64").asString()))).contains("Sarra", "Spring Boot");
        assertThat(row(alpha).status()).isEqualTo("sent");
        assertThat(read(post(item(alpha, "/send"), Map.of(), token)).get("error").asString()).isEqualTo("already_decided");
        assertThat(read(get("/api/career/applications/" + alpha.get("applicationId").asString(), token)).get("events").toString())
                .contains("Candidature envoyée depuis votre Gmail à amira.rh@alpha-fleurs.test");
        assertThat(pdfText(item(alpha, "/cv.pdf"), token)).as("what left can still be read").contains("Sarra");

        // « Envoyer maintenant », « Passer » and « J’ai postulé »
        assertThat(read(post(item(beta, "/send"), Map.of("letter", ""), token)).get("status").asString()).isEqualTo("sent");
        assertThat(MAILS.getLast().get("attachments")).as("without the letter").hasSize(1);
        assertThat(get(item(beta, "/letter.pdf"), token).statusCode()).isEqualTo(404);
        assertThat(post(item(beta, "/skip"), Map.of(), token).statusCode()).isEqualTo(409);
        assertThat(read(post(item(gamma, "/send"), Map.of(), token)).get("error").asString()).isEqualTo("not_a_mail");
        assertThat(read(post(item(gamma, "/applied"), Map.of(), token)).get("status").asString()).isEqualTo("sent");
        assertThat(post(item(gamma, "/applied"), Map.of(), token).statusCode()).isEqualTo(409);
        assertThat(stages(token)).isEqualTo("Alpha Fleurs SARL sent, Beta Jardins sent, Gamma Roses sent");

        // The report, once the day is quiet: what left, to whom, with which CV; never twice
        sendings.reports();
        assertThat(told(sarra)).containsExactly("auto_apply_review 3");
        rls.asSystem(() -> jdbc.sql("update career.auto_apply_items set sent_at = sent_at - interval '1 hour' where user_id = ?").param(sarra).update());
        sendings.reports();
        sendings.reports();
        assertThat(told(sarra)).containsExactly("auto_apply_review 3", "auto_apply_sent 3");
        JsonNode report = lastReport(sarra);
        assertThat(report).hasSize(3);
        JsonNode line = report.valueStream().filter(r -> "Alpha Fleurs SARL".equals(r.get("company").asString())).findFirst().orElseThrow();
        assertThat(line.get("title").asString()).isEqualTo("Fleuriste");
        assertThat(line.get("status").asString()).isEqualTo("sent");
        assertThat(line.get("to").asString()).isEqualTo("amira.rh@alpha-fleurs.test");
        assertThat(line.get("url").asString()).isEqualTo("https://jobs.example.test/alpha");
        assertThat(line.get("cv").asString()).isEqualTo("tailored");
        assertThat(line.get("letter").asBoolean()).isTrue();

        // The mail came back: that address is closed for this person, another one is asked
        JsonNode back = read(post(item(alpha, "/bounced"), Map.of(), token));
        assertThat(back.get("status").asString()).isEqualTo("review");
        assertThat(back.get("error").asString()).isEqualTo("bounced");
        assertThat(read(post(item(alpha, "/approve"), Map.of(), token)).get("error").asString()).isEqualTo("bounced_address");
        assertThat(read(post(item(alpha, "/send"), Map.of("to", "rh@alpha-fleurs.test"), token)).get("status").asString()).isEqualTo("sent");

        // The day is full; tomorrow the second position of Alpha and the last company come, and no position comes twice
        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(202);
        assertThat(ended(token).get("lastResult").get("reason").asString()).isEqualTo("day_full");
        rls.asSystem(() -> jdbc.sql("update career.auto_apply_items set created_at = created_at - interval '1 day' where user_id = ?").param(sarra).update());
        ASKED.clear();
        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(202);
        assertThat(counts(ended(token))).isEqualTo("offers 2, review 1, site 1, planned 0, failed 0");
        assertThat(ASKED.stream().map(AutoApplyFlowTest::task).filter("apply.select"::equals)).as("what was read yesterday is not read again").isEmpty();
        items = read(get(PATH + "/items", token));
        assertThat(of(items, "Delta Plantes").get("channel").asString()).as("noreply@ takes no mail").isEqualTo("site");
        assertThat(of(items, "ALPHA FLEURS Tunisie").get("title").asString()).isEqualTo("Fleuriste de mariage");

        // Whole history
        JsonNode overview = read(get(PATH + "/overview", token));
        assertThat(overview.get("prepared").asInt()).isEqualTo(5);
        assertThat(overview.get("sent").asInt()).isEqualTo(3);
        assertThat(overview.get("waiting").asInt()).isEqualTo(2);
        assertThat(overview.get("contacted").valueStream().map(c -> c.get("name").asString()).toList())
                .containsExactlyInAnyOrder("Alpha Fleurs SARL", "Beta Jardins", "Gamma Roses");
        assertThat(overview.get("days")).hasSize(28);

        // One offer chosen by hand, whatever the search said of it
        UUID far = rls.asSystem(() -> jdbc.sql("select id from career.jobs where key = 'auto:far'").query(UUID.class).single());
        JsonNode byHand = read(post(PATH + "/offers/" + far, Map.of(), token));
        assertThat(byHand.get("status").asString()).as(byHand.toString()).isEqualTo("review");
        assertThat(byHand.get("to").asString()).isEqualTo("rh@acier-nord.test");
        assertThat(read(post(PATH + "/offers/" + far, Map.of(), token)).get("error").asString()).isEqualTo("already_prepared");
        assertThat(post(PATH + "/offers/" + UUID.randomUUID(), Map.of(), token).statusCode()).isEqualTo(404);

        // « Passer »
        assertThat(read(post(item(byHand, "/skip"), Map.of(), token)).get("status").asString()).isEqualTo("skipped");
        assertThat(stages(token)).contains("Acier Nord dropped");
        // « Remettre en attente », then skipped again: nothing is lost
        assertThat(read(post(item(byHand, "/restore"), Map.of(), token)).get("status").asString()).isEqualTo("review");
        assertThat(stages(token)).contains("Acier Nord to_send");
        assertThat(post(item(byHand, "/restore"), Map.of(), token).statusCode()).isEqualTo(409);
        assertThat(read(post(item(byHand, "/skip"), Map.of(), token)).get("status").asString()).isEqualTo("skipped");

        // One run at a time
        rls.asSystem(() -> jdbc.sql("update career.auto_apply set running_since = now() where user_id = ?").param(sarra).update());
        assertThat(read(get(PATH, token)).get("running").asBoolean()).isTrue();
        assertThat(read(post(PATH + "/run", Map.of(), token)).get("error").asString()).isEqualTo("auto_apply_running");

        // A closed account leaves nothing
        EventHandler deleted = handlers.stream().filter(h -> h.type().equals(Event.Types.USER_DELETED)).findFirst().orElseThrow();
        rls.asSystem(() -> deleted.handle(new Event(UUID.randomUUID(), Event.Types.USER_DELETED, OffsetDateTime.now(),
                JSON.readTree("{\"userId\":\"" + sarra + "\"}"))));
        assertThat(rls.asSystem(() -> jdbc.sql("select (select count(*) from career.auto_apply where user_id = :u) "
                + "+ (select count(*) from career.auto_apply_items where user_id = :u) + (select count(*) from career.auto_apply_runs where user_id = :u) "
                + "+ (select count(*) from career.auto_apply_seen where user_id = :u)").param("u", sarra).query(Integer.class).single())).isZero();
    }

    @Test
    void automaticSendingKeepsWhatMustBeChecked() {
        offer("un", "Soudeur", "Acier Un", 1, "Envoyez votre CV à rh@acier-un.test");
        offer("deux", "Soudeur", "Acier Deux", 2, "Contact : info@acier-deux.test");
        offer("trois", "Soudeur", "Acier Trois", 3, "Envoyez votre CV à rh@acier-trois.test");
        offer("quatre", "Soudeur", "Acier Quatre", 4, "Envoyez votre CV à rh@acier-quatre.test");
        offer("cinq", "Soudeur", "Acier Cinq", 5, "Envoyez votre CV à rh@acier-cinq.test");
        offer("six", "Welder", "Steel Six", 6, "Send your resume to jobs@steel-six.test. We are looking for a person who will work with the team in the shop.");
        offer("sept", "Soudeur", "Formations Sept", 7, "Envoyez votre CV à rh@formations-sept.test. Vous vendez nos formations de soudeur.");
        LETTERS.put("Acier Trois", "Je pratique Kubernetes depuis 8 ans.");
        LETTERS.put("Acier Cinq", "-");
        FIT.put("Formations Sept", 15);
        UUID sarra = ready();
        String token = bearer(sarra, "candidate", "career", "ai");
        assertThat(put(PATH, settings(false, "auto", 10, "Soudeur", "Welder"), token).statusCode()).isEqualTo(200);

        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(202);
        JsonNode view = ended(token);
        assertThat(view.get("lastResult").get("status").asString()).as(view.toString()).isEqualTo("done");
        assertThat(counts(view)).isEqualTo("offers 6, review 2, site 0, planned 3, failed 1");
        assertThat(view.get("planned").asInt()).isEqualTo(3);
        assertThat(told(sarra)).containsExactly("auto_apply_review 2");
        assertThat(MAILS).as("planned in working hours, not sent at once").isEmpty();

        JsonNode items = read(get(PATH + "/items", token));
        assertThat(items).hasSize(5);
        JsonNode un = of(items, "Acier Un");
        assertThat(un.get("status").asString()).isEqualTo("planned");
        assertThat(un.get("approvedAt").isNull()).as("by « Envoi automatique », not by a click").isTrue();
        assertThat(of(items, "Acier Deux").get("error").asString()).isEqualTo("check_address");
        assertThat(of(items, "Acier Trois").get("status").asString()).isEqualTo("review");
        assertThat(of(items, "Acier Trois").get("checkWords").toString()).as("not in the CV").contains("Kubernetes", "8");
        assertThat(ASKED.stream().filter(c -> c.contains("apply.package") && c.contains("Company: Acier Trois") && !c.contains("DEMANDES DU CANDIDAT")))
                .as("asked to write it again once").hasSize(2);
        assertThat(ASKED.stream().filter(c -> c.contains("Company: Acier Trois") && c.contains("DEMANDES DU CANDIDAT")).findFirst().orElseThrow())
                .as("then made better: what the CV does not show is asked out").contains("Retirez de la lettre ce que le CV ne montre pas : 8, Kubernetes");
        assertThat(of(items, "Steel Six").get("subject").asString()).as("in the offer's language").isEqualTo("Application: Welder – Sarra Mansour");
        assertThat(of(items, "Steel Six").get("body").asString()).startsWith("Hello,");
        assertThat(read(get("/api/career/applications/" + of(items, "Steel Six").get("applicationId").asString(), token)).get("cv").toString())
                .as("its CV is in English from top to bottom").contains("In English: Stagiaire développeuse");
        assertThat(read(get("/api/career/cv", token)).get("tree").toString()).as("the French stays, the English is kept for the next one")
                .contains("{\"en\":\"In English: Stagiaire développeuse\",\"fr\":\"Stagiaire développeuse\"}");
        assertThat(ASKED.stream().filter(c -> c.contains("\"cv.translate\""))).hasSize(1);
        JsonNode left = read(get(PATH + "/left", token));
        assertThat(left).hasSize(1);
        assertThat(left.get(0).get("company").asString()).isEqualTo("Formations Sept");
        assertThat(left.get(0).get("reason").asString()).isEqualTo("ai");
        assertThat(left.get(0).get("detail").asString()).isEqualTo("Ce poste suit votre parcours.");

        // The offer without a letter went back to the search: no half-made application stays
        assertThat(stages(token)).isEqualTo("Acier Deux to_send, Acier Quatre to_send, Acier Trois to_send, Acier Un to_send, Steel Six to_send");

        // « Envoi automatique » off: what it planned by itself waits again, what the person approved still leaves
        JsonNode quatre = of(items, "Acier Quatre");
        read(post(item(un, "/approve"), Map.of(), token));
        read(post(item(quatre, "/approve"), Map.of(), token));
        JsonNode off = read(put(PATH, settings(false, "review", 10, "Soudeur", "Welder"), token));
        assertThat(off.get("planned").asInt()).isEqualTo(2);
        assertThat(row(of(items, "Steel Six")).status()).isEqualTo("review");

        // New hours move what is planned
        read(put(PATH, settings(false, "review", 10, "Soudeur", "Welder").put("fromHour", 14).put("toHour", 17), token));
        assertThat(at(row(un)).getHour()).isBetween(14, 16);

        // Gmail's day is full: another day, nothing to do; a refused message waits for the person
        REFUSED.put("rh@acier-un.test", "429 gmail_daily_limit");
        REFUSED.put("rh@acier-quatre.test", "400 gmail_rejected");
        ZonedDateTime before = at(row(un));
        sendings.leave(row(un), before);
        assertThat(row(un).status()).isEqualTo("planned");
        assertThat(at(row(un)).toLocalDate()).isAfter(before.toLocalDate());
        assertThat(row(un).approvedAt()).isNotNull();
        sendings.leave(row(quatre), at(row(quatre)));
        assertThat(row(quatre).status()).isEqualTo("review");
        assertThat(row(quatre).error()).isEqualTo("gmail_rejected");
        assertThat(told(sarra)).containsExactly("auto_apply_review 1", "auto_apply_review 2");
    }

    @Test
    void aClosedGmailOrASilentAiLosesNothing() {
        offer("un", "Ébéniste", "Bois Un", 1, "Envoyez votre CV à rh@bois-un.test");
        offer("deux", "Ébéniste", "Bois Deux", 2, "Envoyez votre CV à rh@bois-deux.test");
        int hour = ZonedDateTime.now(TUNIS).getHour();

        UUID sarra = ready();
        String token = bearer(sarra, "candidate", "career", "ai");
        assertThat(put(PATH, settings(true, "auto", 3, "Ébéniste").put("hour", hour), token).statusCode()).isEqualTo(200);
        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(202);
        assertThat(counts(ended(token))).isEqualTo("offers 2, review 0, site 0, planned 2, failed 0");
        JsonNode items = read(get(PATH + "/items", token));

        // The access was withdrawn at Google: the mail waits (account tells the person). Gmail silent: it may have left, so
        // only the person sends it again.
        REFUSED.put("rh@bois-un.test", "409 gmail_reconnect");
        REFUSED.put("rh@bois-deux.test", "503 gmail_unavailable");
        for (JsonNode i : items) {
            sendings.leave(row(i), at(row(i)));
        }
        assertThat(row(of(items, "Bois Un")).status()).isEqualTo("review");
        assertThat(row(of(items, "Bois Un")).error()).isEqualTo("gmail_reconnect");
        assertThat(row(of(items, "Bois Deux")).status()).isEqualTo("failed");
        assertThat(told(sarra)).isEmpty();
        REFUSED.clear();
        assertThat(read(post(item(of(items, "Bois Deux"), "/send"), Map.of(), token)).get("status").asString()).isEqualTo("sent");

        // The AI silent when the offers are read: the rules' own choice stays. Silent when the letter is written: nothing
        // half-made, and the search comes back later the same day.
        LETTERS.put("Bois Un", "503");
        UUID nour = ready();
        String hers = bearer(nour, "candidate", "career", "ai");
        assertThat(put(PATH, settings(true, "auto", 3, "Ébéniste").put("hour", hour), hers).statusCode()).isEqualTo(200);
        assertThat(post(PATH + "/run", Map.of(), hers).statusCode()).isEqualTo(202);
        JsonNode view = ended(hers);
        assertThat(view.get("lastResult").get("status").asString()).isEqualTo("stopped");
        assertThat(view.get("lastResult").get("reason").asString()).isEqualTo("ai_unavailable");
        assertThat(read(get(PATH + "/items", hers))).isEmpty();
        assertThat(stages(hers)).isEmpty();
        assertThat(told(nour)).isEmpty();
        assertThat(rls.asSystem(() -> repo.due(hour, LocalDate.now(TUNIS)))).contains(nour).doesNotContain(sarra);

        LETTERS.clear();
        FIT.put("Bois Un", -1);
        assertThat(post(PATH + "/run", Map.of(), hers).statusCode()).isEqualTo(202);
        assertThat(counts(ended(hers))).isEqualTo("offers 2, review 0, site 0, planned 2, failed 0");
    }

    @Test
    void itStartsByItselfOnceADay() throws Exception {
        offer("un", "Apiculteur", "Miel Un", 1, "Envoyez votre CV à rh@miel-un.test");
        offer("deux", "Apiculteur", "Miel Deux", 2, "Envoyez votre CV à rh@miel-deux.test");
        int hour = ZonedDateTime.now(TUNIS).getHour();
        UUID on = ready();
        UUID off = ready();
        String token = bearer(on, "candidate", "career", "ai");
        assertThat(put(PATH, settings(true, "auto", 1, "Apiculteur").put("hour", hour), token).statusCode()).isEqualTo(200);
        assertThat(put(PATH, settings(false, "auto", 1, "Apiculteur").put("hour", hour), bearer(off, "candidate", "career", "ai")).statusCode())
                .isEqualTo(200);
        LocalDate today = LocalDate.now(TUNIS);
        assertThat(rls.asSystem(() -> repo.due(hour, today))).contains(on).doesNotContain(off);

        service.runDue();
        for (int i = 0; i < 150 && read(get(PATH, token)).get("lastResult").isNull(); i++) {
            Thread.sleep(200);
        }
        JsonNode view = ended(token);
        assertThat(counts(view)).as("one a day, as chosen").isEqualTo("offers 1, review 0, site 0, planned 1, failed 0");
        assertThat(of(read(get(PATH + "/items", token)), "Miel Un").get("to").asString()).isEqualTo("rh@miel-un.test");
        assertThat(read(get(PATH + "/runs", token)).get(0).get("byPerson").asBoolean()).isFalse();

        // The day's run is done: the next check takes nobody
        assertThat(rls.asSystem(() -> repo.due(23, today))).doesNotContain(on, off);
        assertThat(rls.asSystem(() -> repo.take(on, true, today))).isFalse();
        assertThat(rls.asSystem(() -> repo.due(hour, today.plusDays(1)))).as("tomorrow, again").contains(on);
        // A run cut by a restart can be taken again after a while
        rls.asSystem(() -> jdbc.sql("update career.auto_apply set running_since = now() - interval '31 minutes' where user_id = ?").param(on).update());
        assertThat(read(get(PATH, token)).get("running").asBoolean()).isFalse();
        assertThat(rls.asSystem(() -> repo.take(on, true, today.plusDays(1)))).isTrue();
        assertThat(rls.asSystem(() -> repo.take(on, true, today.plusDays(1)))).as("not twice").isFalse();
    }

    /** Request of 2026-12-14: a company whose recruitment address is public and that has published nothing for this person. */
    @Test
    void aSpontaneousApplicationNeedsAMatchAndNeverGoesTwice() {
        company("red tic", "RED TIC", "rh@redtic.test", "{\"industry\":\"Services informatiques\",\"about\":\"RED TIC développe des logiciels de gestion.\","
                + "\"technologies\":[\"Java\",\"Spring Boot\",\"Angular\"],\"roles\":[\"Développeur Java\"],\"pages\":[\"https://redtic.test\"]}");
        company("sucre sale", "Sucré Salé", "recrutement@sucresale.test", "{\"industry\":\"Pâtisserie\",\"about\":\"Une pâtisserie.\",\"technologies\":[],\"roles\":[\"Pâtissier\"],\"pages\":[]}");
        UUID sarra = ready();
        String token = bearer(sarra, "candidate", "career", "ai");
        assertThat(get("/api/career/companies/inconnue-de-tous", token).statusCode()).isEqualTo(404);
        assertThat(read(get("/api/career/companies/red-tic", token)).get("spontaneous").get("reason").asString()).as("no job chosen yet").isEqualTo("no_job");
        read(put(PATH, settings(false, "auto", 5, "Développeur Java").put("spontaneous", true), token));

        JsonNode file = read(get("/api/career/companies/red-tic", token));
        assertThat(file.get("industry").asString()).isEqualTo("Services informatiques");
        assertThat(file.get("contacts").get(0).get("email").asString()).isEqualTo("rh@redtic.test");
        assertThat(file.get("contacts").get(0).get("sourceUrl").asString()).as("where it was read").isEqualTo("https://redtic.test/carrieres");
        assertThat(file.get("shown").toString()).isEqualTo("[\"Java\",\"Spring Boot\"]");
        assertThat(file.get("spontaneous").get("possible").asBoolean()).as(file.toString()).isTrue();
        assertThat(file.get("spontaneous").get("title").asString()).isEqualTo("Développeur Java");
        assertThat(file.get("history")).isEmpty();
        assertThat(read(get("/api/career/companies/sucre-sale", token)).get("spontaneous").get("reason").asString()).isEqualTo("no_match");
        assertThat(read(post("/api/career/companies/sucre-sale/write", Map.of(), token)).get("error").asString()).isEqualTo("spontaneous_no_match");
        company("editeur discret", "Éditeur Discret", null, "{\"industry\":\"Logiciels bancaires\",\"about\":\"\",\"technologies\":[],\"roles\":[],\"pages\":[]}");
        assertThat(read(post("/api/career/companies/editeur-discret/write", Map.of("email", "rh@editeur-discret.test"), token)).get("message").asString())
                .contains("choisissez-le");
        JsonNode chosen = read(post("/api/career/companies/editeur-discret/write", Map.of("email", "rh@editeur-discret.test", "title", "Développeur Java"), token));
        assertThat(chosen.path("type").asString("")).as(chosen.toString()).isEqualTo("spontaneous");
        assertThat(chosen.get("fit").get("why").asString()).isEqualTo("Vous avez choisi cette entreprise vous-même.");

        JsonNode item = read(post("/api/career/companies/red-tic/write", Map.of(), token));
        assertThat(item.path("type").asString("")).as(item.toString()).isEqualTo("spontaneous");
        assertThat(item.get("status").asString()).as("it always waits for the person, « Envoi automatique » included").isEqualTo("review");
        assertThat(item.get("to").asString()).isEqualTo("rh@redtic.test");
        assertThat(item.get("subject").asString()).isEqualTo("Candidature spontanée – Développeur Java – Sarra Mansour");
        assertThat(item.get("body").asString()).contains("candidature spontanée").doesNotContain("offre");
        assertThat(item.get("letter").asString()).contains("RED TIC");
        String asked = ASKED.stream().filter(c -> c.contains("\"apply.package\"")).reduce((a, b) -> b).orElseThrow();
        assertThat(asked).contains("no position is published", "RED TIC développe des logiciels de gestion.");
        assertThat(MAILS).isEmpty();

        // Never two mails of the same kind; a published position stays possible
        file = read(get("/api/career/companies/red-tic", token));
        assertThat(file.get("spontaneous").get("reason").asString()).isEqualTo("contacted");
        assertThat(file.get("history").get(0).get("type").asString()).isEqualTo("spontaneous");
        assertThat(post("/api/career/companies/red-tic/write", Map.of(), token).statusCode()).isEqualTo(409);
        assertThat(post("/api/career/companies/red-tic/write", Map.of("email", "drh@redtic.test"), token).statusCode()).as("another address changes nothing").isEqualTo(409);

        // Without a published address, the one the person found is theirs to use, and theirs alone
        company("sans adresse", "Sans Adresse", null, "{\"industry\":\"Services informatiques\",\"about\":\"Des logiciels.\",\"technologies\":[\"Java\",\"Spring Boot\"],"
                + "\"roles\":[\"Développeur Java\"],\"pages\":[]}");
        assertThat(read(get("/api/career/companies/sans-adresse", token)).get("spontaneous").get("reason").asString()).isEqualTo("no_address");
        assertThat(read(post("/api/career/companies/sans-adresse/write", Map.of("email", "pas une adresse"), token)).get("error").asString()).isEqualTo("bad_address");
        JsonNode found = read(post("/api/career/companies/sans-adresse/write", Map.of("email", "RH@sans-adresse.test"), token));
        assertThat(found.path("to").asString("")).as(found.toString()).isEqualTo("rh@sans-adresse.test");
        assertThat(found.get("contact").get("source").asString()).isEqualTo("person");
        assertThat(found.get("status").asString()).isEqualTo("review");
        assertThat(read(get("/api/career/companies/sans-adresse", token)).get("contacts")).as("not kept for anyone else").isEmpty();
        offer("redtic", "Développeur Java", "RED TIC", 1, "Java et Spring Boot. Envoyez votre CV à rh@redtic.test");
        JsonNode open = read(get("/api/career/companies/red-tic", token)).get("spontaneous");
        assertThat(open.get("reason").asString()).isEqualTo("vacancy");
        assertThat(open.get("jobId").isNull()).isFalse();
        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(202);
        ended(token);
        assertThat(read(get(PATH + "/items", token)).valueStream().filter(i -> "RED TIC".equals(i.get("company").asString())).map(i -> i.get("type").asString()))
                .containsExactlyInAnyOrder("spontaneous", "offer");

        // An offer without an address: the one the person found makes it a mail, which still waits for them
        offer("muette", "Développeur Java", "Sans Adresse", 1, "Java et Spring Boot.");
        UUID silent = rls.asSystem(() -> jdbc.sql("select id from career.jobs where key = 'auto:muette'").query(UUID.class).single());
        JsonNode site = read(post(PATH + "/offers/" + silent, Map.of(), token));
        assertThat(site.path("channel").asString("")).as(site.toString()).isEqualTo("site");
        String at = PATH + "/items/" + site.get("id").asString() + "/address";
        assertThat(post(at, Map.of("email", "noreply@sans-adresse.test"), token).statusCode()).isEqualTo(400);
        JsonNode mail = read(post(at, Map.of("email", "emploi@sans-adresse.test"), token));
        assertThat(mail.path("channel").asString("")).as(mail.toString()).isEqualTo("mail");
        assertThat(mail.get("to").asString()).isEqualTo("emploi@sans-adresse.test");
        assertThat(mail.get("subject").asString()).contains("Développeur Java");
        assertThat(mail.get("status").asString()).isEqualTo("review");
        assertThat(post(at, Map.of("email", "emploi@sans-adresse.test"), token).statusCode()).as("once").isEqualTo(409);
        assertThat(MAILS).isEmpty();
    }

    /** Request of 2026-12-16: a search without a new offer to answer gives the day's number to spontaneous applications. */
    @Test
    void withoutANewOfferTheDayGoesToSpontaneousApplications() {
        for (String name : List.of("Alpha Logiciels", "Beta Logiciels", "Gamma Logiciels", "Delta Logiciels")) {
            String key = name.toLowerCase(java.util.Locale.ROOT);
            String domain = key.replace(' ', '-') + ".test";
            company(key, name, "rh@" + domain, "{\"industry\":\"Services informatiques\",\"about\":\"" + name + " développe des logiciels en Java.\","
                    + "\"technologies\":[\"Java\",\"Spring Boot\"],\"roles\":[\"Développeur Java\"],\"pages\":[\"https://" + domain + "\"]}");
            // Published a month ago: too old to answer, but it says what the company does
            offer(key.replace(' ', '-'), "Développeur Java", name, 30, "Java et Spring Boot. Envoyez votre CV à rh@" + domain);
        }
        UUID sarra = ready();
        String token = bearer(sarra, "candidate", "career", "ai");
        read(put(PATH, settings(false, "auto", 3, "Développeur Java").put("spontaneous", true), token));
        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(202);
        JsonNode result = ended(token).get("lastResult");
        assertThat(result.get("status").asString()).as(result.toString()).isEqualTo("done");
        assertThat(result.path("offers").asInt(-1)).isZero();
        assertThat(result.get("spontaneous").asInt()).as("up to the day's number").isEqualTo(3);
        JsonNode items = read(get(PATH + "/items", token));
        assertThat(items).hasSize(3);
        assertThat(items.valueStream().map(i -> i.get("type").asString() + " " + i.get("status").asString()).distinct())
                .as("each waits for the person, « Envoi automatique » included").containsExactly("spontaneous review");
        assertThat(items.valueStream().map(i -> i.get("company").asString()).distinct()).as("one company each").hasSize(3);
        assertThat(MAILS).isEmpty();

        // The next search: the day is full
        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(202);
        assertThat(ended(token).get("lastResult").get("reason").asString()).isEqualTo("day_full");
    }

    /** Request of 2026-12-16: an application of « Candidatures » joins the automatic queue with its own letter, and waits. */
    @Test
    void anApplicationOfCandidaturesJoinsTheQueue() {
        offer("queue", "Développeur Java", "Pont Neuf", 1, "Vous maîtrisez Java et Spring Boot. Envoyez votre CV à rh@pont-neuf.test");
        UUID sarra = ready();
        String token = bearer(sarra, "candidate", "career", "ai");
        UUID job = rls.asSystem(() -> jdbc.sql("select id from career.jobs where key = 'auto:queue'").query(UUID.class).single());
        String application = read(post("/api/career/applications", Map.of("jobId", job.toString()), token)).get("id").asString();
        String letter = "Madame, Monsieur,\n\nJ’ai construit une API de paiement en Spring Boot et je voudrais rejoindre Pont Neuf.\n\nCordialement,";
        assertThat(put("/api/career/applications/" + application + "/letter", Map.of("text", letter), token).statusCode()).isEqualTo(200);
        String at = PATH + "/applications/" + application;
        assertThat(post(at, Map.of(), bearer(UUID.randomUUID(), "candidate", "career", "ai")).statusCode()).as("someone else").isEqualTo(404);

        ASKED.clear();
        JsonNode item = read(post(at, Map.of(), token));
        assertThat(item.get("applicationId").asString()).isEqualTo(application);
        assertThat(item.get("type").asString() + " " + item.get("channel").asString() + " " + item.get("status").asString()).isEqualTo("offer mail review");
        assertThat(item.get("to").asString()).isEqualTo("rh@pont-neuf.test");
        assertThat(item.get("letter").asString()).as("the person's own letter").contains("API de paiement en Spring Boot");
        assertThat(ASKED.stream().map(AutoApplyFlowTest::task).toList()).as("no letter written again").doesNotContain("apply.package");
        assertThat(post(at, Map.of(), token).statusCode()).as("once").isEqualTo(409);
        assertThat(post(PATH + "/offers/" + job, Map.of(), token).statusCode()).as("one offer, one application").isEqualTo(409);
        assertThat(read(get(PATH + "/items", token))).hasSize(1);
        // The letter changed in « Candidatures » is the one that leaves
        put("/api/career/applications/" + application + "/letter", Map.of("text", letter.replace("Pont Neuf.", "Pont Neuf, avec Docker.")), token);
        assertThat(read(get(PATH + "/items", token)).get(0).get("letter").asString()).contains("avec Docker");
        assertThat(MAILS).isEmpty();
    }

    /** The questions of one offer, an answer read as a recruiter would, and the CV that follows once the person has said yes. */
    @Test
    void theQuestionsOfAnOfferFeedTheProfileAndTheCv() {
        offer("dotnet", "Software Engineer Senior .NET", "Nuage Neuf", 1, "Vous maîtrisez C#, .NET, les microservices, Docker, Kubernetes et Spring Boot. "
                + "5 ans d’expérience en entreprise. Envoyez votre CV à rh@nuage-neuf.test");
        UUID sarra = ready();
        String token = bearer(sarra, "candidate", "career", "ai");
        UUID job = rls.asSystem(() -> jdbc.sql("select id from career.jobs where key = 'auto:dotnet'").query(UUID.class).single());
        JsonNode item = read(post(PATH + "/offers/" + job, Map.of(), token));
        String application = "/api/career/applications/" + item.get("applicationId").asString();
        JsonNode before = read(get(application + "/questions", token));
        assertThat(before.get("asked").asBoolean()).isFalse();
        assertThat(before.get("needs").valueStream().filter(n -> "Spring Boot".equals(n.get("name").asString())).findFirst().orElseThrow().get("level").asString())
                .isEqualTo("shown");
        assertThat(get(application + "/questions", bearer(UUID.randomUUID(), "candidate", "career", "ai")).statusCode()).isEqualTo(404);

        JsonNode asked = read(post(application + "/questions", Map.of(), token));
        assertThat(asked.get("asked").asBoolean()).isTrue();
        assertThat(asked.get("experience").get("level").asString()).as(asked.toString()).isEqualTo("short");
        JsonNode q = asked.get("questions").valueStream().filter(x -> x.get("question").asString().contains("microservices")).findFirst().orElseThrow();
        assertThat(asked.get("questions")).noneMatch(x -> x.get("question").asString().contains("Next.js"));
        int cvVersion = read(get("/api/career/cv", token)).get("version").asInt();

        String at = "/api/career/paths/questions/" + q.get("id").asString();
        JsonNode answered = read(post(at + "/answer", Map.of("answer", "J’ai conçu une plateforme en microservices avec C#, .NET et Docker pour une clinique."), token));
        assertThat(answered.get("status").asString()).isEqualTo("answered");
        assertThat(answered.get("adds").get("entries").get(0).get("kind").asString()).isEqualTo("project");
        assertThat(answered.get("adds").toString()).as("not said").doesNotContain("Kubernetes");
        assertThat(answered.get("steps").get(0).get("kind").asString()).isIn("type", "repo");
        // « pour une clinique »: the button settles it, then the repository is passed
        while (!answered.get("ask").asString().isEmpty()) {
            JsonNode step = answered.get("steps").get(answered.get("steps").size() - 1);
            answered = read(post(at + "/follow", Map.of("answer", "type".equals(step.get("kind").asString()) ? "client" : ""), token));
        }
        assertThat(answered.get("adds").get("entries").get(0).get("type").asString()).isEqualTo("client");
        assertThat(post(at + "/follow", Map.of("answer", "encore"), token).statusCode()).isEqualTo(409);
        assertThat(read(get("/api/career/profile", token)).get("doc").toString()).as("nothing without a yes").doesNotContain("clinique");

        JsonNode kept = read(post(at + "/keep", Map.of("toCv", true, "entry", Map.of("title", "Plateforme en microservices avec .NET", "dates", "2024")), token));
        assertThat(kept.get("inCv").asBoolean()).as(kept.toString()).isTrue();
        assertThat(read(get("/api/career/profile", token)).get("doc").toString()).contains("Plateforme en microservices avec .NET", "\"type\":\"client\"");
        JsonNode cv = read(get("/api/career/cv", token));
        assertThat(cv.get("version").asInt()).isGreaterThan(cvVersion);
        assertThat(cv.get("tree").toString()).contains("Plateforme en microservices avec .NET", "API de paiement en Spring Boot");

        JsonNode after = read(get(application + "/questions", token));
        assertThat(after.get("stale").asBoolean()).as("the CV of this offer was made before").isTrue();
        assertThat(after.get("needs").valueStream().filter(n -> "Docker".equals(n.get("name").asString())).findFirst().orElseThrow().get("level").asString())
                .isEqualTo("shown");
        JsonNode again = read(post(item(item, "/remake"), Map.of(), token));
        assertThat(again.get("id").asString()).isEqualTo(item.get("id").asString());
        assertThat(again.get("status").asString()).isEqualTo("review");
        assertThat(read(get(application + "/questions", token)).get("stale").asBoolean()).isFalse();
        assertThat(read(get(PATH + "/items", token))).hasSize(1);
        JsonNode overview = read(get("/api/career/profile/overview", token));
        assertThat(overview.get("sections").get("client").asInt()).isEqualTo(1);
        assertThat(overview.get("sources").get("said").asInt()).isPositive();
        assertThat(overview.get("hasCv").asBoolean()).isTrue();
    }

    /** « Retravailler avec l’IA »: each request makes the application again, told all earlier ones, and it waits for a new yes. */
    @Test
    void theAiRemakesAnApplicationOnRequest() {
        offer("kotlin", "Développeuse Java", "Lune Bleue", 1, "Vous maîtrisez Java et Spring Boot. Envoyez votre CV à rh@lune-bleue.test");
        UUID lina = ready();
        String token = bearer(lina, "candidate", "career", "ai");
        UUID job = rls.asSystem(() -> jdbc.sql("select id from career.jobs where key = 'auto:kotlin'").query(UUID.class).single());
        JsonNode item = read(post(PATH + "/offers/" + job, Map.of(), token));
        assertThat(item.get("talk")).isEmpty();

        ASKED.clear();
        var first = post(item(item, "/talk"), Map.of("text", "Une lettre plus courte, s’il vous plaît"), token);
        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
        JsonNode once = read(first);
        assertThat(ASKED.stream().map(AutoApplyFlowTest::task).toList()).as("the letter only").containsOnly("apply.package");
        assertThat(ASKED.getFirst()).contains("DEMANDES DU CANDIDAT", "Une lettre plus courte", "LETTRE ACTUELLE", "E-MAIL ACTUEL");
        assertThat(once.get("talk")).hasSize(2);
        assertThat(once.get("talk").get(1).get("text").asString()).isEqualTo("J’ai raccourci la lettre.");
        assertThat(once.get("talk").get(1).get("parts").asString()).isEqualTo("letter");
        assertThat(once.get("status").asString()).isEqualTo("review");

        assertThat(read(post(item(item, "/approve"), Map.of(), token)).get("status").asString()).isEqualTo("planned");
        ASKED.clear();
        JsonNode twice = read(post(item(item, "/talk"), Map.of("text", "Mettez Spring Boot en avant dans le CV"), token));
        assertThat(ASKED.stream().map(AutoApplyFlowTest::task).toList()).as("the CV only").containsExactly("cv.offer", "cv.offer");
        assertThat(ASKED.getFirst()).as("every request, again").contains("Une lettre plus courte", "Mettez Spring Boot en avant").doesNotContain("LETTRE ACTUELLE");
        assertThat(twice.get("status").asString()).as("a new yes").isEqualTo("review");
        assertThat(twice.get("talk")).hasSize(4);
        assertThat(twice.get("talk").get(3).get("parts").asString()).isEqualTo("cv");

        assertThat(post(item(item, "/talk"), Map.of("text", " "), token).statusCode()).isEqualTo(400);
        assertThat(post(item(item, "/talk"), Map.of("text", "Plus court"), bearer(UUID.randomUUID(), "candidate", "career", "ai")).statusCode())
                .as("someone else").isEqualTo(404);
        post(item(item, "/skip"), Map.of(), token);
        assertThat(post(item(item, "/talk"), Map.of("text", "Plus court"), token).statusCode()).isEqualTo(409);
    }

    // ---------------------------------------------------------------- helpers

    /** A company whose site was read today, with the address its careers page gives. */
    private void company(String key, String name, String email, String profile) {
        rls.asSystem(() -> {
            jdbc.sql("insert into career.company_sites (key, name, site, site_source, status, profile, profile_at) values (?, ?, ?, 'web', ?, cast(? as jsonb), now())")
                    .params(key, name, "https://" + (email == null ? key.replace(' ', '-') + ".test" : email.substring(email.indexOf('@') + 1)),
                            email == null ? "no_address" : "found", profile).update();
            if (email == null) {
                return;
            }
            jdbc.sql("insert into career.company_contacts (company_key, email, kind, source_kind, source_url) values (?, ?, 'recruitment', 'web', ?)")
                    .params(key, email, "https://" + email.substring(email.indexOf('@') + 1) + "/carrieres").update();
        });
    }

    /** A person whose Gmail is connected, with a CV. */
    private UUID ready() {
        UUID id = UUID.randomUUID();
        WITH_GMAIL.add(id.toString());
        createCv(bearer(id, "candidate", "career", "ai"));
        return id;
    }

    private void createCv(String token) {
        assertThat(post("/api/career/cv/create", Map.of("empty", true, "email", "sarra@example.test"), token).statusCode()).isEqualTo(200);
        JsonNode main = read(get("/api/career/cv", token));
        ObjectNode tree = (ObjectNode) main.get("tree").deepCopy();
        ((ObjectNode) tree.get("header")).put("phone", "+216 20 000 000");
        for (JsonNode section : tree.get("sections")) {
            if ("jobs".equals(section.get("type").asString())) {
                ((ArrayNode) section.get("items")).add(JSON.readTree("""
                        {"id":"vermeg","title":{"fr":"Stagiaire développeuse"},"where":"Vermeg · Tunis","date":"2025","terms":["Java","Spring Boot"],
                         "bullets":[{"id":"b1","text":"Développé une API de paiement en Spring Boot"},{"id":"b2","text":"Écrit des tests JUnit"}]}"""));
            }
        }
        var saved = put("/api/career/cv", Map.of("tree", tree, "version", main.get("version").asInt()), token);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
    }

    private static ObjectNode settings(boolean enabled, String mode, int perDay, String... keywords) {
        ObjectNode s = JSON.createObjectNode().put("enabled", enabled).put("mode", mode).put("perDay", perDay).put("hour", 0)
                .put("zone", "tunisia").put("withoutEmail", true).put("lang", "offer").put("hours", "any").put("fromHour", 9).put("toHour", 17)
                .put("timezone", "Africa/Tunis").put("perCompany", 3).put("cvMode", "tailored").put("report", true);
        ArrayNode words = s.putArray("keywords");
        List.of(keywords).forEach(words::add);
        for (String empty : List.of("cities", "contracts", "excluded", "modes")) {
            s.putArray(empty);
        }
        ArrayNode days = s.putArray("days");
        List.of(1, 2, 3, 4, 5).forEach(days::add);
        return s;
    }

    /** The newest offer comes first when nothing else tells them apart. */
    private void offer(String key, String title, String company, int daysAgo, String description) {
        rls.asSystem(() -> jdbc.sql("insert into career.jobs (key, source, zone, title, company, location, url, description, posted_at, found_at) "
                        + "values (?, 'Keejob', 'tunisia', ?, ?, 'Tunis', ?, ?, ?, ?)")
                .params("auto:" + key, title, company, "https://jobs.example.test/" + key, description,
                        LocalDate.now(TUNIS).minusDays(daysAgo), OffsetDateTime.now().minusDays(daysAgo))
                .update());
    }

    private String refusedPdf(byte[] file, String token) {
        HttpResponse<String> r = upload(PATH + "/cv", "file", "cv.pdf", file, token);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(400);
        return read(r).get("error").asString();
    }

    /** The page, once the run is over. */
    private JsonNode ended(String token) {
        long until = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        JsonNode view = read(get(PATH, token));
        while (view.get("running").asBoolean() && System.nanoTime() < until) {
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            view = read(get(PATH, token));
        }
        assertThat(view.get("running").asBoolean()).as("the run ends").isFalse();
        return view;
    }

    private static String counts(JsonNode view) {
        JsonNode r = view.get("lastResult");
        return "offers " + r.path("offers").asInt(-1) + ", review " + r.path("review").asInt(-1) + ", site " + r.path("site").asInt(-1)
                + ", planned " + r.path("planned").asInt(-1) + ", failed " + r.path("failed").asInt(-1);
    }

    private static String item(JsonNode item, String what) {
        return PATH + "/items/" + item.get("id").asString() + what;
    }

    private static JsonNode of(JsonNode items, String company) {
        return items.valueStream().filter(i -> company.equals(i.get("company").asString())).findFirst()
                .orElseThrow(() -> new AssertionError("No item for " + company + " in " + items));
    }

    private AutoApplyRepository.Item row(JsonNode item) {
        return rls.asSystem(() -> repo.item(UUID.fromString(item.get("id").asString()))).orElseThrow();
    }

    private static ZonedDateTime at(JsonNode item) {
        return OffsetDateTime.parse(item.get("sendAt").asString()).atZoneSameInstant(TUNIS);
    }

    private static ZonedDateTime at(AutoApplyRepository.Item item) {
        return item.sendAt().atZoneSameInstant(TUNIS);
    }

    /** « Company stage » for each application, in the order of the names. */
    private String stages(String token) {
        return String.join(", ", read(get("/api/career/applications", token)).get("items").valueStream()
                .map(a -> a.get("company").asString() + " " + a.get("stage").asString()).sorted().toList());
    }

    /** The notifications asked for this person: kind and count, sorted. */
    private List<String> told(UUID userId) {
        return rls.asSystem(() -> jdbc.sql("select (payload->>'kind') || ' ' || (payload->'params'->>'count') from platform.outbox "
                        + "where type = ? and payload->>'userId' = ? and payload->>'link' = '/app/candidatures/auto' order by 1")
                .params(Event.Types.NOTIFY, userId.toString()).query(String.class).list());
    }

    private JsonNode lastReport(UUID userId) {
        return JSON.readTree(rls.asSystem(() -> jdbc.sql("select payload->'applications' from platform.outbox where type = ? and payload->>'userId' = ? "
                        + "and payload->'applications' is not null")
                .params(Event.Types.NOTIFY, userId.toString()).query(String.class).single()));
    }

    private static String task(String call) {
        return JSON.readTree(call.substring(call.indexOf('{'))).get("task").asString();
    }

    /** The words of a PDF the service gives. */
    private String pdfText(String path, String token) throws Exception {
        HttpResponse<byte[]> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", token).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(r.statusCode()).as(path).isEqualTo(200);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).isEqualTo("application/pdf");
        return text(r.body());
    }

    private static String text(byte[] pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc);
        }
    }

    private static byte[] pdf(int pages) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                doc.addPage(new PDPage());
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    // ---------------------------------------------------------------- the stubs

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/internal/chat", x -> {
                String body = body(x);
                ASKED.add(x.getRequestHeaders().getFirst("Authorization") + " " + body);
                JsonNode asked = JSON.readTree(body);
                String prompt = asked.get("messages").get(1).get("content").asString();
                ObjectNode data = switch (asked.get("task").asString()) {
                    case "apply.select" -> opinions(prompt);
                    case "apply.package" -> written(prompt);
                    case "cv.translate" -> translated(prompt);
                    case "apply.questions" -> (ObjectNode) JSON.readTree("""
                            {"questions":[{"need":"microservices","question":"Dans quel projet avez-vous conçu des microservices, et pour qui ?","why":"Le cœur du poste."},
                             {"need":"Next.js","question":"Quelle application avez-vous faite avec Next.js ?","why":"x"}]}""");
                    case "career.answer" -> (ObjectNode) JSON.readTree("""
                            {"text":"J’ai conçu une plateforme en microservices avec C#, .NET et Docker pour une clinique.","ask":"",
                             "entries":[{"into":"","kind":"project","type":"","title":"Plateforme en microservices","org":"","dates":"","text":"Une plateforme pour une clinique.",
                               "bullets":["Conçu une plateforme en microservices avec .NET","Déployé les services sur Kubernetes"],"tools":["C#",".NET","Docker","Kubernetes"]}],
                             "skills":[{"name":".NET","evidence":"plateforme"}],"languages":[]}""");
                    default -> JSON.createObjectNode();
                };
                if (data == null) {
                    reply(x, 503, "{\"error\":\"ai_unavailable\",\"message\":\"down\"}");
                    return;
                }
                ObjectNode answer = JSON.createObjectNode().put("text", data.toString()).put("provider", "Stub").put("model", "stub").put("ms", 5);
                reply(x, 200, answer.set("data", data).toString());
            });
            server.createContext("/internal/users/names", x ->
                    reply(x, 200, JSON.createObjectNode().put(JSON.readTree(body(x)).get("ids").get(0).asString(), "Sarra Mansour").toString()));
            server.createContext("/internal/gmail/status", x -> internalOnly(x, b ->
                    "200 " + (WITH_GMAIL.contains(b.get("userId").asString()) ? CONNECTED : NOT_CONNECTED)));
            server.createContext("/internal/tokens/background", x -> internalOnly(x, b -> "200 " + JSON.createObjectNode()
                    .put("token", token(UUID.fromString(b.get("userId").asString()), "candidate", "ai")).put("expiresIn", 300).put("role", "candidate")));
            server.createContext("/internal/gmail/send", x -> internalOnly(x, b -> {
                String refusal = REFUSED.get(b.get("to").asString());
                if (refusal == null) {
                    MAILS.add(b);
                    return "200 {\"id\":\"m-" + MAILS.size() + "\"}";
                }
                return refusal.substring(0, 4) + "{\"error\":\"" + refusal.substring(4) + "\",\"message\":\"Refus\"}";
            }));
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One opinion for each numbered offer; null (no answer) when a company's fit is below zero. */
    private static ObjectNode opinions(String prompt) {
        ObjectNode data = JSON.createObjectNode();
        ArrayNode offers = data.putArray("offers");
        Matcher m = NUMBERED.matcher(prompt);
        while (m.find()) {
            int fit = FIT.getOrDefault(m.group(2), 80);
            if (fit < 0) {
                return null;
            }
            offers.addObject().put("n", Integer.parseInt(m.group(1))).put("relevant", true).put("fit", fit).put("why", "Ce poste suit votre parcours.")
                    .putArray("missing");
        }
        return data;
    }

    private static ObjectNode translated(String prompt) {
        ObjectNode data = JSON.createObjectNode();
        ArrayNode items = data.putArray("items");
        JSON.readTree(prompt).get("items").forEach(i -> items.addObject().put("id", i.get("id").asString()).put("text", "In English: " + i.get("text").asString()));
        return data;
    }

    private static ObjectNode written(String prompt) {
        Matcher m = COMPANY.matcher(prompt);
        String company = m.find() ? m.group(1) : "";
        String fact = LETTERS.getOrDefault(company, "");
        if ("503".equals(fact)) {
            return null;
        }
        if ("-".equals(fact)) {
            return JSON.createObjectNode().put("mail", "").put("letter", "Non.");
        }
        ObjectNode letter = letter(prompt, company, fact);
        if (prompt.contains("DEMANDES DU CANDIDAT")) {
            letter.put("answer", "J’ai raccourci la lettre.");
        }
        return letter;
    }

    private static ObjectNode letter(String prompt, String company, String fact) {
        boolean en = prompt.contains("Write in English");
        if (prompt.contains("no position is published")) {
            Matcher name = Pattern.compile("(?m)^Name: (.+)$").matcher(prompt);
            company = name.find() ? name.group(1) : "";
            return JSON.createObjectNode()
                    .put("mail", "Bonjour,\n\nJe vous adresse une candidature spontanée pour un poste de développeuse Java. Vous développez des logiciels de gestion, un "
                            + "travail que je connais : j’ai développé une API de paiement en Spring Boot et écrit ses tests avec JUnit. Mon CV et ma lettre sont "
                            + "joints, et je parlerais volontiers de vos besoins actuels ou à venir.\n\nCordialement,")
                    .put("letter", "Madame, Monsieur,\n\n" + company + " développe des logiciels de gestion, et ce travail demande du soin. C’est ainsi que j’ai développé une API "
                            + "de paiement en Spring Boot, partie par partie, en vérifiant chacune avant de passer à la suivante.\n\nJ’ai écrit les tests avec JUnit, corrigé ce "
                            + "qu’ils montraient, puis expliqué mes choix aux personnes qui utilisent ce code aujourd’hui. J’ai aussi laissé les notes utiles pour continuer "
                            + "sans moi.\n\nJe vous parlerais volontiers de ce travail et je répondrai à vos questions.\n\nCordialement,");
        }
        return en ? JSON.createObjectNode()
                .put("mail", "Hello,\n\nI am applying for the position you published. I built a payment API with Spring Boot and wrote its tests with JUnit. "
                        + "My CV and my letter are attached, and I would gladly talk with you about this work.\n\nKind regards,")
                .put("letter", "Dear Hiring Manager,\n\nThe position at " + company + " asks for careful work with a team. That is how I worked on a payment API: "
                        + "I built it with Spring Boot, piece by piece, and checked each piece before the next one.\n\nI wrote the tests with JUnit, fixed what they "
                        + "showed, and explained my choices to the people who use the code today. I also wrote the notes they needed to go on without me.\n\n"
                        + "I would gladly tell you more about this work and answer your questions.\n\nKind regards,")
                : JSON.createObjectNode()
                .put("mail", "Bonjour,\n\nJe réponds à l’offre que vous avez publiée. J’ai développé une API de paiement en Spring Boot et écrit ses tests avec JUnit. "
                        + "Mon CV et ma lettre sont joints, et je parlerais volontiers de ce travail avec vous.\n\nCordialement,")
                .put("letter", "Madame, Monsieur,\n\nLe poste que propose " + company + " demande du soin et un vrai travail d’équipe. C’est ainsi que j’ai développé une API "
                        + "de paiement en Spring Boot, partie par partie, en vérifiant chacune avant de passer à la suivante. " + fact + "\n\nJ’ai écrit les tests "
                        + "avec JUnit, corrigé ce qu’ils montraient, puis expliqué mes choix aux personnes qui utilisent ce code aujourd’hui. J’ai aussi laissé les notes "
                        + "utiles pour continuer sans moi.\n\nJe vous parlerais volontiers de ce travail et je répondrai à vos questions.\n\nCordialement,");
    }

    /** Account's side: the internal key or nothing. The answer is « status json ». */
    private static void internalOnly(HttpExchange x, java.util.function.Function<JsonNode, String> answer) throws IOException {
        String body = body(x);
        if (!INTERNAL_KEY.equals(x.getRequestHeaders().getFirst("X-Internal-Key"))) {
            reply(x, 403, "{\"error\":\"forbidden\",\"message\":\"Non\"}");
            return;
        }
        String a = answer.apply(JSON.readTree(body));
        reply(x, Integer.parseInt(a.substring(0, 3)), a.substring(4));
    }

    private static String body(HttpExchange x) throws IOException {
        return new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static void reply(HttpExchange x, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().add("Content-Type", "application/json");
        x.sendResponseHeaders(status, bytes.length);
        x.getResponseBody().write(bytes);
        x.close();
    }
}
