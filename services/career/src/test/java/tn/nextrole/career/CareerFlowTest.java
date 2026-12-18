package tn.nextrole.career;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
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
 * Career against stubs of ai and account: the onboarding interview (a proposal, a follow-up, the AI
 * down, a skip), the profile, the CV made from the profile (facts from the profile only), its
 * versions and its translation, row-level security, the internal read and the deleted account.
 * Then the applications (an offer pasted and read, its CV of one page with and without the AI, its
 * letter checked against the CV, the follow-up, the preparation) and the offers of the deep search,
 * stored as system: no test ever reads a real site.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class CareerFlowTest extends ServiceIntegrationTest {

    private static final List<String> AI_CALLS = new CopyOnWriteArrayList<>();
    /** Reply of the stub per task; a reply starting with « 503 » answers that status. */
    private static final Map<String, String> REPLIES = new ConcurrentHashMap<>();
    private static final HttpServer STUB = stub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database(registry, "career");
        String base = "http://localhost:" + STUB.getAddress().getPort();
        registry.add("nextrole.career.ai-url", () -> base);
        registry.add("nextrole.career.account-url", () -> base);
        // Tests never start a real deep search
        registry.add("career.search.auto-when-empty", () -> "false");
        // never a paid call from the tests
        registry.add("career.apify.token", () -> "");
    }

    @AfterAll
    static void stop() {
        STUB.stop(0);
    }

    @Autowired
    Rls rls;
    @Autowired
    List<EventHandler> handlers;
    @Autowired
    JdbcClient jdbc;

    @Test
    void interviewProfileAndCv() {
        UUID sarra = UUID.randomUUID();
        String token = bearer(sarra, "candidate", "career", "ai");
        assertThat(get("/api/career/interview", token).statusCode()).isEqualTo(404);
        assertThat(read(get("/api/career/profile", token)).get("completion").asInt()).isZero();

        // The first question
        JsonNode interview = read(post("/api/career/interview", Map.of("language", "fr"), token));
        assertThat(interview.get("turns")).hasSize(1);
        assertThat(interview.get("themes").get(0).get("state").asString()).isEqualTo("current");
        String t1 = interview.get("currentTurnId").asString();
        assertThat(read(post("/api/career/interview", Map.of(), token)).get("id").asString())
                .as("resumes").isEqualTo(interview.get("id").asString());

        // An answer: a proposal and a follow-up; the name goes to « redact », never in the profile
        REPLIES.put("onboarding.interview", """
                {"proposal":{"profile":{"target":"Développeuse Java","workModes":["remote","moon"]},"skills":[{"name":"Java","evidence":"Stage chez Vermeg"}],"unknown":1},
                 "followUp":"Dans quelle ville aimeriez-vous travailler ?"}""");
        interview = read(post("/api/career/interview/turns/" + t1 + "/answer",
                Map.of("answer", "Je suis Sarra Mansour, je cherche un poste de développeuse Java."), token));
        assertThat(AI_CALLS.getLast()).contains("onboarding.interview", "\"Sarra\"", "\"Mansour\"", "Bearer ");
        JsonNode first = interview.get("turns").get(0);
        assertThat(first.get("proposalStatus").asString()).isEqualTo("pending");
        assertThat(first.get("proposal").get("profile").get("workModes")).hasSize(1);
        assertThat(first.get("proposal").has("unknown")).isFalse();
        assertThat(interview.get("turns").get(1).get("theme").asInt()).as("follow-up").isZero();
        assertThat(post("/api/career/interview/turns/" + t1 + "/answer", Map.of("answer", "encore"), token).statusCode())
                .isEqualTo(409);

        JsonNode decision = read(post("/api/career/interview/turns/" + first.get("id").asString() + "/proposal",
                Map.of("action", "add"), token));
        assertThat(decision.get("profile").get("doc").get("target").asString()).isEqualTo("Développeuse Java");
        assertThat(decision.get("profile").get("doc").get("skills").get(0).get("source").asString()).isEqualTo("interview");
        assertThat(post("/api/career/interview/turns/" + first.get("id").asString() + "/proposal", Map.of("action", "add"), token)
                .statusCode()).isEqualTo(409);

        // Nothing new and no follow-up: the next theme
        REPLIES.put("onboarding.interview", "{\"proposal\":{\"profile\":{\"city\":\"Tunis\"}},\"followUp\":null}");
        interview = read(post("/api/career/interview/turns/" + interview.get("currentTurnId").asString() + "/answer",
                Map.of("answer", "À Tunis."), token));
        JsonNode third = interview.get("turns").get(2);
        assertThat(third.get("theme").asInt()).isEqualTo(1);
        String cityTurn = interview.get("turns").get(1).get("id").asString();
        assertThat(read(post("/api/career/interview/turns/" + cityTurn + "/proposal", Map.of("action", "reject"), token))
                .get("turn").get("proposalStatus").asString()).isEqualTo("rejected");

        // The AI is down: the answer stays, the interview goes on, the reading comes later
        REPLIES.put("onboarding.interview", "503");
        interview = read(post("/api/career/interview/turns/" + third.get("id").asString() + "/answer",
                Map.of("answer", "Ingénieure en informatique à ESPRIT, de 2021 à 2026."), token));
        assertThat(interview.get("aiError").asString()).contains("gardée");
        assertThat(interview.get("turns").get(2).get("read").asBoolean()).isFalse();
        assertThat(interview.get("turns").get(3).get("theme").asInt()).isEqualTo(2);
        REPLIES.put("onboarding.interview", """
                {"proposal":{"entries":[{"kind":"education","title":"Diplôme d’ingénieure en informatique","org":"ESPRIT","dates":"2021 – 2026"}]},"followUp":"x"}""");
        JsonNode retried = read(post("/api/career/interview/turns/" + third.get("id").asString() + "/retry", Map.of(), token));
        assertThat(retried.get("read").asBoolean()).isTrue();
        read(post("/api/career/interview/turns/" + third.get("id").asString() + "/proposal", Map.of("action", "add"), token));

        // An experience, edited before it is added
        REPLIES.put("onboarding.interview", """
                {"proposal":{"entries":[{"kind":"job","title":"Stagiaire développeuse","org":"Vermeg","place":"Tunis","dates":"2025","bullets":["Développé une API de paiement"],"tools":["Java","Spring Boot"]}]},"followUp":null}""");
        interview = read(post("/api/career/interview/turns/" + interview.get("currentTurnId").asString() + "/answer",
                Map.of("answer", "Un stage chez Vermeg : une API de paiement en Spring Boot."), token));
        JsonNode job = interview.get("turns").get(3);
        JsonNode edited = JSON.readTree(job.get("proposal").toString().replace("Stagiaire développeuse", "Développeuse stagiaire"));
        decision = read(post("/api/career/interview/turns/" + job.get("id").asString() + "/proposal",
                Map.of("action", "add", "proposal", edited), token));
        JsonNode entries = decision.get("profile").get("doc").get("entries");
        assertThat(entries).hasSize(2);
        assertThat(entries.get(1).get("title").asString()).isEqualTo("Développeuse stagiaire");
        String jobId = entries.get(1).get("id").asString();

        // Skips to the end, then finish
        for (int i = 0; i < 3; i++) {
            interview = read(post("/api/career/interview/turns/" + interview.get("currentTurnId").asString() + "/skip", Map.of(), token));
        }
        assertThat(interview.get("complete").asBoolean()).isTrue();
        assertThat(interview.get("currentTurnId").isNull()).isTrue();
        assertThat(interview.get("themes").get(3).get("state").asString()).isEqualTo("skipped");
        interview = read(post("/api/career/interview/finish", Map.of(), token));
        assertThat(interview.get("status").asString()).isEqualTo("done");
        assertThat(read(get("/api/career/profile", token)).get("onboardingDoneAt").isNull()).isFalse();

        // Another candidate sees nothing of it
        String nour = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        assertThat(post("/api/career/interview/turns/" + t1 + "/skip", Map.of(), nour).statusCode()).isEqualTo(404);
        assertThat(post("/api/career/interview/turns/" + job.get("id").asString() + "/proposal", Map.of("action", "add"), nour)
                .statusCode()).isEqualTo(404);
        assertThat(post("/api/career/cv/create", Map.of(), nour).statusCode()).as("empty profile").isEqualTo(409);
        var blank = post("/api/career/cv/create", Map.of("empty", true, "email", "nour@example.com"), nour);
        assertThat(blank.statusCode()).as(blank.body()).isEqualTo(200);
        JsonNode blankCv = read(blank).get("tree");
        assertThat(blankCv.get("sections").size()).isEqualTo(5);
        assertThat(blankCv.get("sections").get(0).get("items").size()).isZero();
        assertThat(blankCv.get("header").get("email").asString()).isEqualTo("nour@example.com");
        assertThat(post("/api/career/cv/create", Map.of("empty", true), nour).statusCode()).as("cv exists").isEqualTo(409);

        // The CV from the profile: the wording from the AI, the facts from the profile
        REPLIES.put("cv.write", """
                {"title":{"fr":"Développeuse Java","en":"Java Developer"},"summary":{"fr":"Développeuse Java.","en":"Java developer."},
                 "entries":[{"id":"%s","title":{"fr":"Développeuse stagiaire","en":"Developer intern"},"bullets":[{"fr":"Développé une **API de paiement**","en":"Built a **payment API**"}]}],
                 "skillGroups":[{"label":{"fr":"Langages","en":"Languages"},"skills":["Java","Kubernetes"]}]}""".formatted(jobId));
        var created = post("/api/career/cv/create", Map.of("language", "fr", "email", "sarra@example.com"), token);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        JsonNode cv = read(created);
        assertThat(AI_CALLS.getLast()).contains("cv.write", "Vermeg").doesNotContain("sarra@example.com");
        JsonNode tree = cv.get("tree");
        assertThat(tree.get("header").get("name").asString()).isEqualTo("Sarra Mansour");
        assertThat(tree.get("header").get("email").asString()).isEqualTo("sarra@example.com");
        assertThat(tree.get("header").get("title").get("en").asString()).isEqualTo("Java Developer");
        JsonNode experience = tree.get("sections").get(0);
        assertThat(experience.get("type").asString()).isEqualTo("jobs");
        assertThat(experience.get("items").get(0).get("where").asString()).isEqualTo("Vermeg · Tunis");
        assertThat(experience.get("items").get(0).get("bullets").get(0).get("text").get("en").asString()).contains("payment API");
        JsonNode skills = tree.get("sections").get(2);
        assertThat(skills.get("type").asString()).isEqualTo("skills");
        assertThat(skills.toString()).contains("Java").doesNotContain("Kubernetes");
        int version = cv.get("version").asInt();

        // Saving: the version guards against another tab
        tools.jackson.databind.node.ObjectNode changed = (tools.jackson.databind.node.ObjectNode) tree.deepCopy();
        changed.putObject("summary").put("fr", "Développeuse Java à Tunis.");
        assertThat(put("/api/career/cv", Map.of("tree", changed, "version", version + 5), token).statusCode()).isEqualTo(409);
        JsonNode saved = read(put("/api/career/cv", Map.of("tree", changed, "version", version), token));
        assertThat(saved.get("version").asInt()).isEqualTo(version + 1);
        assertThat(saved.get("tree").get("summary").get("fr").asString()).isEqualTo("Développeuse Java à Tunis.");
        JsonNode versions = read(get("/api/career/cv/versions", token));
        assertThat(versions).hasSize(2);
        assertThat(versions.get(1).get("note").asString()).isEqualTo("Créé depuis votre profil");

        // Translation of what is written in French only
        REPLIES.put("cv.translate", "{\"items\":[{\"id\":\"t0\",\"text\":\"Java developer in Tunis.\"}]}");
        JsonNode translated = read(post("/api/career/cv/translate", Map.of("to", "en", "version", version + 1), token));
        assertThat(AI_CALLS.getLast()).contains("Développeuse Java à Tunis.", "Diplôme d’ingénieure").doesNotContain("sarra@example.com");
        assertThat(translated.get("tree").get("summary").get("en").asString()).isEqualTo("Java developer in Tunis.");
        assertThat(translated.get("aiError").asString()).as("the degree is left").contains("reste");

        // Back to the first version
        String v1 = versions.get(1).get("id").asString();
        JsonNode restored = read(post("/api/career/cv/versions/" + v1 + "/restore", Map.of(), token));
        assertThat(restored.get("tree").get("summary").get("fr").asString()).isEqualTo("Développeuse Java.");
        assertThat(read(get("/api/career/cv", nour)).get("tree").get("header").get("email").asString()).as("her own blank CV")
                .isEqualTo("nour@example.com");
        assertThat(get("/api/career/cv/versions/" + v1, nour).statusCode()).isEqualTo(404);

        // coach reads it with the internal key only
        assertThat(get("/internal/cvs/" + sarra, null).statusCode()).isEqualTo(403);
        assertThat(read(get("/internal/cvs/" + sarra, internal())).get("tree").get("header").get("name").asString())
                .isEqualTo("Sarra Mansour");

        // The profile page saves the whole document, cleaned
        JsonNode doc = read(get("/api/career/profile", token)).get("doc");
        JsonNode newDoc = JSON.readTree(doc.toString().replace("\"links\":[]",
                "\"links\":[{\"label\":\"GitHub\",\"url\":\"https://github.com/example\",\"onCv\":true},{\"label\":\"x\",\"url\":\"javascript:alert(1)\"}]"));
        JsonNode profile = read(put("/api/career/profile", newDoc, token));
        assertThat(profile.get("doc").get("links")).hasSize(1);
        assertThat(profile.get("completion").asInt()).isGreaterThan(40);

        // A deleted account loses everything in career
        EventHandler deleted = handlers.stream().filter(h -> h.type().equals(Event.Types.USER_DELETED)).findFirst().orElseThrow();
        rls.asSystem(() -> deleted.handle(new Event(UUID.randomUUID(), Event.Types.USER_DELETED, OffsetDateTime.now(),
                JSON.readTree("{\"userId\":\"" + sarra + "\"}"))));
        assertThat(get("/api/career/cv", token).statusCode()).isEqualTo(404);
        assertThat(get("/api/career/interview", token).statusCode()).isEqualTo(404);
        assertThat(read(get("/api/career/profile", token)).get("completion").asInt()).isZero();
        assertThat(get("/api/career/profile", null).statusCode()).isEqualTo(401);
    }

    @Test
    void applicationsAndSearch() {
        UUID amine = UUID.randomUUID();
        String token = bearer(amine, "candidate", "career", "ai");
        JsonNode none = read(get("/api/career/applications", token));
        assertThat(none.get("items")).isEmpty();
        assertThat(none.get("cvVersion").isNull()).isTrue();

        // A pasted offer: too short, then read by the AI; the rules add the skills it names
        assertThat(post("/api/career/applications", Map.of("text", "Développeur Java"), token).statusCode()).isEqualTo(400);
        REPLIES.put("offer.read", """
                {"title":"Développeur Java Spring Boot","company":"Vermeg","city":"Tunis","language":"fr","skills":["Java","Spring Boot","Docker"]}""");
        String offer = """
                Vermeg recrute un développeur Java Spring Boot pour son équipe à Tunis.
                Missions : développer des API REST et écrire des tests JUnit.
                Profil : Java, Spring Boot, Docker et Angular.
                Envoyez votre candidature à recrutement@vermeg.test""";
        var added = post("/api/career/applications", Map.of("text", offer, "url", "https://jobs.example.com/42"), token);
        assertThat(added.statusCode()).as(added.body()).isEqualTo(201);
        JsonNode app = read(added);
        String path = "/api/career/applications/" + app.get("id").asString();
        assertThat(AI_CALLS.getLast()).contains("offer.read", "Vermeg recrute");
        assertThat(app.get("title").asString()).isEqualTo("Développeur Java Spring Boot");
        assertThat(app.get("company").asString()).isEqualTo("Vermeg");
        assertThat(app.get("city").asString()).isEqualTo("Tunis");
        assertThat(app.get("contactEmail").asString()).isEqualTo("recrutement@vermeg.test");
        assertThat(app.get("skills").toString()).contains("Docker", "Angular", "JUnit", "REST").doesNotContain("Recrutement");
        assertThat(app.get("stage").asString()).isEqualTo("to_send");
        assertThat(app.get("events").get(0).get("text").asString()).isEqualTo("Offre ajoutée");

        // coach reads a shared application with the internal key only, and only the ids it sends
        String shared = "/internal/applications/" + amine + "?ids=" + app.get("id").asString();
        assertThat(get(shared, null).statusCode()).isEqualTo(403);
        JsonNode sharedOffers = read(get(shared, internal()));
        assertThat(sharedOffers).hasSize(1);
        assertThat(sharedOffers.get(0).get("company").asString()).isEqualTo("Vermeg");
        assertThat(sharedOffers.get(0).get("stageLabel").asString()).isEqualTo("À envoyer");
        assertThat(sharedOffers.get(0).has("notes")).isFalse();
        assertThat(read(get("/internal/applications/" + amine + "?ids=" + UUID.randomUUID(), internal()))).isEmpty();

        // The CV of an offer is made from the candidate's CV
        var noCv = post(path + "/cv", Map.of(), token);
        assertThat(noCv.statusCode()).isEqualTo(409);
        assertThat(read(noCv).get("error").asString()).isEqualTo("no_cv");
        assertThat(post("/api/career/cv/create", Map.of("empty", true, "email", "amine@example.com"), token).statusCode()).isEqualTo(200);
        JsonNode main = read(get("/api/career/cv", token));
        ObjectNode tree = (ObjectNode) main.get("tree").deepCopy();
        tree.putObject("summary").put("fr", "Ingénieur logiciel : Java et Spring Boot.").put("en", "");
        for (JsonNode section : tree.get("sections")) {
            ArrayNode items = (ArrayNode) section.get("items");
            switch (section.get("type").asString()) {
                case "jobs" -> items.add(JSON.readTree("""
                        {"id":"vermeg","title":"Stagiaire développeur","where":"Vermeg · Tunis","date":"2025","terms":["Java","Spring Boot"],
                         "bullets":[{"id":"b1","text":"Développé une API de paiement en Spring Boot"},{"id":"b2","text":"Écrit des tests JUnit"}]}"""));
                case "projects" -> {
                    items.add(JSON.readTree("""
                            {"id":"jeu","name":"Jeu en Unity","date":"2024","terms":["Unity"],"bullets":[{"id":"b3","text":"Un jeu de plateforme"}]}"""));
                    items.add(JSON.readTree("""
                            {"id":"shop","name":"Boutique en Angular","date":"2025","terms":["Angular","Java"],
                             "bullets":[{"id":"b4","text":"Une boutique en ligne avec une API REST"}]}"""));
                }
                case "skills" -> items.add(JSON.readTree("""
                        {"id":"langages","label":"Langages","terms":["Python","Java","Angular","Spring Boot"]}"""));
                default -> {
                }
            }
        }
        int version = read(put("/api/career/cv", Map.of("tree", tree, "version", main.get("version").asInt()), token))
                .get("version").asInt();

        // With the AI: its plan, kept only where the CV says it
        REPLIES.put("cv.offer", """
                {"title":"Développeur Java Spring Boot","summary":"Ingénieur logiciel : Java, Spring Boot et Docker en production.",
                 "projects_order":["shop","jeu"],"skills_order":[],"terms_first":["Spring Boot","Java","Kubernetes"],
                 "bullets_order":{"vermeg":["b2","b1"]},"hide":["jeu","b2","b1"],"gaps":["Docker","Travail en équipe agile"]}""");
        app = read(post(path + "/cv", Map.of("lang", "offer"), token));
        assertThat(AI_CALLS.getLast()).contains("cv.offer", "Boutique en Angular").doesNotContain("amine@example.com");
        JsonNode plan = app.get("cvPlan");
        assertThat(plan.get("by").asString()).isEqualTo("ai");
        assertThat(plan.get("changes").toString()).contains("Titre : le poste", "Java, Spring Boot", "Projet placé en tête",
                "Boutique en Angular", "Jeu en Unity").doesNotContain("Kubernetes");
        assertThat(plan.get("notes").get(0).asString()).contains("« Docker", "votre résumé est gardé");
        assertThat(plan.get("gaps").toString()).contains("Docker", "Travail en équipe agile");
        assertThat(plan.get("skills")).hasSize(6);
        JsonNode one = app.get("cv");
        assertThat(one.get("design").get("pages").asInt()).isEqualTo(1);
        assertThat(one.get("header").get("title").get("fr").asString()).isEqualTo("Développeur Java Spring Boot");
        assertThat(one.get("summary").get("fr").asString()).as("Docker is not on the CV").isEqualTo("Ingénieur logiciel : **Java** et **Spring Boot**.");
        assertThat(one.get("hidden").has("jeu")).isTrue();
        assertThat(one.get("hidden").has("b2")).isTrue();
        assertThat(one.get("hidden").has("b1")).as("never the last bullet").isFalse();
        assertThat(one.get("sections").toString()).contains("[\"Spring Boot\",\"Java\",\"Angular\",\"JUnit\",\"REST\",\"Python\"]");
        assertThat(app.get("cvStale").asBoolean()).isFalse();
        assertThat(app.get("cvFromVersion").asInt()).isEqualTo(version);
        assertThat(app.get("match").get("missing").toString()).isEqualTo("[\"Docker\"]");

        // The offer's text changes: its CV is out of date
        app = read(put(path + "/offer", Map.of("title", "Développeur Java Spring Boot", "company", "Vermeg", "city", "Tunis",
                "url", "https://jobs.example.com/42", "text", offer + "\nTélétravail deux jours par semaine."), token));
        assertThat(app.get("cvStale").asBoolean()).isTrue();
        assertThat(read(get("/api/career/applications", token)).get("items").get(0).get("cvStale").asBoolean()).isTrue();

        // The AI is down: simple rules make it, the offer's skills first
        REPLIES.put("cv.offer", "503");
        app = read(post(path + "/cv", Map.of(), token));
        assertThat(app.get("aiError").asString()).contains("règles simples");
        assertThat(app.get("cvPlan").get("by").asString()).isEqualTo("rules");
        assertThat(app.get("cvPlan").get("changes").toString()).contains("Boutique en Angular");
        assertThat(app.get("cv").get("hidden").has("jeu")).isFalse();
        assertThat(app.get("cvStale").asBoolean()).isFalse();

        // The letter: written by the AI, cleaned, signed, then checked against the CV
        REPLIES.put("text:letter.write", """
                Madame, Monsieur,

                Je souhaite rejoindre Vermeg comme développeur Java — j’ai développé une API de paiement en Spring Boot et écrit des tests JUnit. Je pratique aussi Kubernetes depuis 8 ans.

                Cordialement,
                [Votre nom]""");
        app = read(post(path + "/letter", Map.of(), token));
        assertThat(AI_CALLS.getLast()).contains("letter.write").doesNotContain("amine@example.com");
        assertThat(app.get("letter").asString()).doesNotContain("—", "[Votre nom]").endsWith("Cordialement,\n\nSarra Mansour");
        assertThat(app.get("letterProblems").toString()).isEqualTo("[\"8\",\"Kubernetes\"]");
        app = read(put(path + "/letter", Map.of("text",
                "Madame, Monsieur,\n\nJe souhaite rejoindre Vermeg : j’ai développé une API de paiement en Spring Boot.\n\nCordialement,\nSarra Mansour"),
                token));
        assertThat(app.get("letterEdited").asBoolean()).isTrue();
        assertThat(app.get("letterProblems")).isEmpty();
        REPLIES.put("letter.write", "503");
        assertThat(post(path + "/letter", Map.of(), token).statusCode()).isEqualTo(503);
        REPLIES.remove("letter.write");

        // Sent, followed up, then an interview: the history keeps each step
        app = read(put(path + "/track", Map.of("stage", "sent", "notes", "Envoyée par e-mail"), token));
        assertThat(app.get("sentAt").isNull()).isFalse();
        REPLIES.put("followup.write", """
                {"subject":"Candidature : développeur Java","body":"Bonjour,\\n\\nJe reviens vers vous au sujet de ma candidature.\\n\\nCordialement,\\n[Votre nom]"}""");
        JsonNode follow = read(post(path + "/follow-up", Map.of("tone", "direct", "length", "short"), token)).get("followUp");
        assertThat(AI_CALLS.getLast()).contains("followup.write").doesNotContain("amine@example.com");
        assertThat(follow.get("to").asString()).isEqualTo("recrutement@vermeg.test");
        assertThat(follow.get("subject").asString()).isEqualTo("Candidature : développeur Java");
        assertThat(follow.get("body").asString()).doesNotContain("[Votre nom]").endsWith("Cordialement,\n\nSarra Mansour");
        assertThat(follow.get("tone").asString()).isEqualTo("direct");
        app = read(post(path + "/follow-up/done", Map.of("nextKind", "follow_phone", "nextAt", "2026-12-01T10:00:00+01:00"), token));
        assertThat(app.get("nextKind").asString()).isEqualTo("follow_phone");
        app = read(put(path + "/stage", Map.of("stage", "interview"), token));
        assertThat(app.get("nextKind").asString()).as("kept by a move on the board").isEqualTo("follow_phone");
        assertThat(app.get("events").toString()).contains("Offre ajoutée", "Lettre créée", "Candidature envoyée", "Relance par e-mail",
                "Relance par téléphone prévue le 1 décembre 2026", "Étape : Entretien");
        assertThat(app.get("events").toString().split("prévue le", -1)).as("one next step only").hasSize(2);
        JsonNode stats = read(get("/api/career/applications", token)).get("stats");
        assertThat(stats.get("interviews").asInt()).isEqualTo(1);
        assertThat(stats.get("sentTotal").asInt()).isEqualTo(1);
        assertThat(stats.get("answers").asInt()).isEqualTo(1);

        // The interview preparation, cleaned
        REPLIES.put("interview.prep", """
                {"needs":[{"need":"Java et Spring Boot","example":"L’API de paiement chez Vermeg","state":"ready"},{"need":"Docker","example":"","state":"maybe"}],
                 "questions":[{"kind":"technical","text":"Comment testez-vous une API REST ?","why":"L’offre demande des tests."},{"kind":"odd","text":"Parlez-moi de vous.","why":""}],
                 "ask":["Comment l’équipe est-elle organisée ?",""]}""");
        JsonNode prep = read(post(path + "/prep", Map.of(), token)).get("prep");
        assertThat(prep.get("needs").get(1).get("state").asString()).isEqualTo("prepare");
        assertThat(prep.get("questions").get(1).get("kind").asString()).isEqualTo("behavioral");
        assertThat(prep.get("ask")).hasSize(1);
        REPLIES.put("interview.prep", "503");
        assertThat(post(path + "/prep", Map.of(), token).statusCode()).isEqualTo(503);

        // coach copies the offer into a training session with the candidate's own token; nobody else sees it
        JsonNode practice = read(get(path + "/offer", token));
        assertThat(practice.get("title").asString()).isEqualTo("Développeur Java Spring Boot");
        assertThat(practice.get("text").asString()).contains("Télétravail");
        String nour = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        assertThat(get(path, nour).statusCode()).isEqualTo(404);
        assertThat(get(path + "/offer", nour).statusCode()).isEqualTo(404);
        assertThat(delete(path, nour).statusCode()).isEqualTo(404);
        assertThat(read(get("/api/career/applications", nour)).get("items")).isEmpty();

        // The deep search: offers shared by every member, saved as system, ranked for each candidate
        rls.asSystem(() -> {
            job("keejob:1", "Keejob", "tunisia", "Développeur Java Spring Boot", "Tunis", "Java, Spring Boot, Docker et Kubernetes.");
            job("tanitjobs:2", "Tanitjobs", "tunisia", "Comptable", "Sfax", "Comptabilité et fiscalité.");
            job("remotive:3", "Remotive", "world", "Java Developer", "Remote", "Java and Angular.");
        });
        ObjectNode doc = (ObjectNode) read(get("/api/career/profile", token)).get("doc").deepCopy();
        doc.put("target", "Développeur Java");
        assertThat(put("/api/career/profile", doc, token).statusCode()).isEqualTo(200);
        JsonNode found = read(get("/api/career/search", token));
        assertThat(found.get("total").asInt()).as("every offer stays visible").isEqualTo(3);
        assertThat(found.get("items").get(2).get("title").asString()).as("far from the target: last").isEqualTo("Comptable");
        assertThat(found.get("items").get(2).get("fits").asBoolean()).isFalse();
        assertThat(found.get("items").get(0).get("fits").asBoolean()).isTrue();
        assertThat(found.get("items").get(0).get("title").asString()).isEqualTo("Java Developer");
        assertThat(found.get("items").get(0).get("score").asInt()).isEqualTo(90);
        JsonNode keejob = found.get("items").get(1);
        assertThat(keejob.get("score").asInt()).isEqualTo(60);
        assertThat(keejob.get("missing").toString()).isEqualTo("[\"Kubernetes\",\"Docker\"]");
        assertThat(keejob.get("applicationId").isNull()).isTrue();
        assertThat(read(get("/api/career/search?zone=tunisia", token)).get("items")).hasSize(2);
        // A word typed in the search box: title, company, city or text; accents and case do not matter
        JsonNode byWord = read(get("/api/career/search?q=fiscalite", token));
        assertThat(byWord.get("total").asInt()).isEqualTo(1);
        assertThat(byWord.get("items").get(0).get("title").asString()).isEqualTo("Comptable");
        assertThat(read(get("/api/career/search?q=SFAX%20comptable", token)).get("total").asInt()).isEqualTo(1);
        assertThat(read(get("/api/career/search?q=boulanger", token)).get("total").asInt()).isZero();
        assertThat(read(get("/api/career/search?zone=world", token)).get("items").get(0).get("source").asString()).isEqualTo("Remotive");

        // The radar: employers learned from the offers, best fit first, one entry for « Vermeg SA » and « VERMEG »
        rls.asSystem(() -> {
            jdbc.sql("update career.jobs set company = 'Vermeg SA' where key = 'keejob:1'").update();
            jdbc.sql("update career.jobs set company = 'VERMEG' where key = 'remotive:3'").update();
            jdbc.sql("update career.jobs set company = 'Fiduciaire' where key = 'tanitjobs:2'").update();
        });
        JsonNode radar = read(get("/api/career/search/companies", token));
        assertThat(radar.get("total").asInt()).as("every employer stays visible").isEqualTo(2);
        assertThat(radar.get("items").get(1).get("name").asString()).as("the accountant's firm comes last").isEqualTo("Fiduciaire");
        assertThat(radar.get("items").get(0).get("offers").asInt()).isEqualTo(2);
        assertThat(radar.get("items").get(0).get("bestScore").asInt()).isEqualTo(90);

        // An offer of the search becomes an application, once
        String jobId = keejob.get("id").asString();
        var fromSearch = post("/api/career/applications", Map.of("jobId", jobId), token);
        assertThat(fromSearch.statusCode()).as(fromSearch.body()).isEqualTo(201);
        JsonNode second = read(fromSearch);
        assertThat(second.get("source").asString()).isEqualTo("search");
        assertThat(second.get("foundOn").asString()).isEqualTo("Keejob");
        assertThat(second.get("events").get(0).get("text").asString()).contains("trouvée sur Keejob");
        assertThat(read(post("/api/career/applications", Map.of("jobId", jobId), token)).get("id").asString())
                .isEqualTo(second.get("id").asString());
        assertThat(read(get("/api/career/search?zone=tunisia", token)).get("items").get(0).get("applicationId").asString())
                .isEqualTo(second.get("id").asString());
        assertThat(read(get("/api/career/applications", token)).get("items")).hasSize(2);

        // The admin's view of the search (no run here: tests never read a real site); a candidate is refused
        assertThat(get("/api/career/admin/search", token).statusCode()).isEqualTo(403);
        JsonNode admin = read(get("/api/career/admin/search", bearer(UUID.randomUUID(), "admin", "career")));
        assertThat(admin.get("counts").get("jobs").asInt()).isEqualTo(3);
        assertThat(admin.get("counts").get("tunisia").asInt()).isEqualTo(2);
        assertThat(admin.get("cron").asString()).isEqualTo("-");
        assertThat(admin.get("sources")).hasSize(10);
        assertThat(admin.get("keywords").toString()).contains("Développeur Java");
        assertThat(admin.get("runs")).isEmpty();

        // A deleted account loses its applications; the shared offers stay
        EventHandler deleted = handlers.stream().filter(h -> h.type().equals(Event.Types.USER_DELETED)).findFirst().orElseThrow();
        rls.asSystem(() -> deleted.handle(new Event(UUID.randomUUID(), Event.Types.USER_DELETED, OffsetDateTime.now(),
                JSON.readTree("{\"userId\":\"" + amine + "\"}"))));
        assertThat(read(get("/api/career/applications", token)).get("items")).isEmpty();
        assertThat(read(get("/api/career/search", token)).get("total").asInt()).as("no profile: every offer").isEqualTo(3);
    }

    @Test
    void cvImport() throws Exception {
        UUID nour = UUID.randomUUID();
        String token = bearer(nour, "candidate", "career", "ai");
        String cv = """
                Yasmine Trabelsi
                yasmine.t@example.com | +216 22 123 456 | linkedin.com/in/yasmine-t
                Développeuse Angular
                Expérience
                Stage chez Sofrecom, Tunis, 2025
                Application de suivi des clients en Angular et Spring Boot.
                Formation
                Diplôme d'ingénieur, ESPRIT, 2021 - 2026
                """;
        REPLIES.put("cv.import", """
                {"profile":{"target":"Développeuse Angular","city":"Tunis"},
                 "entries":[{"kind":"job","title":"Stage","org":"Sofrecom","place":"Tunis","dates":"2025","text":"","bullets":["Application de suivi des clients"],"tools":["Angular","Spring Boot"]},
                            {"kind":"education","title":"Diplôme d'ingénieur","org":"ESPRIT","dates":"2021 - 2026","bullets":[]}],
                 "skills":[{"name":"Angular","evidence":"Stage chez Sofrecom"}],"languages":[]}""");

        for (String kind : List.of("pdf", "docx")) {
            byte[] file = kind.equals("pdf") ? pdf(cv) : docx(cv);
            HttpResponse<String> response = upload("/api/career/profile/import", "file", "cv." + kind, file, token);
            assertThat(response.statusCode()).as(kind + ": " + response.body()).isEqualTo(200);
            JsonNode read = read(response);
            assertThat(read.get("entries").asInt()).isEqualTo(2);
            assertThat(read.get("skills").asInt()).isEqualTo(1);
            assertThat(read.get("proposal").get("links").get(0).get("label").asString()).isEqualTo("LinkedIn");
            String call = AI_CALLS.getLast();
            assertThat(call).contains("cv.import", "Sofrecom", "\"Yasmine\"", "\"Trabelsi\"", "\"Sarra\"")
                    .doesNotContain("yasmine.t@example.com", "linkedin.com", "22 123 456").contains("2021 - 2026");
        }

        // Not a CV file, an empty one, a scan without text
        assertThat(read(upload("/api/career/profile/import", "file", "photo.png", new byte[] {1, 2, 3, 4}, token)).get("error").asString())
                .isEqualTo("unsupported_file");
        assertThat(read(upload("/api/career/profile/import", "file", "cv.pdf", pdf("Yasmine"), token)).get("error").asString())
                .isEqualTo("no_text");

        // Nothing saved until accepted
        assertThat(read(get("/api/career/profile", token)).get("doc").get("entries")).isEmpty();
        JsonNode proposal = read(upload("/api/career/profile/import", "file", "cv.docx", docx(cv), token)).get("proposal");
        JsonNode profile = read(post("/api/career/profile/import/accept", proposal, token));
        assertThat(profile.get("doc").get("entries")).hasSize(2);
        assertThat(profile.get("doc").get("skills").get(0).get("source").asString()).isEqualTo("cv");
        assertThat(profile.get("doc").get("links").get(0).get("url").asString()).isEqualTo("https://linkedin.com/in/yasmine-t");
        assertThat(profile.get("doc").get("target").asString()).isEqualTo("Développeuse Angular");
    }

    private static byte[] pdf(String text) throws IOException {
        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            org.apache.pdfbox.pdmodel.PDPage page = new org.apache.pdfbox.pdmodel.PDPage();
            doc.addPage(page);
            org.apache.pdfbox.pdmodel.font.PDType1Font font = new org.apache.pdfbox.pdmodel.font.PDType1Font(
                    org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA);
            try (org.apache.pdfbox.pdmodel.PDPageContentStream content = new org.apache.pdfbox.pdmodel.PDPageContentStream(doc, page)) {
                content.beginText();
                content.setFont(font, 11);
                content.setLeading(15);
                content.newLineAtOffset(50, 740);
                for (String line : text.split("\n")) {
                    content.showText(line);
                    content.newLine();
                }
                content.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] docx(String text) throws IOException {
        try (org.apache.poi.xwpf.usermodel.XWPFDocument doc = new org.apache.poi.xwpf.usermodel.XWPFDocument();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            for (String line : text.split("\n")) {
                doc.createParagraph().createRun().setText(line);
            }
            doc.write(out);
            return out.toByteArray();
        }
    }

    private void job(String key, String source, String zone, String title, String location, String description) {
        jdbc.sql("insert into career.jobs (key, source, zone, title, location, url, description) values (?, ?, ?, ?, ?, ?, ?)")
                .params(key, source, zone, title, location, "https://jobs.example.com/" + key.replace(':', '-'), description)
                .update();
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/internal/chat", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                AI_CALLS.add(exchange.getRequestHeaders().getFirst("Authorization") + " " + body);
                String task = body.replaceAll("(?s).*\"task\"\\s*:\\s*\"([^\"]+)\".*", "$1");
                String data = REPLIES.getOrDefault(task, "{}");
                if (data.startsWith("503")) {
                    reply(exchange, 503, "{\"error\":\"ai_unavailable\",\"message\":\"down\"}");
                    return;
                }
                String text = JSON.writeValueAsString(REPLIES.getOrDefault("text:" + task, "ok"));
                reply(exchange, 200, "{\"text\":" + text + ",\"data\":" + data + ",\"provider\":\"Stub\",\"model\":\"stub\",\"ms\":5}");
            });
            server.createContext("/internal/users/names", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String id = body.replaceAll(".*\\[\"([^\"]+)\".*", "$1");
                reply(exchange, 200, "{\"" + id + "\":\"Sarra Mansour\"}");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void reply(com.sun.net.httpserver.HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
