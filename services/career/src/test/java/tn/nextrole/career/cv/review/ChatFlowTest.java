package tn.nextrole.career.cv.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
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

/**
 * « Chat RH » against stubs of ai and account: the recruiter's changes and summaries checked (new facts
 * refused), one summary at a time, accepted changes making exactly one new version, the chat kept per
 * CV, limits on the messages, another candidate refused, and a closed account that loses its chat.
 * No real AI is called.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class ChatFlowTest extends ServiceIntegrationTest {

    private static final List<JsonNode> CALLS = new CopyOnWriteArrayList<>();
    private static final Map<String, String> REPLIES = new ConcurrentHashMap<>();
    private static final HttpServer STUB = stub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database(registry, "career");
        String base = "http://localhost:" + STUB.getAddress().getPort();
        registry.add("nextrole.career.ai-url", () -> base);
        registry.add("nextrole.career.account-url", () -> base);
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
    @Autowired
    List<EventHandler> handlers;

    @Test
    void chatWithTheRecruiter() {
        UUID sarra = UUID.randomUUID();
        String token = bearer(sarra, "candidate", "career", "ai");
        JsonNode made = read(post("/api/career/cvs", Map.of("from", "empty", "name", "CV Java", "targetRole", "Développeuse Java",
                "email", "sarra@example.com"), token));
        String cvId = made.get("id").asString();
        String path = "/api/career/cvs/" + cvId + "/chat";
        JsonNode filled = read(put("/api/career/cvs/" + cvId, Map.of("tree", ReviewChecksTest.goodCv(),
                "version", made.get("version").asInt(), "note", "Rempli"), token));
        int version = filled.get("version").asInt();
        assertThat(read(get(path, token))).isEmpty();

        REPLIES.put("cv.chat", """
                {"message":"Votre CV est clair. Voici mes corrections et trois résumés.",
                 "edits":[
                  {"id":"t4","suggestion":"Conçu une API REST en Java avec Spring Boot pour le module de paiement, testée avec JUnit.","reason":"Verbe plus précis."},
                  {"id":"t5","suggestion":"Développé une API REST chez Orange.","reason":"Nom connu."},
                  {"id":"t1","suggestion":"Un résumé hors des versions.","reason":"x"},
                  {"id":"t77","suggestion":"Inconnu.","reason":"x"}],
                 "summaries":[
                  {"text":"Développeuse **Java** à l’aise avec **Spring Boot** et les **API REST**. Cherche un premier emploi à Tunis.","reason":"Plus direct."},
                  {"text":"Développeuse **Java** avec **5 ans** d’expérience.","reason":"Plus fort."},
                  {"text":"Développeuse **Java** : **Spring Boot**, **JUnit**. Premier emploi à Tunis.","reason":"Plus court."}],
                 "questions":["Combien de clients utilisaient le module de paiement ?"]}""");
        int calls = CALLS.size();
        var sent = post(path, Map.of("text", "Vérifie tout et refais mon résumé."), token);
        assertThat(sent.statusCode()).as(sent.body()).isEqualTo(200);
        JsonNode pair = read(sent);
        assertThat(CALLS).hasSize(calls + 1);
        assertThat(CALLS.getLast().get("task").asString()).isEqualTo("cv.chat");
        String prompt = CALLS.getLast().get("messages").toString();
        assertThat(prompt).doesNotContain("sarra@example.com", "+216", "Mansour").contains("Vérifie tout");
        assertThat(pair).hasSize(2);
        assertThat(pair.get(0).get("role").asString()).isEqualTo("user");
        JsonNode answer = pair.get(1);
        assertThat(answer.get("role").asString()).isEqualTo("assistant");
        assertThat(answer.get("text").asString()).startsWith("Votre CV est clair");
        assertThat(answer.get("refused").asInt()).as("Orange and « 5 ans »").isEqualTo(2);
        assertThat(answer.get("questions").get(0).asString()).contains("Combien de clients");
        JsonNode edits = answer.get("edits");
        assertThat(edits.valueStream().map(e -> e.get("id").asString()).toList()).containsExactly("e4", "s1", "s2");
        assertThat(edits.toString()).doesNotContain("Orange", "5 ans", "hors des versions");
        assertThat(edits.get(0).get("original").asString()).startsWith("Développé une API REST");
        assertThat(edits.get(1).get("original").asString()).startsWith("Développeuse Java, à l’aise");
        String messageId = answer.get("id").asString();
        String apply = path + "/" + messageId + "/apply";

        // Two versions of the summary at once: refused, nothing changes
        int versionsBefore = read(get("/api/career/cvs/" + cvId + "/versions", token)).size();
        var both = post(apply, Map.of("version", version, "decisions", List.of(
                Map.of("id", "s1", "action", "accept"), Map.of("id", "s2", "action", "accept"))), token);
        assertThat(both.statusCode()).isEqualTo(400);
        assertThat(read(both).get("error").asString()).isEqualTo("same_text");

        // Another candidate: not found, nothing sent to the AI
        String other = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        assertThat(get(path, other).statusCode()).isEqualTo(404);
        assertThat(post(path, Map.of("text", "Bonjour"), other).statusCode()).isEqualTo(404);
        assertThat(post(apply, Map.of("version", version, "decisions", List.of(Map.of("id", "e4", "action", "accept"))), other)
                .statusCode()).isEqualTo(404);
        assertThat(delete(path, other).statusCode()).isEqualTo(404);
        assertThat(CALLS).hasSize(calls + 1);

        // Accept one change, edit one summary: exactly one new version
        String mine = "Développeuse **Java** et **Spring Boot**, à Tunis.";
        var applied = post(apply, Map.of("version", version, "decisions", List.of(
                Map.of("id", "e4", "action", "accept"),
                Map.of("id", "s1", "action", "edit", "text", mine),
                Map.of("id", "s2", "action", "reject"))), token);
        assertThat(applied.statusCode()).as(applied.body()).isEqualTo(200);
        JsonNode result = read(applied);
        assertThat(result.get("applied").asInt()).isEqualTo(2);
        assertThat(result.get("rejected").asInt()).isEqualTo(1);
        assertThat(result.get("before").asString()).isNotBlank();
        JsonNode tree = result.get("cv").get("tree");
        assertThat(tree.get("summary").get("fr").asString()).isEqualTo(mine);
        assertThat(tree.get("sections").get(0).get("items").get(0).get("bullets").get(1).get("text").get("fr").asString())
                .startsWith("Conçu une API REST");
        JsonNode versions = read(get("/api/career/cvs/" + cvId + "/versions", token));
        assertThat(versions).hasSize(versionsBefore + 1);
        assertThat(versions.get(0).get("note").asString()).isEqualTo("Chat RH : 2 modifications appliquées");

        // The same change again: its text moved, nothing applied
        var again = post(apply, Map.of("version", result.get("cv").get("version").asInt(),
                "decisions", List.of(Map.of("id", "e4", "action", "accept"))), token);
        assertThat(again.statusCode()).isEqualTo(409);
        assertThat(read(get("/api/career/cvs/" + cvId + "/versions", token))).hasSize(versionsBefore + 1);
        // An old version of the CV: refused
        assertThat(post(apply, Map.of("version", version, "decisions", List.of(Map.of("id", "e4", "action", "reject"))), token)
                .statusCode()).isEqualTo(409);

        // The chat is kept for this CV, with the choices
        JsonNode history = read(get(path, token));
        assertThat(history).hasSize(2);
        assertThat(history.get(1).get("decisions").get("s1").get("action").asString()).isEqualTo("edit");
        assertThat(history.get(1).get("decisions").get("s2").get("action").asString()).isEqualTo("reject");

        // Messages are limited in length
        assertThat(post(path, Map.of("text", "x".repeat(ChatService.MAX_TEXT + 1)), token).statusCode()).isEqualTo(400);
        assertThat(post(path, Map.of("text", " "), token).statusCode()).isEqualTo(400);
        assertThat(CALLS).hasSize(calls + 1);

        // A closed account loses its chat
        EventHandler deleted = handlers.stream().filter(h -> h.type().equals(Event.Types.USER_DELETED)).findFirst().orElseThrow();
        rls.asSystem(() -> deleted.handle(new Event(UUID.randomUUID(), Event.Types.USER_DELETED, OffsetDateTime.now(),
                JSON.readTree("{\"userId\":\"" + sarra + "\"}"))));
        assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from career.cv_chat_messages where user_id = ?")
                .param(sarra).query(Integer.class).single())).isZero();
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
