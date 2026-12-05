package tn.nextrole.career;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.platform.test.ServiceIntegrationTest;
import tools.jackson.databind.JsonNode;

/**
 * The shared candidate context against a stub of ai and account: the onboarding interview does not
 * ask what the profile and the CV already say, and the interview, the CV of an offer, the letter and
 * the preparation all read the same context, without the name or the contact details.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class ContextFlowTest extends ServiceIntegrationTest {

    /** The body of each call to ai's /internal/chat. */
    private static final List<JsonNode> CALLS = new CopyOnWriteArrayList<>();
    private static final Map<String, String> REPLIES = new ConcurrentHashMap<>();
    private static final HttpServer STUB = stub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database(registry, "career");
        String base = "http://localhost:" + STUB.getAddress().getPort();
        registry.add("nextrole.career.ai-url", () -> base);
        registry.add("nextrole.career.account-url", () -> base);
        // Tests never start a real deep search, never a paid call
        registry.add("career.search.auto-when-empty", () -> "false");
        registry.add("career.apify.token", () -> "");
    }

    @AfterAll
    static void stop() {
        STUB.stop(0);
    }

    @Test
    void oneContextForEveryAiFeature() {
        UUID sarra = UUID.randomUUID();
        String token = bearer(sarra, "candidate", "career", "ai");

        // The profile (as an imported CV leaves it): the goal without the city, the education, a job with what was done,
        // three skills and a language; no project, no work mode, no start date
        var saved = put("/api/career/profile", JSON.readTree("""
                {"target":"Développeuse Java","contracts":["cdi"],
                 "entries":[
                   {"kind":"education","title":"Diplôme d’ingénieure en informatique","org":"ESPRIT","dates":"2021 – 2026"},
                   {"kind":"job","title":"Stagiaire développeuse","org":"Vermeg","place":"Tunis","dates":"2025",
                    "bullets":["Développé une API de paiement"],"tools":["Java","Spring Boot"]}],
                 "skills":[{"name":"Java"},{"name":"Spring Boot"},{"name":"Docker"}],
                 "languages":[{"name":"Français","level":"native"}]}"""), token);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        // The CV from it (the AI gives nothing: the profile's words), with the contact details in its header
        REPLIES.put("cv.write", "{}");
        var cv = post("/api/career/cv/create", Map.of("email", "sarra@example.com", "phone", "+216 22 333 444"), token);
        assertThat(cv.statusCode()).as(cv.body()).isEqualTo(200);
        assertThat(read(cv).get("tree").get("header").get("name").asString()).isEqualTo("Sarra Mansour");

        // The interview asks only for the city; education and experience are already known
        JsonNode interview = read(post("/api/career/interview", Map.of("language", "fr"), token));
        assertThat(interview.get("turns")).hasSize(1);
        assertThat(interview.get("turns").get(0).get("question").asString()).isEqualTo("Dans quelle ville aimeriez-vous travailler ?");
        assertThat(states(interview)).containsExactly("current", "known", "known", "todo", "known", "todo");

        // The AI reads the shared context, without the identity
        REPLIES.put("onboarding.interview", "{\"proposal\":{\"profile\":{\"city\":\"Tunis\"}},\"followUp\":null}");
        interview = read(post("/api/career/interview/turns/" + interview.get("currentTurnId").asString() + "/answer",
                Map.of("answer", "À Tunis."), token));
        String prompt = userPrompt("onboarding.interview");
        assertThat(prompt).contains("Ce qu’on sait déjà du candidat", "Poste visé : Développeuse Java", "Contrats voulus : CDI",
                "Stagiaire développeuse · Vermeg · Tunis · 2025", "Développé une API de paiement", "ESPRIT",
                "Compétences : Java, Spring Boot, Docker", "Langues : Français : langue maternelle", "  • Développé");
        assertIdentityOut(prompt);
        read(post("/api/career/interview/turns/" + interview.get("turns").get(0).get("id").asString() + "/proposal",
                Map.of("action", "add"), token));

        // Straight to the projects (theme 4), then skills and languages are skipped: they are known
        assertThat(interview.get("turns").get(1).get("theme").asInt()).isEqualTo(3);
        interview = read(post("/api/career/interview/turns/" + interview.get("currentTurnId").asString() + "/skip", Map.of(), token));
        JsonNode last = interview.get("turns").get(2);
        assertThat(last.get("theme").asInt()).isEqualTo(5);
        assertThat(last.get("question").asString()).startsWith("Pour finir : quel contrat");
        interview = read(post("/api/career/interview/turns/" + last.get("id").asString() + "/skip", Map.of(), token));
        assertThat(interview.get("complete").asBoolean()).isTrue();
        assertThat(interview.get("turns")).hasSize(3);

        // A pasted offer: its CV, its letter and its preparation read the same context
        REPLIES.put("offer.read", """
                {"title":"Développeur Java","company":"Sofrecom","city":"Tunis","language":"fr","skills":["Java","Spring Boot"]}""");
        var added = post("/api/career/applications", Map.of("text", """
                Sofrecom recrute un développeur Java Spring Boot à Tunis.
                Missions : développer des API REST et écrire des tests. Profil : Java, Spring Boot, Docker."""), token);
        assertThat(added.statusCode()).as(added.body()).isEqualTo(201);
        String path = "/api/career/applications/" + read(added).get("id").asString();

        REPLIES.put("cv.offer", "{}");
        assertThat(post(path + "/cv", Map.of("lang", "fr"), token).statusCode()).isEqualTo(200);
        prompt = userPrompt("cv.offer");
        assertThat(prompt).contains("Ce que le candidat cherche :", "Poste visé : Développeuse Java", "\"id\"");
        assertIdentityOut(prompt);

        REPLIES.put("text:letter.write", "Madame, Monsieur,\n\nJ’ai développé une API de paiement chez Vermeg.\n\nCordialement,");
        var letter = post(path + "/letter", Map.of("lang", "fr"), token);
        assertThat(letter.statusCode()).as(letter.body()).isEqualTo(200);
        prompt = userPrompt("letter.write");
        assertThat(prompt).contains("CANDIDATE (facts from the CV and the profile, French)", "Parcours du candidat :",
                "Développé une API de paiement").doesNotContain("Candidatures récentes");
        assertIdentityOut(prompt);
        assertThat(read(letter).get("letter").asString()).endsWith("Sarra Mansour");

        REPLIES.put("interview.prep", """
                {"needs":[{"need":"Java","example":"Le stage chez Vermeg","state":"ready"}],"questions":[{"kind":"technical","text":"Parlez de l’API.","why":"CV"}],"ask":[]}""");
        assertThat(post(path + "/prep", Map.of(), token).statusCode()).isEqualTo(200);
        prompt = userPrompt("interview.prep");
        assertThat(prompt).contains("Ce qu’on sait du candidat :", "Ville souhaitée : Tunis", "Stagiaire développeuse");
        assertIdentityOut(prompt);
    }

    @Test
    void nothingToAskWhenEverythingIsKnown() {
        String token = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        put("/api/career/profile", JSON.readTree("""
                {"target":"Comptable","city":"Sfax","contracts":["cdd"],"workModes":["onsite"],"available":"Tout de suite",
                 "entries":[
                   {"kind":"education","title":"Licence en comptabilité","org":"FSEG Sfax"},
                   {"kind":"job","title":"Assistante comptable","org":"Cabinet","bullets":["Saisi les factures"]},
                   {"kind":"project","title":"Tableau de bord","text":"Suivi des dépenses sous Excel"}],
                 "skills":[{"name":"Excel"},{"name":"Sage"},{"name":"Fiscalité"}],
                 "languages":[{"name":"Arabe","level":"native"}]}"""), token);
        JsonNode interview = read(post("/api/career/interview", Map.of("language", "en"), token));
        assertThat(interview.get("turns")).isEmpty();
        assertThat(interview.get("currentTurnId").isNull()).isTrue();
        assertThat(interview.get("complete").asBoolean()).isTrue();
        assertThat(states(interview)).containsOnly("known");
        assertThat(read(post("/api/career/interview/finish", Map.of(), token)).get("status").asString()).isEqualTo("done");
    }

    // ---------------------------------------------------------------- helpers

    private static List<String> states(JsonNode interview) {
        List<String> out = new java.util.ArrayList<>();
        interview.get("themes").forEach(t -> out.add(t.get("state").asString()));
        return out;
    }

    /** The messages of the last call for this task (not the « redact » list, which carries the name on purpose). */
    private static String userPrompt(String task) {
        JsonNode call = CALLS.reversed().stream().filter(c -> task.equals(c.path("task").asString(""))).findFirst().orElseThrow();
        StringBuilder b = new StringBuilder();
        call.get("messages").forEach(m -> b.append(m.get("content").asString()).append('\n'));
        return b.toString();
    }

    private static void assertIdentityOut(String prompt) {
        assertThat(prompt).doesNotContain("Sarra", "Mansour", "sarra@example.com", "22 333 444");
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/internal/chat", exchange -> {
                JsonNode body = JSON.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                CALLS.add(body);
                String task = body.path("task").asString("");
                String text = JSON.writeValueAsString(REPLIES.getOrDefault("text:" + task, "ok"));
                reply(exchange, 200, "{\"text\":" + text + ",\"data\":" + REPLIES.getOrDefault(task, "{}")
                        + ",\"provider\":\"Stub\",\"model\":\"stub\",\"ms\":5}");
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
