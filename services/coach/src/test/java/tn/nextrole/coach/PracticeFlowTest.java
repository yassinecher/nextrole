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
    private static final java.util.concurrent.atomic.AtomicInteger WRITTEN = new java.util.concurrent.atomic.AtomicInteger();
    /** ai's answer for the plan's interviews; null: ai does not answer (coach keeps its former weekly rule). */
    private static final AtomicReference<String> QUOTA = new AtomicReference<>();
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

    @Autowired
    org.springframework.jdbc.core.simple.JdbcClient jdbc;

    private long outbox(String type, String sessionId) {
        return rls.asSystem(() -> jdbc.sql("select count(*) from platform.outbox where type = ? and payload->>'sessionId' = ?")
                .params(type, sessionId).query(Long.class).single());
    }

    @Test
    void thePlanCountsCompletedInterviewsPerMonth() {
        UUID amira = UUID.randomUUID();
        String token = bearer(amira, "candidate", "coach", "ai", "career");
        try {
            // Free: 2 a month, 1 completed: one more may start
            QUOTA.set("{\"plan\":\"free\",\"limit\":2,\"completed\":1,\"unfinished\":0,\"left\":1,\"resetsAt\":\"2027-01-01T00:00:00+01:00\"}");
            JsonNode home = read(get("/api/coach/practice", token));
            assertThat(home.get("period").asString()).isEqualTo("month");
            assertThat(home.get("freeLeft").asInt()).isEqualTo(1);
            var first = post("/api/coach/practice/sessions", Map.of("source", "general", "count", 2), token);
            assertThat(first.statusCode()).as(first.body()).isEqualTo(201);
            // Started and not finished: it keeps its place, no second one
            JsonNode after = read(get("/api/coach/practice", token));
            assertThat(after.get("freeLeft").asInt()).isZero();
            assertThat(after.get("open").asInt()).isEqualTo(1);
            var second = post("/api/coach/practice/sessions", Map.of("source", "general", "count", 2), token);
            assertThat(second.statusCode()).isEqualTo(429);
            assertThat(read(second).get("error").asString()).isEqualTo("quota_reached");
            assertThat(read(second).get("message").asString()).contains("Terminez ou supprimez");
            // Both completed: the month is used
            rls.asSystem(() -> jdbc.sql("update coach.sessions set status = 'done', finished_at = now() where user_id = ?").param(amira).update());
            QUOTA.set("{\"plan\":\"free\",\"limit\":2,\"completed\":2,\"unfinished\":0,\"left\":0,\"resetsAt\":\"2027-01-01T00:00:00+01:00\"}");
            var third = post("/api/coach/practice/sessions", Map.of("source", "general", "count", 2), token);
            assertThat(third.statusCode()).isEqualTo(429);
            assertThat(read(third).get("message").asString()).contains("entretiens du mois");
            // A plan without a limit
            QUOTA.set("{\"plan\":\"t\",\"limit\":null,\"completed\":2,\"unfinished\":0,\"left\":null,\"resetsAt\":null}");
            assertThat(read(get("/api/coach/practice", token)).get("freeLeft").isNull()).isTrue();
        } finally {
            QUOTA.set(null);
        }
    }

    @Test
    void sessionAnswerFeedbackPassAndBank() {
        UUID sarra = UUID.randomUUID();
        String token = bearer(sarra, "candidate", "coach", "ai", "career");

        // Questions from the AI; the candidate's token goes on to ai, her name goes in « redact ».
        // The session starts with two questions written from her context (career, her own token); the third waits.
        var created = post("/api/coach/practice/sessions", Map.of("source", "general", "count", 3, "language", "fr"), token);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonNode session = read(created);
        assertThat(session.get("planned").asInt()).isEqualTo(3);
        assertThat(session.get("questions")).hasSize(2);
        assertThat(session.get("questions").get(0).get("kind").asString()).isEqualTo("intro");
        assertThat(session.get("questions").get(1).get("kind").asString()).as("unknown kind: the plan's").isEqualTo("technical");
        assertThat(AI_CALLS.getLast()).contains("practice.questions", "\"Sarra\"", "\"Mansour\"", "Bearer ",
                "API de paiement chez Vermeg", "behavioral, technical");
        assertThat(CAREER_CALLS).anyMatch(c -> c.startsWith("context Bearer "));
        String sessionId = session.get("id").asString();
        String q1 = session.get("questions").get(0).get("id").asString();
        // §8: the AI's work counts for this session, and ai hears that an interview started
        assertThat(AI_CALLS.getLast()).contains("\"sessionId\":\"" + sessionId + "\"", "\"language\":\"fr\"");
        assertThat(outbox("coach.practice_started", sessionId)).isEqualTo(1);

        // The next question: from the answers so far, never one already asked; then nothing more to write
        int calls = AI_CALLS.size();
        JsonNode third = read(post("/api/coach/practice/sessions/" + sessionId + "/next", Map.of(), token));
        assertThat(third.get("questions")).hasSize(3);
        assertThat(AI_CALLS.getLast()).contains("Questions déjà posées", "Présentez votre parcours", "situational, situational");
        List<String> texts = new java.util.ArrayList<>();
        third.get("questions").forEach(q -> texts.add(q.get("text").asString()));
        assertThat(texts).as("the stub repeats the first question first: it is dropped").doesNotHaveDuplicates();
        assertThat(texts.getLast()).startsWith("Qu’avez-vous testé");
        assertThat(third.get("questions").get(2).get("position").asInt()).isEqualTo(3);
        assertThat(read(post("/api/coach/practice/sessions/" + sessionId + "/next", Map.of(), token)).get("questions")).hasSize(3);
        assertThat(AI_CALLS).hasSize(calls + 1);

        // The voice of the call: its instructions come from the server, and the question it asked joins the session
        JsonNode door = read(post("/api/coach/practice/sessions/" + sessionId + "/call", Map.of(), token));
        assertThat(door.get("url").asString()).isEqualTo("wss://google.test/t1");
        assertThat(AI_CALLS.getLast()).startsWith("live ").contains("API de paiement chez Vermeg", "question 1, behavioral", "\"Sarra\"");
        assertThat(post("/api/coach/practice/sessions/" + sessionId + "/call", Map.of(), bearer(UUID.randomUUID(), "candidate", "coach", "ai", "career"))
                .statusCode()).isEqualTo(404);
        assertThat(read(post("/api/coach/practice/sessions/" + sessionId + "/next", Map.of("text", "Et le résultat, quel était-il ?"), token))
                .get("questions")).as("the session has all its questions").hasSize(3);
        AI_CALLS.removeLast();

        // An answer saved at once (the feedback comes after), then its feedback
        FEEDBACK.set("""
                {"answers":{"score":4,"comment":"Clair."},"structure":{"score":9,"comment":"x"},"examples":{"score":3,"comment":"Un chiffre manque."},"strengths":["a","b","c"],"improve":["Dites « je »."]}""");
        JsonNode saved = read(put("/api/coach/practice/sessions/" + sessionId + "/questions/" + q1 + "/answer",
                Map.of("answer", "Je m'appelle Sarra Mansour, j'ai construit une API.", "withFeedback", false), token));
        assertThat(saved.get("answer").asString()).startsWith("Je m'appelle");
        assertThat(AI_CALLS).as("no AI call to save an answer").hasSize(calls + 1);
        JsonNode bad = read(post("/api/coach/practice/sessions/" + sessionId + "/questions/" + q1 + "/feedback?again=false", Map.of(), token));
        assertThat(bad.get("feedback").isNull()).isTrue();
        assertThat(bad.get("feedbackError").asString()).contains("Redemandez");
        assertThat(AI_CALLS).as("an unusable reply is asked once more").hasSize(calls + 3);

        FEEDBACK.set("""
                {"answers":{"score":4,"comment":"Clair."},"structure":{"score":3,"comment":"La situation arrive tard."},"examples":{"score":3,"comment":"Un chiffre manque."},
                 "verdict":"Une bonne base, sans résultat.","strengths":["a","b","c"],"improve":["Dites « je ».","Ajoutez un chiffre.","Finissez par le résultat.","x"],
                 "better":"J’ai construit une API de paiement chez [à compléter : entreprise].",
                 "other":"Chez Vermeg, j’ai d’abord écrit [à compléter : tests], puis [à compléter : résultat]."}""");
        JsonNode good = read(post("/api/coach/practice/sessions/" + sessionId + "/questions/" + q1 + "/feedback?again=false", Map.of(), token));
        assertThat(good.get("feedback").get("structure").get("score").asInt()).isEqualTo(3);
        assertThat(good.get("feedback").get("strengths")).hasSize(2);
        assertThat(good.get("feedback").get("improve")).hasSize(3);
        assertThat(good.get("feedback").get("verdict").asString()).startsWith("Une bonne base");
        assertThat(good.get("feedback").get("better").asString()).contains("[à compléter");
        assertThat(good.get("feedback").get("other").asString()).startsWith("Chez Vermeg");
        assertThat(AI_CALLS.getLast()).contains("practice.feedback", "j'ai construit une API", "API de paiement chez Vermeg", "\"required\":[\"answers\",\"better\"");
        int afterFeedback = AI_CALLS.size();
        assertThat(afterFeedback).isEqualTo(calls + 4);
        assertThat(read(post("/api/coach/practice/sessions/" + sessionId + "/questions/" + q1 + "/feedback?again=false", Map.of(), token))
                .get("feedback").get("verdict").isString()).isTrue();
        assertThat(AI_CALLS).as("a feedback already there is not asked again").hasSize(afterFeedback);

        JsonNode finished = read(post("/api/coach/practice/sessions/" + sessionId + "/finish", Map.of(), token));
        assertThat(finished.get("status").asString()).isEqualTo("done");
        assertThat(outbox("coach.practice_reported", sessionId)).as("the report is written: completed").isEqualTo(1);
        assertThat(finished.get("summary").get("score").asDouble()).isEqualTo(3.3);

        JsonNode progress = read(get("/api/coach/practice/progress", token));
        assertThat(progress.get("criteria").get("answers").asDouble()).isEqualTo(4.0);
        assertThat(progress.get("advice").toString()).contains("Dites « je ».", "Ajoutez un chiffre.");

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
                "metrics", Map.of("seconds", 42.37, "speechSeconds", 38, "wpm", 118, "pauses", 2, "longestPause", 4.2, "aiSeconds", 9.6,
                        "aiDelay", 2.4, "fillers", Map.of("euh", 1, "en fait", 1, "<b>", 3), "light", "ok", "emotion", "calm")), token));
        assertThat(spoken.get("metrics").get("seconds").asDouble()).isEqualTo(42.4);
        assertThat(spoken.get("metrics").get("fillers")).hasSize(2);
        assertThat(spoken.get("metrics").has("emotion")).isFalse();
        assertThat(spoken.get("takes").asInt()).isEqualTo(1);
        assertThat(AI_CALLS.getLast()).contains("transcrite automatiquement");
        // The candidate had something to add: the same take, longer
        assertThat(read(put("/api/coach/practice/sessions/" + pickedId + "/questions/" + p1 + "/answer", Map.of(
                "answer", "Euh, j'ai écrit des tests avec Jest, en fait. Et aussi avec Cypress.", "withFeedback", false, "more", true,
                "metrics", Map.of("seconds", 50, "wpm", 118, "pauses", 2, "aiSeconds", 9.6, "aiDelay", 2.4,
                        "fillers", Map.of("euh", 1, "en fait", 1))), token)).get("takes").asInt()).isEqualTo(1);
        // The call listens: is the answer over, and what was understood; a question of the AI is not said
        JsonNode heard = read(post("/api/coach/practice/sessions/" + pickedId + "/questions/" + p1 + "/listen",
                Map.of("text", "J'ai écrit des tests avec Jest. Voilà."), token));
        assertThat(heard.get("done").asBoolean()).isTrue();
        assertThat(heard.get("say").asString()).isEqualTo("D’accord, vous testez avec Jest.");
        assertThat(AI_CALLS.getLast()).contains("practice.listen", "Voilà.");
        assertThat(read(post("/api/coach/practice/sessions/" + pickedId + "/questions/" + p1 + "/listen",
                Map.of("text", "J'ai une question, parce que"), token)).get("say").asString()).isEmpty();
        JsonNode spokenDone = read(post("/api/coach/practice/sessions/" + pickedId + "/finish", Map.of(), token));
        assertThat(spokenDone.get("summary").get("spoken").get("wpm").asInt()).isEqualTo(118);
        assertThat(spokenDone.get("summary").get("spoken").get("fillers").asInt()).isEqualTo(2);
        assertThat(spokenDone.get("summary").get("spoken").get("seconds").asInt()).isEqualTo(50);
        assertThat(spokenDone.get("summary").get("spoken").get("aiDelay").asDouble()).isEqualTo(2.4);
        assertThat(read(get("/api/coach/practice/progress", token)).get("spoken").get("recent").get("pauses").asInt()).isEqualTo(2);

        // ai does not answer: the former rule, two free sessions a week; the third waits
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
        // In Tunisian Derja: the candidate chose which Arabic
        var derja = post("/api/coach/practice/sessions", Map.of("source", "general", "count", 2, "language", "tn"), token);
        assertThat(derja.statusCode()).as(derja.body()).isEqualTo(201);
        assertThat(read(derja).get("language").asString()).isEqualTo("tn");
        assertThat(AI_CALLS.getLast()).contains("derja tunisienne");

        // A session on one of her offers: career is read with her own token, the offer goes to the AI as context
        var onOffer = post("/api/coach/practice/sessions", Map.of("source", "offer", "offerId", OFFER_ID, "count", 2), token);
        assertThat(onOffer.statusCode()).as(onOffer.body()).isEqualTo(201);
        JsonNode offerSession = read(onOffer);
        assertThat(offerSession.get("title").asString()).isEqualTo("Offre : Développeur Java · Vermeg");
        assertThat(offerSession.get("offerId").asString()).isEqualTo(OFFER_ID.toString());
        assertThat(offerSession.get("questions")).hasSize(2);
        assertThat(CAREER_CALLS).anyMatch(c -> c.startsWith("Bearer "));
        assertThat(AI_CALLS.getLast()).contains("practice.questions", "API de paiement");
        assertThat(post("/api/coach/practice/sessions", Map.of("source", "offer", "offerId", UUID.randomUUID()), token).statusCode())
                .isEqualTo(404);
        assertThat(post("/api/coach/practice/sessions", Map.of("source", "offer"), token).statusCode()).isEqualTo(400);

        assertThat(delete("/api/coach/practice/sessions/" + sessionId, token).statusCode()).isEqualTo(204);
        assertThat(get("/api/coach/practice/sessions/" + sessionId, token).statusCode()).isEqualTo(404);
        assertThat(get("/api/coach/practice", null).statusCode()).isEqualTo(401);
    }

    private static final String REPORT = """
            {"verdict":"Un colloquio chiaro, ma senza risultati concreti.","strengths":["Parla del pagamento API."],
             "improve":["Aggiunga un numero.","Finisca con il risultato.","Racconti una situazione."],
             "recruiter":"Il selezionatore aspettava un risultato misurabile.","next":["Due domande comportamentali."]}""";

    @Test
    void aRealInterviewInItalianHidesTheHintsThenWritesTheReport() {
        UUID luca = UUID.randomUUID();
        String token = bearer(luca, "candidate", "coach", "ai", "career");
        var created = post("/api/coach/practice/sessions", Map.of("source", "general", "count", 2, "language", "it", "style", "real",
                "mode", "text"), token);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonNode session = read(created);
        assertThat(session.get("style").asString()).isEqualTo("real");
        assertThat(session.get("language").asString()).isEqualTo("it");
        // The questions are asked in Italian, « expects » too, and no hint is shown while it runs
        assertThat(AI_CALLS.getLast()).contains("practice.questions", "Write the questions and \\\"expects\\\" in simple Italian",
                "\"language\":\"it\"");
        assertThat(session.get("questions").get(0).get("expects").isNull()).isTrue();
        String sessionId = session.get("id").asString();
        String q1 = session.get("questions").get(0).get("id").asString();

        FEEDBACK.set("""
                {"answers":{"score":3,"comment":"Chiaro."},"structure":{"score":2,"comment":"Manca il risultato."},"examples":{"score":3,"comment":"Un numero manca."},
                 "verdict":"Buona base.","strengths":["a"],"improve":["Aggiunga un numero."],
                 "better":"Ho costruito una API presso [da completare: azienda] e [da completare: risultato].",
                 "other":"In stage ho scritto [da completare: test], poi [da completare: risultato]."}""");
        JsonNode answered = read(put("/api/coach/practice/sessions/" + sessionId + "/questions/" + q1 + "/answer",
                Map.of("answer", "Ho costruito una API di pagamento.", "withFeedback", true), token));
        assertThat(answered.get("answer").asString()).startsWith("Ho costruito");
        assertThat(answered.get("feedback").isNull()).as("the feedback waits for the report").isTrue();
        assertThat(AI_CALLS.getLast()).contains("practice.feedback", "Ital");

        // A new interview asked while one is running: nothing is used by reading the history
        assertThat(get("/api/coach/practice/sessions/" + sessionId, token).statusCode()).isEqualTo(200);

        JsonNode done = read(post("/api/coach/practice/sessions/" + sessionId + "/finish", Map.of(), token));
        assertThat(AI_CALLS.getLast()).contains("practice.report", "Italian", "Ho costruito una API di pagamento.");
        JsonNode report = done.get("summary").get("report");
        assertThat(report.get("verdict").asString()).startsWith("Un colloquio chiaro");
        assertThat(report.get("improve")).hasSize(3);
        assertThat(report.get("next").get(0).asString()).contains("comportamentali");
        assertThat(done.get("summary").get("style").asString()).isEqualTo("real");
        // Done: the feedback and the hints are shown
        assertThat(done.get("questions").get(0).get("feedback").get("structure").get("score").asInt()).isEqualTo(2);
        assertThat(done.get("questions").get(0).get("expects").asString()).isNotBlank();
        // Counting again does not write the report again
        int calls = AI_CALLS.size();
        read(post("/api/coach/practice/sessions/" + sessionId + "/finish", Map.of(), token));
        assertThat(AI_CALLS).hasSize(calls);
        // The history says which kind of interview, in which language
        JsonNode list = read(get("/api/coach/practice", token)).get("sessions");
        assertThat(list.get(0).get("style").asString()).isEqualTo("real");
        assertThat(list.get(0).get("language").asString()).isEqualTo("it");
        // An unknown language or style is refused
        assertThat(post("/api/coach/practice/sessions", Map.of("source", "general", "language", "pt"), token).statusCode()).isEqualTo(400);
        assertThat(post("/api/coach/practice/sessions", Map.of("source", "general", "style", "easy"), token).statusCode()).isEqualTo(400);
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/internal/chat", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                AI_CALLS.add(exchange.getRequestHeaders().getFirst("Authorization") + " " + body);
                // The same first question each time (dropped once asked), then two new ones.
                int n = WRITTEN.incrementAndGet();
                String data = body.contains("practice.report") ? REPORT
                        : body.contains("practice.feedback") ? FEEDBACK.get()
                        : body.contains("practice.listen") ? (body.contains("parce que\"") ? "{\"done\":false,\"say\":\"Pourquoi ?\"}"
                        : "{\"done\":true,\"say\":\"D’accord, vous testez avec Jest.\"}") : """
                        {"questions":[{"kind":"intro","text":"Présentez votre parcours en lien avec le poste visé.","expects":"Parcours, savoir-faire, ce que vous cherchez."},
                        {"kind":"mystery","text":"Que avez-vous testé dans l’API de paiement, version %d ?"},
                        {"kind":"behavioral","text":"Racontez un désaccord dans votre équipe, numéro %d.","expects":"Situation, action, résultat."},
                        {"kind":"intro","text":"x"}]}""".formatted(n, n);
                reply(exchange, "{\"text\":\"ok\",\"data\":" + data + ",\"provider\":\"Stub\",\"model\":\"stub\",\"ms\":5}");
            });
            server.createContext("/internal/quota/interview", exchange -> {
                String quota = QUOTA.get();
                if (quota == null) {
                    exchange.sendResponseHeaders(503, -1);
                    exchange.close();
                    return;
                }
                reply(exchange, quota);
            });
            server.createContext("/internal/live", exchange -> {
                AI_CALLS.add("live " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                reply(exchange, "{\"url\":\"wss://google.test/t1\",\"model\":\"m\"}");
            });
            server.createContext("/api/career/context", exchange -> {
                CAREER_CALLS.add("context " + exchange.getRequestHeaders().getFirst("Authorization"));
                reply(exchange, "{\"profile\":\"Poste visé : Développeur Java\\nExpériences :\\n- Stage · API de paiement chez Vermeg\",\"goals\":\"\"}");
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
