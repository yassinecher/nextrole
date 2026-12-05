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
import java.util.concurrent.atomic.AtomicBoolean;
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
 * Lot CV-4 « Revue et corrections » against stubs of ai and account: the code's checks, the AI's
 * corrections that bring new facts refused, the review cached per CV version, accept/refuse/edit
 * making exactly one new version (the one before restorable), a review without the AI, another
 * candidate's CV refused, and a closed account that loses its reviews. No real AI is called.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class ReviewFlowTest extends ServiceIntegrationTest {

    private static final List<JsonNode> CALLS = new CopyOnWriteArrayList<>();
    private static final Map<String, String> REPLIES = new ConcurrentHashMap<>();
    private static final AtomicBoolean AI_DOWN = new AtomicBoolean();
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
    void reviewCorrectAndKeepVersions() {
        UUID sarra = UUID.randomUUID();
        String token = bearer(sarra, "candidate", "career", "ai");
        JsonNode made = read(post("/api/career/cvs", Map.of("from", "empty", "name", "CV Java", "targetRole", "Développeuse Java",
                "email", "sarra@example.com"), token));
        String cvId = made.get("id").asString();
        String path = "/api/career/cvs/" + cvId + "/review";
        var saved = put("/api/career/cvs/" + cvId, Map.of("tree", ReviewChecksTest.goodCv(), "version", made.get("version").asInt(),
                "note", "Rempli"), token);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        int version = read(saved).get("version").asInt();
        assertThat(get(path, token).statusCode()).as("no review yet").isEqualTo(204);

        // The AI's review: two corrections bring facts absent from the CV (an employer, a number) and are refused
        REPLIES.put("cv.review", """
                {"scores":{"content":70,"relevance":80},
                 "strengths":["API REST en Java avec Spring Boot."],
                 "weaknesses":[{"topic":"achievements","text":"Peu de résultats chiffrés.","why":"Un résultat montre l’effet de votre travail.","priority":"high"},
                               {"topic":"moon","text":"x","why":"y","priority":"high"}],
                 "corrections":[
                  {"id":"t1","suggestion":"Développeuse Java à l’aise avec Spring Boot et les API REST, qui cherche un premier emploi à Tunis.","reason":"Plus direct.","priority":"medium"},
                  {"id":"t2","suggestion":"Ingénieure Java chez Orange","reason":"Plus fort.","priority":"high"},
                  {"id":"t3","suggestion":"Développé une API REST utilisée par 2000 clients.","reason":"Un chiffre.","priority":"high"},
                  {"id":"t4","suggestion":"Conçu une API REST en Java avec Spring Boot pour le module de paiement, testée avec JUnit.","reason":"Verbe plus précis.","priority":"high"},
                  {"id":"t5","suggestion":"Testé le module de paiement avec JUnit.","reason":"Plus court.","priority":"low"},
                  {"id":"t99","suggestion":"Inconnu.","reason":"x","priority":"low"}]}""");
        int calls = CALLS.size();
        var asked = post(path, Map.of(), token);
        assertThat(asked.statusCode()).as(asked.body()).isEqualTo(200);
        JsonNode review = read(asked);
        assertThat(CALLS).hasSize(calls + 1);
        assertThat(review.get("cached").asBoolean()).isFalse();
        assertThat(review.get("current").asBoolean()).isTrue();
        assertThat(review.get("estimate").asString()).contains("estimations", "ne prédisent jamais");
        assertThat(review.get("scores").get("content").get("value").asInt()).isEqualTo(70);
        assertThat(review.get("scores").get("relevance").get("value").asInt()).isEqualTo(80);
        assertThat(review.get("scores").get("ats").get("by").asString()).isEqualTo("code");
        assertThat(review.get("refused").asInt()).isEqualTo(2);
        JsonNode corrections = review.get("corrections");
        assertThat(corrections).hasSize(3);
        assertThat(corrections.get(0).get("id").asString()).as("ranked by priority").isEqualTo("c4");
        assertThat(corrections.get(2).get("id").asString()).isEqualTo("c5");
        assertThat(corrections.toString()).doesNotContain("Orange", "2000");
        JsonNode first = corrections.get(0);
        assertThat(first.get("original").asString()).startsWith("Développé une API REST");
        assertThat(first.get("reason").asString()).isEqualTo("Verbe plus précis.");
        assertThat(review.get("weaknesses").toString()).contains("Peu de résultats chiffrés.").doesNotContain("moon");
        assertThat(review.get("weaknesses")).allMatch(w -> !w.get("why").asString().isBlank());
        assertThat(review.get("checks")).isNotEmpty();
        // Nothing that says who she is goes to the AI
        String sent = CALLS.getLast().get("messages").toString();
        assertThat(sent).doesNotContain("sarra@example.com", "+216", "Mansour");
        assertThat(CALLS.getLast().get("task").asString()).isEqualTo("cv.review");

        // Asked again for the same version: read back, no second AI call
        JsonNode again = read(post(path, Map.of(), token));
        assertThat(CALLS).hasSize(calls + 1);
        assertThat(again.get("cached").asBoolean()).isTrue();
        assertThat(again.get("id").asString()).isEqualTo(review.get("id").asString());
        assertThat(read(get(path, token)).get("id").asString()).isEqualTo(review.get("id").asString());

        // Against a pasted offer: a skill the offer asks for never enters the CV
        REPLIES.put("cv.review", """
                {"scores":{"content":70,"relevance":40},"strengths":[],"weaknesses":[],
                 "corrections":[{"id":"t4","suggestion":"Conçu une API REST en Java avec Spring Boot et Docker.","reason":"L’offre demande Docker.","priority":"high"}]}""");
        JsonNode withOffer = read(post(path, Map.of("jobDescription", "Développeur Java. Docker et Kubernetes exigés."), token));
        assertThat(CALLS).hasSize(calls + 2);
        assertThat(withOffer.get("hasJob").asBoolean()).isTrue();
        assertThat(withOffer.get("corrections")).isEmpty();
        assertThat(withOffer.get("refused").asInt()).isEqualTo(1);

        // Another candidate: the CV and its review are not found
        String other = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        String reviewId = review.get("id").asString();
        assertThat(get(path, other).statusCode()).isEqualTo(404);
        assertThat(post(path, Map.of(), other).statusCode()).isEqualTo(404);
        assertThat(post(path + "/" + reviewId + "/apply", Map.of("version", version,
                "decisions", List.of(Map.of("id", "c4", "action", "accept"))), other).statusCode()).isEqualTo(404);
        assertThat(CALLS).hasSize(calls + 2);

        // Accept one, refuse one, edit one: exactly one new version
        int versionsBefore = read(get("/api/career/cvs/" + cvId + "/versions", token)).size();
        String beforeId = read(get("/api/career/cvs/" + cvId + "/versions", token)).get(0).get("id").asString();
        var applied = post(path + "/" + reviewId + "/apply", Map.of("version", version, "decisions", List.of(
                Map.of("id", "c4", "action", "accept"),
                Map.of("id", "c5", "action", "reject"),
                Map.of("id", "c1", "action", "edit", "text", "Développeuse Java (Spring Boot, API REST), à Tunis."))), token);
        assertThat(applied.statusCode()).as(applied.body()).isEqualTo(200);
        JsonNode result = read(applied);
        assertThat(result.get("applied").asInt()).isEqualTo(2);
        assertThat(result.get("rejected").asInt()).isEqualTo(1);
        assertThat(result.get("before").asString()).isEqualTo(beforeId);
        JsonNode tree = result.get("cv").get("tree");
        assertThat(tree.get("summary").get("fr").asString()).isEqualTo("Développeuse Java (Spring Boot, API REST), à Tunis.");
        JsonNode bullets = tree.get("sections").get(0).get("items").get(0).get("bullets");
        assertThat(bullets.get(1).get("text").get("fr").asString()).startsWith("Conçu une API REST");
        assertThat(bullets.get(0).get("text").asString()).as("not proposed: unchanged").startsWith("Développé une API REST");
        assertThat(bullets.get(2).get("text").asString()).as("refused: unchanged").startsWith("Développé une API REST");
        JsonNode versions = read(get("/api/career/cvs/" + cvId + "/versions", token));
        assertThat(versions).hasSize(versionsBefore + 1);
        assertThat(versions.get(0).get("note").asString()).isEqualTo("Revue : 2 corrections appliquées");
        JsonNode reread = read(get(path, token));
        assertThat(reread.get("current").asBoolean()).as("the CV changed since").isFalse();
        assertThat(reread.get("decisions").get("c5").get("action").asString()).isEqualTo("reject");

        // The same review again: the CV changed, nothing applied
        assertThat(post(path + "/" + reviewId + "/apply", Map.of("version", result.get("cv").get("version").asInt(),
                "decisions", List.of(Map.of("id", "c5", "action", "accept"))), token).statusCode()).isEqualTo(409);
        assertThat(read(get("/api/career/cvs/" + cvId + "/versions", token))).hasSize(versionsBefore + 1);

        // The CV before the corrections comes back
        JsonNode restored = read(post("/api/career/cvs/" + cvId + "/versions/" + beforeId + "/restore", Map.of(), token));
        assertThat(restored.get("tree").get("summary").asString()).startsWith("Développeuse Java, à l’aise");

        // The AI down: the code's checks still come, and the next ask calls the AI again
        AI_DOWN.set(true);
        JsonNode down = read(post(path, Map.of(), token));
        assertThat(down.get("aiError").asString()).contains("L’IA ne répond pas");
        assertThat(down.get("scores").get("content").get("by").asString()).isEqualTo("code");
        assertThat(down.get("corrections")).isEmpty();
        assertThat(down.get("checks")).isNotEmpty();
        AI_DOWN.set(false);
        int beforeRetry = CALLS.size();
        JsonNode retried = read(post(path, Map.of(), token));
        assertThat(CALLS).hasSize(beforeRetry + 1);
        assertThat(retried.has("aiError")).isFalse();

        // A closed account loses its reviews
        EventHandler deleted = handlers.stream().filter(h -> h.type().equals(Event.Types.USER_DELETED)).findFirst().orElseThrow();
        rls.asSystem(() -> deleted.handle(new Event(UUID.randomUUID(), Event.Types.USER_DELETED, OffsetDateTime.now(),
                JSON.readTree("{\"userId\":\"" + sarra + "\"}"))));
        assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from career.cv_reviews where user_id = ?")
                .param(sarra).query(Integer.class).single())).isZero();
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/internal/chat", exchange -> {
                JsonNode body = JSON.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                CALLS.add(body);
                if (AI_DOWN.get()) {
                    reply(exchange, 503, "{\"error\":\"ai_unavailable\",\"message\":\"down\"}");
                    return;
                }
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
