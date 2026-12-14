package tn.nextrole.career.apply;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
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
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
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
 * « Candidatures automatiques » against stubs of account (the Gmail) and ai: what is needed before it starts, the run that
 * only prepares, the run that sends, what stops it, and the hour it starts by itself. No mail leaves and no AI is called.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class AutoApplyFlowTest extends ServiceIntegrationTest {

    private static final String PATH = "/api/career/auto-apply";
    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");
    private static final String CONNECTED = "{\"available\":true,\"connected\":true,\"broken\":false,\"sentToday\":0,\"dailyLimit\":20}";
    private static final String NOT_CONNECTED = "{\"available\":true,\"connected\":false,\"broken\":false,\"sentToday\":0,\"dailyLimit\":20}";
    private static final String LETTER = """
            Madame, Monsieur,

            Je souhaite rejoindre votre équipe. J’ai développé une API de paiement en Spring Boot et écrit des tests JUnit.

            Cordialement,""";

    /** What the AI was asked: the bearer, then the body. */
    private static final List<String> ASKED = new CopyOnWriteArrayList<>();
    /** The AI's letter for a company (« 503 »: it does not answer); the others get {@link #LETTER}. */
    private static final Map<String, String> LETTERS = new ConcurrentHashMap<>();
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
        // The clock is the test's: it calls runDue itself
        registry.add("career.auto-apply.first-check", () -> "PT24H");
        registry.add("career.auto-apply.every", () -> "PT24H");
    }

    @AfterAll
    static void stop() {
        STUB.stop(0);
    }

    @Autowired
    AutoApplyService service;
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
        MAILS.clear();
        REFUSED.clear();
    }

    /** The offers are shared by every test of the service: none stays, and nobody is left due for a run. */
    @AfterEach
    void removeOffers() {
        rls.asSystem(() -> {
            jdbc.sql("delete from career.jobs where key like 'auto:%'").update();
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
        assertThat(first.get("missing").toString()).isEqualTo("[\"gmail\",\"cv\",\"cv_pdf\",\"keywords\"]");
        assertThat(first.get("nextRunAt").isNull()).isTrue();
        assertThat(read(get(PATH + "/items", token))).isEmpty();

        // Off, it is saved as typed (cleaned); on, it says what is missing
        JsonNode saved = read(put(PATH, settings(false, "review", 3, 9, "Fleuriste", " fleuriste  ", "x"), token));
        assertThat(saved.get("settings").get("keywords").toString()).isEqualTo("[\"Fleuriste\"]");
        var early = put(PATH, settings(true, "review", 3, 9, "Fleuriste"), token);
        assertThat(early.statusCode()).isEqualTo(409);
        assertThat(read(early).get("error").asString()).isEqualTo("auto_apply_not_ready");
        assertThat(read(early).get("message").asString())
                .isEqualTo("Avant de commencer : connectez votre Gmail, créez votre CV dans Profil et CV, ajoutez votre CV en PDF.");
        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(409);
        for (ObjectNode bad : List.of(settings(false, "now", 3, 9, "Fleuriste"), settings(false, "auto", 11, 9, "Fleuriste"),
                settings(false, "auto", 0, 9, "Fleuriste"), settings(false, "auto", 3, 24, "Fleuriste"))) {
            assertThat(put(PATH, bad, token).statusCode()).as(bad.toString()).isEqualTo(400);
        }

        // The CV the recruiters receive: a real PDF of a reasonable size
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

        // Everything is there: it can start; without its CV it stops by itself
        WITH_GMAIL.add(sarra.toString());
        createCv(token);
        JsonNode on = read(put(PATH, settings(true, "review", 3, 0, "Fleuriste"), token));
        assertThat(on.get("settings").get("enabled").asBoolean()).isTrue();
        assertThat(on.get("missing")).isEmpty();
        assertThat(on.get("nextRunAt").isNull()).isFalse();
        assertThat(read(delete(PATH + "/cv", token)).get("settings").get("enabled").asBoolean()).isFalse();
    }

    @Test
    void theMailsWaitForThePerson() throws IOException {
        offer("alpha", "Fleuriste", "Alpha Fleurs SARL", 1, "Envoyez votre candidature à rh@alpha-fleurs.test avant vendredi.");
        offer("alpha2", "Fleuriste de mariage", "ALPHA FLEURS Tunisie", 2, "Écrivez à recrutement@alpha-mariage.test.");
        offer("beta", "Fleuriste", "Beta Jardins", 3, "Nos bureaux sont à Tunis. Contact : info@beta-jardins.test");
        offer("gamma", "Fleuriste", "Gamma Roses", 4, "Postulez sur notre site.");
        offer("delta", "Fleuriste", "Delta Plantes", 5, "Message automatique : noreply@delta-plantes.test");
        offer("old", "Fleuriste", "Vieux Bouquets", 20, "Envoyez votre CV à rh@vieux-bouquets.test");
        offer("far", "Soudeur", "Acier Nord", 1, "Envoyez votre CV à rh@acier-nord.test");
        byte[] cv = pdf(1);
        UUID sarra = ready(cv);
        String token = bearer(sarra, "candidate", "career", "ai");
        assertThat(put(PATH, settings(false, "review", 3, 9, "Fleuriste"), token).statusCode()).isEqualTo(200);

        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(202);
        JsonNode view = ended(token);
        assertThat(view.get("lastResult").get("status").asString()).as(view.toString()).isEqualTo("done");
        assertThat(counts(view)).isEqualTo("offers 3, review 2, site 1, sent 0, failed 0");
        assertThat(view.get("waiting").asInt()).isEqualTo(3);
        assertThat(MAILS).as("nothing leaves before the person says so").isEmpty();
        assertThat(told(sarra)).containsExactly("auto_apply_review 3");

        // The AI is called in the person's name, with a token good for ai only, and never reads their contact details
        assertThat(ASKED).hasSize(3).allSatisfy(call -> {
            String claims = new String(Base64.getUrlDecoder().decode(call.split("[ .]")[2]), StandardCharsets.UTF_8);
            assertThat(claims).contains("\"aud\":\"ai\"", sarra.toString());
            assertThat(call).contains("letter.write").doesNotContain("sarra@example.test", "20 000 000");
        });

        // Two mails ready, the one to an unclear address marked; one letter for an offer without an address
        JsonNode items = read(get(PATH + "/items", token));
        assertThat(items).hasSize(3);
        JsonNode alpha = of(items, "Alpha Fleurs SARL");
        assertThat(alpha.get("channel").asString()).isEqualTo("mail");
        assertThat(alpha.get("status").asString()).isEqualTo("review");
        assertThat(alpha.get("to").asString()).isEqualTo("rh@alpha-fleurs.test");
        assertThat(alpha.get("subject").asString()).isEqualTo("Candidature : Fleuriste");
        assertThat(alpha.get("body").asString()).startsWith("Madame, Monsieur,")
                .endsWith("Cordialement,\n\nSarra Mansour\n+216 20 000 000\n\nPièce jointe : mon CV (PDF).");
        assertThat(alpha.get("checkWords")).isEmpty();
        assertThat(alpha.get("error").isNull()).isTrue();
        JsonNode beta = of(items, "Beta Jardins");
        assertThat(beta.get("error").asString()).isEqualTo("check_address");
        JsonNode gamma = of(items, "Gamma Roses");
        assertThat(gamma.get("channel").asString()).isEqualTo("site");
        assertThat(gamma.get("to").isNull()).isTrue();
        assertThat(gamma.get("body").asString()).endsWith("Sarra Mansour");
        assertThat(stages(token)).isEqualTo("Alpha Fleurs SARL to_send, Beta Jardins to_send, Gamma Roses to_send");

        // Nobody else sees them or acts on them
        String nour = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        assertThat(read(get(PATH + "/items", nour))).isEmpty();
        assertThat(post(act(alpha, "send"), Map.of(), nour).statusCode()).isEqualTo(404);
        assertThat(post(act(alpha, "skip"), Map.of(), nour).statusCode()).isEqualTo(404);
        assertThat(post(act(gamma, "applied"), Map.of(), nour).statusCode()).isEqualTo(404);

        // « Envoyer »: the person's last words, on their Gmail, with their CV; once
        var bad = post(act(alpha, "send"), Map.of("to", "rh at alpha"), token);
        assertThat(bad.statusCode()).isEqualTo(400);
        assertThat(read(bad).get("error").asString()).isEqualTo("bad_address");
        JsonNode sent = read(post(act(alpha, "send"), Map.of("to", " Amira.RH@alpha-fleurs.test ", "subject", "Fleuriste\r\nBcc: x@y.test",
                "body", "Bonjour,\r\n\r\nVoici ma candidature."), token));
        assertThat(sent.get("status").asString()).as(sent.toString()).isEqualTo("sent");
        assertThat(MAILS).hasSize(1);
        JsonNode mail = MAILS.getFirst();
        assertThat(mail.get("userId").asString()).isEqualTo(sarra.toString());
        assertThat(mail.get("purpose").asString()).isEqualTo("application");
        assertThat(mail.get("to").asString()).isEqualTo("amira.rh@alpha-fleurs.test");
        assertThat(mail.get("subject").asString()).as("one line").isEqualTo("Fleuriste Bcc: x@y.test");
        assertThat(mail.get("text").asString()).isEqualTo("Bonjour,\n\nVoici ma candidature.");
        assertThat(mail.get("attachmentName").asString()).isEqualTo("CV Sarra.pdf");
        assertThat(Base64.getDecoder().decode(mail.get("attachmentBase64").asString())).isEqualTo(cv);
        assertThat(read(post(act(alpha, "send"), Map.of(), token)).get("error").asString()).isEqualTo("already_decided");
        assertThat(read(get("/api/career/applications/" + alpha.get("applicationId").asString(), token)).get("events").toString())
                .contains("Candidature envoyée depuis votre Gmail à amira.rh@alpha-fleurs.test");

        // « Passer » and « J’ai postulé »
        assertThat(read(post(act(beta, "skip"), Map.of(), token)).get("status").asString()).isEqualTo("skipped");
        assertThat(post(act(beta, "send"), Map.of(), token).statusCode()).isEqualTo(409);
        assertThat(read(post(act(gamma, "send"), Map.of(), token)).get("error").asString()).isEqualTo("not_a_mail");
        assertThat(read(post(act(gamma, "applied"), Map.of(), token)).get("status").asString()).isEqualTo("sent");
        assertThat(post(act(gamma, "applied"), Map.of(), token).statusCode()).isEqualTo(409);
        assertThat(stages(token)).isEqualTo("Alpha Fleurs SARL sent, Beta Jardins dropped, Gamma Roses sent");
        assertThat(MAILS).hasSize(1);

        // Again the same day: one place left (the offer passed over frees its own), then the day is full. Alpha's second
        // offer never comes: one application to a company every 30 days.
        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(202);
        assertThat(counts(ended(token))).isEqualTo("offers 1, review 0, site 1, sent 0, failed 0");
        assertThat(of(read(get(PATH + "/items", token)), "Delta Plantes").get("channel").asString()).as("noreply@ takes no mail").isEqualTo("site");
        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(202);
        assertThat(ended(token).get("lastResult").get("reason").asString()).isEqualTo("day_full");

        // One run at a time
        rls.asSystem(() -> jdbc.sql("update career.auto_apply set running_since = now() where user_id = ?").param(sarra).update());
        assertThat(read(get(PATH, token)).get("running").asBoolean()).isTrue();
        assertThat(read(post(PATH + "/run", Map.of(), token)).get("error").asString()).isEqualTo("auto_apply_running");

        // A closed account leaves nothing
        EventHandler deleted = handlers.stream().filter(h -> h.type().equals(Event.Types.USER_DELETED)).findFirst().orElseThrow();
        rls.asSystem(() -> deleted.handle(new Event(UUID.randomUUID(), Event.Types.USER_DELETED, OffsetDateTime.now(),
                JSON.readTree("{\"userId\":\"" + sarra + "\"}"))));
        assertThat(rls.asSystem(() -> jdbc.sql("select (select count(*) from career.auto_apply where user_id = :u) "
                + "+ (select count(*) from career.auto_apply_items where user_id = :u)").param("u", sarra).query(Integer.class).single())).isZero();
    }

    @Test
    void automaticSendingKeepsWhatMustBeChecked() throws IOException {
        offer("un", "Soudeur", "Acier Un", 1, "Envoyez votre CV à rh@acier-un.test");
        offer("deux", "Soudeur", "Acier Deux", 2, "Contact : info@acier-deux.test");
        offer("trois", "Soudeur", "Acier Trois", 3, "Envoyez votre CV à rh@acier-trois.test");
        offer("quatre", "Soudeur", "Acier Quatre", 4, "Envoyez votre CV à rh@acier-quatre.test");
        offer("cinq", "Soudeur", "Acier Cinq", 5, "Envoyez votre CV à rh@acier-cinq.test");
        offer("six", "Welder", "Steel Six", 6, "Send your resume to jobs@steel-six.test. We are looking for a person who will work with the team in the shop.");
        LETTERS.put("Acier Trois", "Madame, Monsieur,\n\nJe pratique Kubernetes depuis 8 ans.\n\nCordialement,");
        LETTERS.put("Acier Cinq", " ");
        LETTERS.put("Steel Six", "Dear Hiring Manager,\n\nI built a payment API with Spring Boot.\n\nKind regards,");
        REFUSED.put("rh@acier-quatre.test", "400 gmail_rejected");
        UUID sarra = ready(pdf(1));
        String token = bearer(sarra, "candidate", "career", "ai");
        assertThat(put(PATH, settings(false, "auto", 10, 9, "Soudeur", "Welder"), token).statusCode()).isEqualTo(200);

        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(202);
        JsonNode view = ended(token);
        assertThat(view.get("lastResult").get("status").asString()).as(view.toString()).isEqualTo("done");
        assertThat(counts(view)).isEqualTo("offers 6, review 3, site 0, sent 2, failed 1");
        assertThat(told(sarra)).containsExactly("auto_apply_review 3", "auto_apply_sent 2");

        JsonNode items = read(get(PATH + "/items", token));
        assertThat(items).hasSize(5);
        JsonNode un = of(items, "Acier Un");
        assertThat(un.get("status").asString()).isEqualTo("sent");
        assertThat(un.get("sentAt").isNull()).isFalse();
        assertThat(of(items, "Acier Deux").get("error").asString()).isEqualTo("check_address");
        assertThat(of(items, "Acier Trois").get("status").asString()).isEqualTo("review");
        assertThat(of(items, "Acier Trois").get("checkWords").toString()).as("not in the CV").contains("Kubernetes", "8");
        assertThat(of(items, "Acier Quatre").get("status").asString()).isEqualTo("review");
        assertThat(of(items, "Acier Quatre").get("error").asString()).isEqualTo("gmail_rejected");
        JsonNode six = of(items, "Steel Six");
        assertThat(six.get("subject").asString()).as("in the offer's language").isEqualTo("Application: Welder");
        assertThat(six.get("body").asString()).endsWith("Attached: my CV (PDF).");
        assertThat(MAILS.stream().map(m -> m.get("to").asString()).toList())
                .containsExactly("rh@acier-un.test", "rh@acier-quatre.test", "jobs@steel-six.test");

        // The offer without a letter went back to the search: no half-made application stays
        assertThat(stages(token)).isEqualTo("Acier Deux to_send, Acier Quatre to_send, Acier Trois to_send, Acier Un sent, Steel Six sent");
    }

    @Test
    void aClosedGmailOrASilentAiStopsTheRun() throws IOException {
        offer("un", "Ébéniste", "Bois Un", 1, "Envoyez votre CV à rh@bois-un.test");
        offer("deux", "Ébéniste", "Bois Deux", 2, "Envoyez votre CV à rh@bois-deux.test");
        int hour = ZonedDateTime.now(TUNIS).getHour();

        // The access was withdrawn at Google: the mail waits, nothing more is prepared, the next run is tomorrow's
        REFUSED.put("rh@bois-un.test", "409 gmail_reconnect");
        UUID sarra = ready(pdf(1));
        String token = bearer(sarra, "candidate", "career", "ai");
        assertThat(put(PATH, settings(true, "auto", 3, hour, "Ébéniste"), token).statusCode()).isEqualTo(200);
        assertThat(post(PATH + "/run", Map.of(), token).statusCode()).isEqualTo(202);
        JsonNode view = ended(token);
        assertThat(view.get("lastResult").get("status").asString()).isEqualTo("stopped");
        assertThat(view.get("lastResult").get("reason").asString()).isEqualTo("gmail_reconnect");
        assertThat(counts(view)).isEqualTo("offers 2, review 1, site 0, sent 0, failed 0");
        assertThat(read(get(PATH + "/items", token))).hasSize(1);
        assertThat(OffsetDateTime.parse(view.get("nextRunAt").asString()).atZoneSameInstant(TUNIS).toLocalDate())
                .isAfter(LocalDate.now(TUNIS));

        // Gmail silent: the mail may have left, so only the person sends it again; the run itself comes back later
        REFUSED.put("rh@bois-un.test", "503 gmail_unavailable");
        UUID amine = ready(pdf(1));
        String his = bearer(amine, "candidate", "career", "ai");
        assertThat(put(PATH, settings(true, "auto", 3, hour, "Ébéniste"), his).statusCode()).isEqualTo(200);
        assertThat(post(PATH + "/run", Map.of(), his).statusCode()).isEqualTo(202);
        view = ended(his);
        assertThat(view.get("lastResult").get("reason").asString()).isEqualTo("gmail_unavailable");
        JsonNode unsure = read(get(PATH + "/items", his)).get(0);
        assertThat(unsure.get("status").asString()).isEqualTo("failed");
        assertThat(rls.asSystem(() -> repo.due(hour, LocalDate.now(TUNIS)))).contains(amine).doesNotContain(sarra);
        REFUSED.clear();
        assertThat(read(post(act(unsure, "send"), Map.of(), his)).get("status").asString()).isEqualTo("sent");

        // The AI silent: nothing half-made
        LETTERS.put("Bois Un", "503");
        UUID nour = ready(pdf(1));
        String hers = bearer(nour, "candidate", "career", "ai");
        assertThat(put(PATH, settings(true, "auto", 3, hour, "Ébéniste"), hers).statusCode()).isEqualTo(200);
        MAILS.clear();
        assertThat(post(PATH + "/run", Map.of(), hers).statusCode()).isEqualTo(202);
        view = ended(hers);
        assertThat(view.get("lastResult").get("reason").asString()).isEqualTo("ai_unavailable");
        assertThat(read(get(PATH + "/items", hers))).isEmpty();
        assertThat(stages(hers)).isEmpty();
        assertThat(MAILS).isEmpty();
        assertThat(told(nour)).isEmpty();
    }

    @Test
    void itStartsByItselfOnceADay() throws Exception {
        offer("un", "Apiculteur", "Miel Un", 1, "Envoyez votre CV à rh@miel-un.test");
        offer("deux", "Apiculteur", "Miel Deux", 2, "Envoyez votre CV à rh@miel-deux.test");
        int hour = ZonedDateTime.now(TUNIS).getHour();
        UUID on = ready(pdf(1));
        UUID off = ready(pdf(1));
        String token = bearer(on, "candidate", "career", "ai");
        assertThat(put(PATH, settings(true, "auto", 1, hour, "Apiculteur"), token).statusCode()).isEqualTo(200);
        assertThat(put(PATH, settings(false, "auto", 1, hour, "Apiculteur"), bearer(off, "candidate", "career", "ai")).statusCode())
                .isEqualTo(200);
        LocalDate today = LocalDate.now(TUNIS);
        assertThat(rls.asSystem(() -> repo.due(hour, today))).contains(on).doesNotContain(off);

        service.runDue();
        for (int i = 0; i < 150 && read(get(PATH, token)).get("lastResult").isNull(); i++) {
            Thread.sleep(200);
        }
        JsonNode view = ended(token);
        assertThat(counts(view)).as("one a day, as chosen").isEqualTo("offers 1, review 0, site 0, sent 1, failed 0");
        assertThat(MAILS.stream().map(m -> m.get("to").asString())).containsExactly("rh@miel-un.test");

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

    // ---------------------------------------------------------------- helpers

    /** A person whose Gmail is connected, with a CV and its PDF. */
    private UUID ready(byte[] pdf) {
        UUID id = UUID.randomUUID();
        String token = bearer(id, "candidate", "career", "ai");
        WITH_GMAIL.add(id.toString());
        createCv(token);
        var saved = upload(PATH + "/cv", "file", "CV Sarra.pdf", pdf, token);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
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
                        {"id":"vermeg","title":"Stagiaire développeuse","where":"Vermeg · Tunis","date":"2025","terms":["Java","Spring Boot"],
                         "bullets":[{"id":"b1","text":"Développé une API de paiement en Spring Boot"},{"id":"b2","text":"Écrit des tests JUnit"}]}"""));
            }
        }
        var saved = put("/api/career/cv", Map.of("tree", tree, "version", main.get("version").asInt()), token);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
    }

    private static ObjectNode settings(boolean enabled, String mode, int perDay, int hour, String... keywords) {
        ObjectNode s = JSON.createObjectNode().put("enabled", enabled).put("mode", mode).put("perDay", perDay).put("hour", hour)
                .put("zone", "tunisia").put("withoutEmail", true).put("lang", "offer");
        ArrayNode words = s.putArray("keywords");
        List.of(keywords).forEach(words::add);
        s.putArray("cities");
        s.putArray("contracts");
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
        long until = System.nanoTime() + Duration.ofSeconds(30).toNanos();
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
                + ", sent " + r.path("sent").asInt(-1) + ", failed " + r.path("failed").asInt(-1);
    }

    private static String act(JsonNode item, String what) {
        return PATH + "/items/" + item.get("id").asString() + "/" + what;
    }

    private static JsonNode of(JsonNode items, String company) {
        return items.valueStream().filter(i -> company.equals(i.get("company").asString())).findFirst()
                .orElseThrow(() -> new AssertionError("No item for " + company + " in " + items));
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

    private static byte[] pdf(int pages) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                doc.addPage(new PDPage());
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/internal/chat", x -> {
                String body = body(x);
                ASKED.add(x.getRequestHeaders().getFirst("Authorization") + " " + body);
                String prompt = JSON.readTree(body).get("messages").toString();
                String letter = LETTERS.entrySet().stream().filter(e -> prompt.contains("Company: " + e.getKey() + "\\n"))
                        .map(Map.Entry::getValue).findFirst().orElse(LETTER);
                if ("503".equals(letter)) {
                    reply(x, 503, "{\"error\":\"ai_unavailable\",\"message\":\"down\"}");
                    return;
                }
                reply(x, 200, JSON.createObjectNode().put("text", letter).put("provider", "Stub").put("model", "stub").put("ms", 5).toString());
            });
            server.createContext("/internal/users/names", x ->
                    reply(x, 200, JSON.createObjectNode().put(JSON.readTree(body(x)).get("ids").get(0).asString(), "Sarra Mansour").toString()));
            server.createContext("/internal/gmail/status", x -> internalOnly(x, b ->
                    "200 " + (WITH_GMAIL.contains(b.get("userId").asString()) ? CONNECTED : NOT_CONNECTED)));
            server.createContext("/internal/tokens/background", x -> internalOnly(x, b -> "200 " + JSON.createObjectNode()
                    .put("token", token(UUID.fromString(b.get("userId").asString()), "candidate", "ai")).put("expiresIn", 300).put("role", "candidate")));
            server.createContext("/internal/gmail/send", x -> internalOnly(x, b -> {
                MAILS.add(b);
                String refusal = REFUSED.get(b.get("to").asString());
                return refusal == null ? "200 {\"id\":\"m-" + MAILS.size() + "\"}"
                        : refusal.substring(0, 4) + "{\"error\":\"" + refusal.substring(4) + "\",\"message\":\"Refus\"}";
            }));
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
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
