package tn.nextrole.coach;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tn.nextrole.platform.test.ServiceIntegrationTest;
import tools.jackson.databind.JsonNode;

/**
 * The practice room against stubs of ai and account: questions from the AI, an answer and its
 * feedback, a reply the AI got wrong, the free sessions and the Pass Coach, the question bank, and
 * row-level security between two candidates.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class PracticeFlowTest extends ServiceIntegrationTest {

    private static final List<String> AI_CALLS = new CopyOnWriteArrayList<>();
    private static final List<String> CAREER_CALLS = new CopyOnWriteArrayList<>();
    private static final UUID OFFER_ID = UUID.randomUUID();
    private static final AtomicReference<String> FEEDBACK = new AtomicReference<>();
    private static final HttpServer STUB = stub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database(registry, "coach");
        String base = "http://localhost:" + STUB.getAddress().getPort();
        registry.add("nextrole.coach.ai-url", () -> base);
        registry.add("nextrole.coach.account-url", () -> base);
        registry.add("nextrole.coach.career-url", () -> base);
        registry.add("nextrole.coach.free-sessions-per-week", () -> "2");
    }

    @AfterAll
    static void stop() {
        STUB.stop(0);
    }

    @Autowired
    Rls rls;
    @Autowired
    List<EventHandler> handlers;

    @Test
    void sessionAnswerFeedbackPassAndBank() {
        UUID sarra = UUID.randomUUID();
        String token = bearer(sarra, "candidate", "coach", "ai", "career");

        // Questions from the AI; the candidate's token goes on to ai, her name goes in « redact ».
        var created = post("/api/coach/practice/sessions", Map.of("source", "general", "count", 3, "language", "fr"), token);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonNode session = read(created);
        assertThat(session.get("questions")).hasSize(3);
        assertThat(session.get("questions").get(1).get("kind").asString()).isEqualTo("behavioral");
        assertThat(session.get("questions").get(2).get("kind").asString()).as("unknown kind").isEqualTo("behavioral");
        assertThat(AI_CALLS.getLast()).contains("practice.questions", "\"Sarra\"", "\"Mansour\"", "Bearer ");
        String sessionId = session.get("id").asString();
        String q1 = session.get("questions").get(0).get("id").asString();

        // An answer and its feedback
        FEEDBACK.set("""
                {"answers":{"score":4,"comment":"Clair."},"structure":{"score":9,"comment":"x"},"examples":{"score":3,"comment":"Un chiffre manque."},"strengths":["a","b","c"],"improve":["Dites « je »."]}""");
        JsonNode bad = read(put("/api/coach/practice/sessions/" + sessionId + "/questions/" + q1 + "/answer",
                Map.of("answer", "Je m'appelle Sarra Mansour, j'ai construit une API."), token));
        assertThat(bad.get("answer").asString()).startsWith("Je m'appelle");
        assertThat(bad.get("feedback").isNull()).isTrue();
        assertThat(bad.get("feedbackError").asString()).contains("Redemandez");

        FEEDBACK.set("""
                {"answers":{"score":4,"comment":"Clair."},"structure":{"score":3,"comment":"La situation arrive tard."},"examples":{"score":3,"comment":"Un chiffre manque."},"strengths":["a","b","c"],"improve":["Dites « je »."]}""");
        JsonNode good = read(post("/api/coach/practice/sessions/" + sessionId + "/questions/" + q1 + "/feedback", Map.of(), token));
        assertThat(good.get("feedback").get("structure").get("score").asInt()).isEqualTo(3);
        assertThat(good.get("feedback").get("strengths")).hasSize(2);
        assertThat(AI_CALLS.getLast()).contains("practice.feedback", "j'ai construit une API");

        JsonNode finished = read(post("/api/coach/practice/sessions/" + sessionId + "/finish", Map.of(), token));
        assertThat(finished.get("status").asString()).isEqualTo("done");
        assertThat(finished.get("summary").get("score").asDouble()).isEqualTo(3.3);

        JsonNode progress = read(get("/api/coach/practice/progress", token));
        assertThat(progress.get("criteria").get("answers").asDouble()).isEqualTo(4.0);
        assertThat(progress.get("advice").get(0).asString()).isEqualTo("Dites « je ».");

        // Another candidate sees nothing of it
        String nour = bearer(UUID.randomUUID(), "candidate", "coach", "ai");
        assertThat(get("/api/coach/practice/sessions/" + sessionId, nour).statusCode()).isEqualTo(404);
        assertThat(post("/api/coach/practice/sessions/" + sessionId + "/questions/" + q1 + "/feedback", Map.of(), nour)
                .statusCode()).isEqualTo(404);

        // The bank: an own question, then a session made of picked questions
        var added = post("/api/coach/practice/bank", Map.of("kind", "technical", "text", "Comment testez-vous une API Node.js ?"), token);
        assertThat(added.statusCode()).isEqualTo(201);
        String bankId = read(added).get("id").asString();
        assertThat(post("/api/coach/practice/bank", Map.of("kind", "technical", "text", "Comment testez-vous une API Node.js ?"), token)
                .statusCode()).isEqualTo(409);
        JsonNode picked = read(post("/api/coach/practice/sessions",
                Map.of("source", "bank", "questionIds", List.of(q1), "bankIds", List.of(bankId)), token));
        assertThat(picked.get("questions")).hasSize(2);

        // Spoken: the mode changes, the figures of the recording are kept (cleaned), never the sound
        String pickedId = picked.get("id").asString();
        assertThat(read(put("/api/coach/practice/sessions/" + pickedId + "/mode", Map.of("mode", "audio"), token)).get("mode").asString())
                .isEqualTo("audio");
        assertThat(put("/api/coach/practice/sessions/" + pickedId + "/mode", Map.of("mode", "voice"), token).statusCode()).isEqualTo(400);
        String p1 = picked.get("questions").get(0).get("id").asString();
        JsonNode spoken = read(put("/api/coach/practice/sessions/" + pickedId + "/questions/" + p1 + "/answer", Map.of(
                "answer", "Euh, j'ai écrit des tests avec Jest, en fait.",
                "metrics", Map.of("seconds", 42.37, "speechSeconds", 38, "wpm", 118, "pauses", 2, "longestPause", 4.2,
                        "fillers", Map.of("euh", 1, "en fait", 1, "<b>", 3), "light", "ok", "emotion", "calm")), token));
        assertThat(spoken.get("metrics").get("seconds").asDouble()).isEqualTo(42.4);
        assertThat(spoken.get("metrics").get("fillers")).hasSize(2);
        assertThat(spoken.get("metrics").has("emotion")).isFalse();
        assertThat(spoken.get("takes").asInt()).isEqualTo(1);
        assertThat(AI_CALLS.getLast()).contains("transcrite automatiquement");
        JsonNode spokenDone = read(post("/api/coach/practice/sessions/" + pickedId + "/finish", Map.of(), token));
        assertThat(spokenDone.get("summary").get("spoken").get("wpm").asInt()).isEqualTo(118);
        assertThat(spokenDone.get("summary").get("spoken").get("fillers").asInt()).isEqualTo(2);
        assertThat(read(get("/api/coach/practice/progress", token)).get("spoken").get("recent").get("pauses").asInt()).isEqualTo(2);

        // Two free sessions a week: the third waits for a Pass Coach
        JsonNode home = read(get("/api/coach/practice", token));
        assertThat(home.get("freeLeft").asInt()).isZero();
        var refused = post("/api/coach/practice/sessions", Map.of("source", "general"), token);
        assertThat(refused.statusCode()).isEqualTo(402);
        assertThat(read(refused).get("error").asString()).isEqualTo("pass_required");

        EventHandler pass = handlers.stream().filter(h -> h.type().equals(Event.Types.PASS_ACTIVATED)).findFirst().orElseThrow();
        UUID order = UUID.randomUUID();
        Event paid = new Event(UUID.randomUUID(), Event.Types.PASS_ACTIVATED, OffsetDateTime.now(), JSON.readTree(
                "{\"userId\":\"" + sarra + "\",\"orderId\":\"" + order + "\",\"days\":30}"));
        rls.asSystem(() -> pass.handle(paid));
        rls.asSystem(() -> pass.handle(paid));
        JsonNode withPass = read(get("/api/coach/practice", token));
        assertThat(withPass.get("pass").get("days").asInt()).isEqualTo(30);
        assertThat(withPass.get("freeLeft").isNull()).isTrue();
        assertThat(post("/api/coach/practice/sessions", Map.of("source", "general"), token).statusCode()).isEqualTo(201);

        // A session on one of her offers: career is read with her own token, the offer goes to the AI as context
        var onOffer = post("/api/coach/practice/sessions", Map.of("source", "offer", "offerId", OFFER_ID, "count", 2), token);
        assertThat(onOffer.statusCode()).as(onOffer.body()).isEqualTo(201);
        JsonNode offerSession = read(onOffer);
        assertThat(offerSession.get("title").asString()).isEqualTo("Offre : Développeur Java · Vermeg");
        assertThat(offerSession.get("offerId").asString()).isEqualTo(OFFER_ID.toString());
        assertThat(offerSession.get("questions")).hasSize(2);
        assertThat(CAREER_CALLS.getLast()).startsWith("Bearer ");
        assertThat(AI_CALLS.getLast()).contains("practice.questions", "API de paiement");
        assertThat(post("/api/coach/practice/sessions", Map.of("source", "offer", "offerId", UUID.randomUUID()), token).statusCode())
                .isEqualTo(404);
        assertThat(post("/api/coach/practice/sessions", Map.of("source", "offer"), token).statusCode()).isEqualTo(400);

        assertThat(delete("/api/coach/practice/sessions/" + sessionId, token).statusCode()).isEqualTo(204);
        assertThat(get("/api/coach/practice/sessions/" + sessionId, token).statusCode()).isEqualTo(404);
        assertThat(get("/api/coach/practice", null).statusCode()).isEqualTo(401);
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/internal/chat", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                AI_CALLS.add(exchange.getRequestHeaders().getFirst("Authorization") + " " + body);
                String data = body.contains("practice.feedback") ? FEEDBACK.get() : """
                        {"questions":[{"kind":"intro","text":"Présentez-vous en deux minutes.","expects":"Parcours, savoir-faire, ce que vous cherchez."},
                        {"kind":"behavioral","text":"Parlez-nous d’un problème difficile que vous avez résolu.","expects":"Situation, action, résultat."},
                        {"kind":"mystery","text":"Pourquoi nous ?"},{"kind":"intro","text":"x"}]}""";
                reply(exchange, "{\"text\":\"ok\",\"data\":" + data + ",\"provider\":\"Stub\",\"model\":\"stub\",\"ms\":5}");
            });
            server.createContext("/api/career/applications/", exchange -> {
                CAREER_CALLS.add(exchange.getRequestHeaders().getFirst("Authorization"));
                if (!exchange.getRequestURI().getPath().equals("/api/career/applications/" + OFFER_ID + "/offer")) {
                    exchange.sendResponseHeaders(404, -1);
                    exchange.close();
                    return;
                }
                reply(exchange, "{\"id\":\"" + OFFER_ID + "\",\"title\":\"Développeur Java\",\"company\":\"Vermeg\",\"city\":\"Tunis\","
                        + "\"text\":\"Vous développerez une API de paiement en Spring Boot.\",\"language\":\"fr\"}");
            });
            server.createContext("/internal/users/names", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String id = body.replaceAll(".*\\[\"([^\"]+)\".*", "$1");
                reply(exchange, "{\"" + id + "\":\"Sarra Mansour\"}");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void reply(com.sun.net.httpserver.HttpExchange exchange, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
