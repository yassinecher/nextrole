package tn.nextrole.career.assistant;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.test.ServiceIntegrationTest;
import tools.jackson.databind.JsonNode;

/**
 * The career assistant against stubs of ai, account and coach: the tools chosen by the AI run for the candidate only,
 * the offers come back as cards from the search (never from the AI's text), an unknown tool is ignored, coach's history
 * is read with the candidate's token, nothing is kept when the AI fails, the history is per candidate. No real AI.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class AssistantFlowTest extends ServiceIntegrationTest {

    private static final List<JsonNode> CALLS = new CopyOnWriteArrayList<>();
    private static final Map<String, String> REPLIES = new ConcurrentHashMap<>();
    private static final List<String> COACH = new CopyOnWriteArrayList<>();
    private static final HttpServer STUB = stub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database(registry, "career");
        String base = "http://localhost:" + STUB.getAddress().getPort();
        registry.add("nextrole.career.ai-url", () -> base);
        registry.add("nextrole.career.account-url", () -> base);
        registry.add("nextrole.career.coach-url", () -> base);
        registry.add("career.search.auto-when-empty", () -> "false");
        registry.add("career.apify.token", () -> "");
    }

    @AfterAll
    static void stop() {
        STUB.stop(0);
    }

    @Autowired
    Rls rls;
    @Autowired
    JdbcClient jdbc;

    @Test
    void answersFromItsToolsAndKeepsTheConversation() {
        UUID me = UUID.randomUUID();
        String token = bearer(me, "candidate", "career", "ai");
        String tag = "as" + UUID.randomUUID().toString().substring(0, 6);
        rls.asSystem(() -> jdbc.sql("""
                        insert into career.jobs (key, source, zone, title, company, location, url, description, found_at)
                        values (?, 'Keejob', 'tunisia', ?, ?, 'Tunis', ?, ?, now() - interval '1 day')""")
                .params(tag, "Développeur Angular " + tag, "Société " + tag, "https://jobs.example.com/" + tag,
                        "Angular et TypeScript, 2 ans d'expérience, poste hybride.")
                .update());
        assertThat(put("/api/career/profile", JSON.readTree("""
                {"target":"Développeur Angular","skills":[{"name":"Angular"}]}"""), token).statusCode()).isEqualTo(200);
        assertThat(read(get("/api/career/assistant/threads", token))).isEmpty();

        REPLIES.put("assistant.plan", """
                {"tools":[{"name":"search_offers","args":{"q":"%s","country":"","mode":""}},{"name":"interview_history","args":{}},
                          {"name":"delete_account","args":{}}]}""".formatted(tag));
        REPLIES.put("assistant.answer", "{\"answer\":\"J’ai trouvé une offre Angular à Tunis : regardez-la d’abord.\"}");
        int calls = CALLS.size();
        var sent = post("/api/career/assistant/messages", Map.of("text", "Trouve-moi des offres Angular"), token);
        assertThat(sent.statusCode()).as(sent.body()).isEqualTo(200);
        JsonNode view = read(sent);
        assertThat(CALLS).hasSize(calls + 2);
        assertThat(CALLS.get(calls).get("task").asString()).isEqualTo("assistant.plan");
        assertThat(CALLS.get(calls + 1).get("task").asString()).isEqualTo("assistant.answer");
        // The AI answers from what the tools returned: the offer and the interview history are in its prompt
        String prompt = CALLS.get(calls + 1).get("messages").toString();
        assertThat(prompt).contains("Développeur Angular " + tag, "reponses_notees");
        assertThat(COACH).isNotEmpty();
        assertThat(COACH.getLast()).startsWith("Bearer ");

        assertThat(view.get("title").asString()).isEqualTo("Trouve-moi des offres Angular");
        JsonNode messages = view.get("messages");
        assertThat(messages).hasSize(2);
        JsonNode answer = messages.get(1);
        assertThat(answer.get("role").asString()).isEqualTo("assistant");
        assertThat(answer.get("text").asString()).startsWith("J’ai trouvé");
        // Two tools shown, the unknown one ignored
        assertThat(answer.get("tools")).hasSize(2);
        assertThat(answer.get("tools").get(0).get("label").asString()).isEqualTo("Recherche d’offres");
        assertThat(answer.get("tools").toString()).doesNotContain("delete_account");
        // The offer card comes from the search, not from the AI
        assertThat(answer.get("cards")).hasSize(1);
        assertThat(answer.get("cards").get(0).get("title").asString()).isEqualTo("Développeur Angular " + tag);
        assertThat(answer.get("cards").get(0).get("url").asString()).isEqualTo("https://jobs.example.com/" + tag);

        // A second message in the same conversation: the AI reads what was said before
        String threadId = view.get("threadId").asString();
        REPLIES.put("assistant.plan", "{\"tools\":[]}");
        REPLIES.put("assistant.answer", "{\"answer\":\"Avec plaisir.\"}");
        var again = post("/api/career/assistant/messages", Map.of("threadId", threadId, "text", "Merci"), token);
        assertThat(again.statusCode()).as(again.body()).isEqualTo(200);
        assertThat(read(again).get("messages")).hasSize(4);
        assertThat(CALLS.getLast().get("messages").toString()).contains("Trouve-moi des offres Angular");
        assertThat(read(again).get("messages").get(3).get("tools")).isEmpty();

        // The AI fails: nothing is kept
        REPLIES.put("assistant.answer", "{\"answer\":\"\"}");
        assertThat(post("/api/career/assistant/messages", Map.of("threadId", threadId, "text", "Et alors ?"), token).statusCode())
                .isEqualTo(503);
        assertThat(read(get("/api/career/assistant/threads/" + threadId, token)).get("messages")).hasSize(4);

        // History per candidate
        JsonNode threads = read(get("/api/career/assistant/threads", token));
        assertThat(threads).hasSize(1);
        assertThat(threads.get(0).get("messages").asInt()).isEqualTo(4);
        String other = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        assertThat(read(get("/api/career/assistant/threads", other))).isEmpty();
        assertThat(get("/api/career/assistant/threads/" + threadId, other).statusCode()).isEqualTo(404);
        assertThat(post("/api/career/assistant/messages", Map.of("threadId", threadId, "text", "Bonjour"), other).statusCode())
                .isEqualTo(404);
        assertThat(delete("/api/career/assistant/threads/" + threadId, other).statusCode()).isEqualTo(404);
        assertThat(post("/api/career/assistant/messages", Map.of("text", " "), token).statusCode()).isEqualTo(400);
        assertThat(get("/api/career/assistant/threads", null).statusCode()).isEqualTo(401);

        assertThat(delete("/api/career/assistant/threads/" + threadId, token).statusCode()).isEqualTo(204);
        assertThat(read(get("/api/career/assistant/threads", token))).isEmpty();
        // The database is shared with the other tests, which count the offers
        rls.asSystem(() -> jdbc.sql("delete from career.jobs where key = ?").param(tag).update());
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/internal/chat", exchange -> {
                JsonNode body = JSON.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                CALLS.add(body);
                String task = body.path("task").asString("");
                reply(exchange, 200, "{\"text\":\"ok\",\"data\":" + REPLIES.getOrDefault(task, "{}")
                        + ",\"provider\":\"Stub\",\"model\":\"stub\",\"ms\":5}");
            });
            server.createContext("/internal/users/names", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String id = body.replaceAll(".*\\[\"([^\"]+)\".*", "$1");
                reply(exchange, 200, "{\"" + id + "\":\"Amine Ben Salah\"}");
            });
            server.createContext("/api/coach/practice/progress", exchange -> {
                COACH.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
                reply(exchange, 200, """
                        {"answers":6,"criteria":{"answers":3.5,"structure":2.8,"examples":3.1},"kinds":[],"advice":["Ajoutez un chiffre."],
                         "focus":"behavioral","sessions":[{"title":"Entretien général","createdAt":"2026-12-01T10:00:00Z","score":3.1}]}""");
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
