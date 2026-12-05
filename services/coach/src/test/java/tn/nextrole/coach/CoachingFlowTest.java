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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.coach.coaching.BookingService;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tn.nextrole.platform.test.ServiceIntegrationTest;
import tools.jackson.databind.JsonNode;

/**
 * Coaching from end to end against stubs of ai and account: an application checked and approved by
 * the admin, a public profile with its formats and slots, a booking paid through the event of account,
 * confirmed by the coach, an exercise prepared with the AI and done in the practice room, messages,
 * a review, a report, the cancellation rules, the expiry of unpaid bookings, and what other people
 * never see.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class CoachingFlowTest extends ServiceIntegrationTest {

    private static final List<String> AI_CALLS = new CopyOnWriteArrayList<>();
    private static final Map<String, String> NAMES = new ConcurrentHashMap<>();
    private static final HttpServer STUB = stub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database(registry, "coach");
        String base = "http://localhost:" + STUB.getAddress().getPort();
        registry.add("nextrole.coach.ai-url", () -> base);
        registry.add("nextrole.coach.account-url", () -> base);
        registry.add("nextrole.coach.career-url", () -> base);
        registry.add("nextrole.coach.booking-job-delay", () -> "1h");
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
    @Autowired
    BookingService bookingService;

    @Test
    void applyApproveBookPayExerciseReview() {
        UUID amira = UUID.randomUUID();
        UUID sarra = UUID.randomUUID();
        UUID nour = UUID.randomUUID();
        NAMES.put(amira.toString(), "Amira Ben Salem");
        NAMES.put(sarra.toString(), "Sarra Mansour");
        NAMES.put(nour.toString(), "Nour Ayari");
        String admin = bearer(UUID.randomUUID(), "admin", "coach");
        String amiraCandidate = bearer(amira, "candidate", "coach", "ai");
        String sarraToken = bearer(sarra, "candidate", "coach", "ai");
        String nourToken = bearer(nour, "candidate", "coach", "ai");

        // 1. The application, then the admin's check
        Map<String, Object> application = Map.of("job", "Responsable RH", "experience", "gt10",
                "specialties", List.of("hr", "technical"), "motivation", "Aider les jeunes diplômés à parler de leurs projets.",
                "charter", true);
        assertThat(post("/api/coach/applications", Map.of("job", "RH", "experience", "gt10",
                "motivation", "Assez long pour passer.", "charter", false), amiraCandidate).statusCode()).isEqualTo(400);
        var applied = post("/api/coach/applications", application, amiraCandidate);
        assertThat(applied.statusCode()).as(applied.body()).isEqualTo(201);
        assertThat(read(applied).get("status").asString()).isEqualTo("pending");
        assertThat(post("/api/coach/applications", application, amiraCandidate).statusCode()).isEqualTo(409);
        assertThat(get("/api/coach/admin/coaches", amiraCandidate).statusCode()).isEqualTo(403);
        // Until she is approved, only she reads her profile (row-level security)
        assertThat(get("/api/coach/coaches/" + amira, sarraToken).statusCode()).isEqualTo(404);
        assertThat(get("/api/coach/coaches/" + amira, amiraCandidate).statusCode()).isEqualTo(200);

        JsonNode pending = read(get("/api/coach/admin/coaches?status=pending", admin));
        assertThat(pending.get("items").get(0).get("name").asString()).isEqualTo("Amira Ben Salem");
        var early = post("/api/coach/admin/coaches/" + amira + "/decision", Map.of("decision", "approve"), admin);
        assertThat(read(early).get("error").asString()).isEqualTo("checks_missing");
        assertThat(patch("/api/coach/admin/coaches/" + amira, Map.of("identityOk", true, "backgroundOk", true,
                "callAt", OffsetDateTime.now().minusHours(1).toString()), admin).statusCode()).isEqualTo(200);
        JsonNode approved = read(post("/api/coach/admin/coaches/" + amira + "/decision", Map.of("decision", "approve"), admin));
        assertThat(approved.get("status").asString()).isEqualTo("approved");
        assertThat(outbox(Event.Types.COACH_STATUS_CHANGED)).isEqualTo(1);

        // 2. The coach's profile, formats and weekly slots (every day, 08:00 to 20:00)
        String amiraCoach = bearer(amira, "coach", "coach", "ai");
        assertThat(put("/api/coach/pro/profile", Map.of("headline", "Ancienne responsable RH · tech", "city", "Tunis",
                "bio", "J’ai recruté des développeurs pendant douze ans.", "languages", List.of("fr", "ar", "en"),
                "specialties", List.of("hr", "technical")), amiraCoach).statusCode()).isEqualTo(200);
        String simulation = read(post("/api/coach/pro/formats", Map.of("title", "Simulation d’entretien", "minutes", 75,
                "priceMillimes", 80000), amiraCoach)).get("id").asString();
        String program = read(post("/api/coach/pro/formats", Map.of("title", "Préparer un entretien technique", "minutes", 60,
                "sessions", 3, "priceMillimes", 170000), amiraCoach)).get("id").asString();
        List<Map<String, Integer>> week = new java.util.ArrayList<>();
        for (int d = 1; d <= 7; d++) {
            week.add(Map.of("weekday", d, "startMinute", 8 * 60, "endMinute", 20 * 60));
        }
        assertThat(put("/api/coach/pro/availability", Map.of("windows", week), amiraCoach).statusCode()).isEqualTo(200);
        assertThat(put("/api/coach/pro/availability", Map.of("windows", List.of(
                Map.of("weekday", 1, "startMinute", 600, "endMinute", 700),
                Map.of("weekday", 1, "startMinute", 650, "endMinute", 800))), amiraCoach).statusCode()).isEqualTo(400);

        // 3. The candidate finds her and books the first free slot
        JsonNode coaches = read(get("/api/coach/coaches", sarraToken));
        assertThat(coaches).hasSize(1);
        assertThat(coaches.get(0).get("fromMillimes").asInt()).isEqualTo(80000);
        assertThat(coaches.get(0).get("nextSlot").isNull()).isFalse();
        JsonNode profile = read(get("/api/coach/coaches/" + amira, sarraToken));
        assertThat(profile.get("formats")).hasSize(2);
        JsonNode slots = read(get("/api/coach/coaches/" + amira + "/slots?formatId=" + simulation, sarraToken));
        assertThat(OffsetDateTime.parse(slots.get(0).asString())).isAfter(OffsetDateTime.now().plusHours(23));
        String slot = slots.get(2).asString();

        var booked = post("/api/coach/bookings", Map.of("coachId", amira, "formatId", simulation, "startsAt", slot,
                "goal", "Les questions sur Docker.", "shareProgress", true), sarraToken);
        assertThat(booked.statusCode()).as(booked.body()).isEqualTo(201);
        JsonNode booking = read(booked);
        String bookingId = booking.get("id").asString();
        assertThat(booking.get("status").asString()).isEqualTo("awaiting_payment");
        assertThat(booking.get("priceMillimes").asInt()).isEqualTo(80000);
        var taken = post("/api/coach/bookings", Map.of("coachId", amira, "formatId", simulation, "startsAt", slot), nourToken);
        assertThat(read(taken).get("error").asString()).isEqualTo("slot_taken");
        assertThat(get("/api/coach/bookings/" + bookingId, nourToken).statusCode()).isEqualTo(404);
        assertThat(get("/internal/bookings/" + bookingId, null).statusCode()).isEqualTo(403);

        // 4. account says it is paid; the coach confirms with a visio link
        pay(bookingId);
        pay(bookingId);
        assertThat(read(get("/api/coach/bookings/" + bookingId, sarraToken)).get("status").asString()).isEqualTo("requested");
        assertThat(read(get("/api/coach/pro/bookings/requests", amiraCoach))).hasSize(1);
        assertThat(get("/api/coach/pro/bookings/requests", sarraToken).statusCode()).isEqualTo(403);
        JsonNode confirmed = read(post("/api/coach/pro/bookings/" + bookingId + "/confirm",
                Map.of("meetingUrl", "https://meet.example.org/amira-sarra"), amiraCoach));
        assertThat(confirmed.get("status").asString()).isEqualTo("confirmed");
        assertThat(read(get("/api/coach/bookings/" + bookingId, sarraToken)).get("meetingUrl").asString())
                .startsWith("https://meet.example.org");

        // 5. The client file: Sarra shares her progress, Nour is nobody's client
        JsonNode clients = read(get("/api/coach/pro/clients", amiraCoach));
        assertThat(clients.get(0).get("name").asString()).isEqualTo("Sarra Mansour");
        assertThat(clients.get(0).get("shares").get("progress").asBoolean()).isTrue();
        assertThat(get("/api/coach/pro/clients/" + nour, amiraCoach).statusCode()).isEqualTo(404);

        // 6. An exercise prepared with the AI, sent, done in the practice room
        String exerciseId = read(post("/api/coach/pro/exercises", Map.of("candidateId", sarra, "title", "Simulation technique"),
                amiraCoach)).get("id").asString();
        assertThat(post("/api/coach/pro/exercises", Map.of("candidateId", nour), amiraCoach).statusCode()).isEqualTo(404);
        JsonNode suggested = read(post("/api/coach/pro/exercises/" + exerciseId + "/suggest", Map.of("kinds", List.of("technical", "behavioral"),
                "count", 2, "companyNotes", "Deux tours : automatisation des tests, puis un cas pratique."), amiraCoach));
        assertThat(suggested.get("questions")).hasSize(2);
        assertThat(suggested.get("questions").get(0).get("origin").asString()).isEqualTo("notes");
        assertThat(AI_CALLS.getLast()).contains("exercise.questions", "\"Sarra\"", "\"Amira\"", "Deux tours");
        var saved = put("/api/coach/pro/exercises/" + exerciseId, Map.of("title", "Simulation technique · Djerba Tech",
                "instructions", "Répondez comme le jour de l’entretien.", "companyNotes", "Notes privées du coach.",
                "thinkSeconds", 15, "questions", suggested.get("questions")), amiraCoach);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        assertThat(read(post("/api/coach/pro/exercises/" + exerciseId + "/send", Map.of(), amiraCoach)).get("status").asString())
                .isEqualTo("sent");

        JsonNode mine = read(get("/api/coach/exercises", sarraToken));
        assertThat(mine.get(0).get("coachName").asString()).isEqualTo("Amira Ben Salem");
        assertThat(mine.get(0).get("companyNotes").isNull()).as("the coach's notes stay private").isTrue();
        assertThat(mine.get(0).get("questions").isNull()).as("questions appear one by one").isTrue();
        assertThat(mine.get(0).get("questionCount").asInt()).isEqualTo(2);
        String sessionId = read(post("/api/coach/exercises/" + exerciseId + "/start", Map.of(), sarraToken)).get("sessionId").asString();
        JsonNode session = read(get("/api/coach/practice/sessions/" + sessionId, sarraToken));
        assertThat(session.get("source").asString()).isEqualTo("exercise");
        assertThat(session.get("thinkSeconds").asInt()).isEqualTo(15);
        assertThat(read(get("/api/coach/practice", sarraToken)).get("freeLeft").asInt()).as("exercises are free").isEqualTo(2);
        String q1 = session.get("questions").get(0).get("id").asString();
        put("/api/coach/practice/sessions/" + sessionId + "/questions/" + q1 + "/answer",
                Map.of("answer", "J’ai automatisé la recette : de deux jours à trois heures."), sarraToken);
        post("/api/coach/practice/sessions/" + sessionId + "/finish", Map.of(), sarraToken);
        JsonNode result = read(get("/api/coach/pro/exercises/" + exerciseId, amiraCoach));
        assertThat(result.get("exercise").get("status").asString()).isEqualTo("done");
        assertThat(result.get("result").get(0).get("score").asDouble()).isEqualTo(3.7);
        assertThat(result.get("result").get(0).has("answer")).as("the coach reads figures and feedback, not the answer").isFalse();

        // 7. Messages: the coach's note about the exercise, then a reply
        JsonNode threads = read(get("/api/coach/messages", sarraToken));
        assertThat(threads.get(0).get("unread").asInt()).isEqualTo(1);
        assertThat(read(get("/api/coach/messages/" + amira, sarraToken)).get("messages")).hasSize(1);
        assertThat(post("/api/coach/messages/" + amira, Map.of("body", "Merci, c’est fait."), sarraToken).statusCode()).isEqualTo(201);
        assertThat(read(get("/api/coach/messages/unread", sarraToken)).get("unread").asInt()).isZero();
        assertThat(read(get("/api/coach/pro/messages/" + sarra, amiraCoach)).get("messages")).hasSize(2);
        assertThat(post("/api/coach/pro/messages/" + nour, Map.of("body", "Bonjour"), amiraCoach).statusCode()).isEqualTo(404);

        // 8. After the session: done, report drafted by the AI and shared, a review, a reply, a flag
        assertThat(post("/api/coach/pro/bookings/" + bookingId + "/done", Map.of(), amiraCoach).statusCode()).isEqualTo(409);
        rls.asSystem(() -> jdbc.sql("update coach.bookings set starts_at = now() - interval '2 hours' where id = ?")
                .param(UUID.fromString(bookingId)).update());
        assertThat(read(post("/api/coach/pro/bookings/" + bookingId + "/done", Map.of(), amiraCoach)).get("status").asString())
                .isEqualTo("done");
        List<Map<String, Object>> grid = List.of(Map.of("question", "Parcours", "answers", 4, "structure", 4, "examples", 3,
                "note", "Clair."));
        JsonNode draft = read(post("/api/coach/pro/bookings/" + bookingId + "/report/suggest", Map.of("grid", grid), amiraCoach));
        assertThat(draft.get("acquired").asString()).isNotBlank();
        assertThat(AI_CALLS.getLast()).contains("report.write", "Parcours");
        put("/api/coach/pro/bookings/" + bookingId + "/report", Map.of("grid", grid, "acquired", draft.get("acquired").asString(),
                "message", "Bravo.", "notes", "Notes privées du coach."), amiraCoach);
        assertThat(read(get("/api/coach/bookings/" + bookingId, sarraToken)).get("report").isNull()).isTrue();
        post("/api/coach/pro/bookings/" + bookingId + "/report/share", Map.of(), amiraCoach);
        JsonNode sharedReport = read(get("/api/coach/bookings/" + bookingId, sarraToken)).get("report");
        assertThat(sharedReport.get("message").asString()).isEqualTo("Bravo.");
        assertThat(sharedReport.has("notes")).as("the coach's session notes stay private").isFalse();
        assertThat(read(get("/api/coach/pro/bookings/" + bookingId, amiraCoach)).get("booking").get("report").get("notes").asString())
                .isEqualTo("Notes privées du coach.");

        assertThat(read(post("/api/coach/bookings/" + bookingId + "/review", Map.of("stars", 4,
                "text", "Très utile. Un peu court."), sarraToken)).get("reviewStars").asInt()).isEqualTo(4);
        assertThat(post("/api/coach/bookings/" + bookingId + "/review", Map.of("stars", 5), sarraToken).statusCode()).isEqualTo(409);
        JsonNode reviews = read(get("/api/coach/pro/reviews", amiraCoach));
        assertThat(reviews.get("rating").asDouble()).isEqualTo(4.0);
        assertThat(post("/api/coach/pro/reviews/" + bookingId + "/reply", Map.of("reply", "Merci Sarra."), amiraCoach).statusCode())
                .isEqualTo(204);
        assertThat(post("/api/coach/pro/reviews/" + bookingId + "/reply", Map.of("reply", "Encore."), amiraCoach).statusCode())
                .isEqualTo(409);
        assertThat(read(get("/api/coach/coaches/" + amira, nourToken)).get("reviews").get(0).get("author").asString())
                .isEqualTo("Sarra M.");
        post("/api/coach/pro/reviews/" + bookingId + "/flag", Map.of(), amiraCoach);
        assertThat(read(get("/api/coach/admin/reviews", admin))).hasSize(1);
        post("/api/coach/admin/reviews/" + bookingId, Map.of("action", "hide"), admin);
        assertThat(read(get("/api/coach/coaches/" + amira, nourToken)).get("reviews")).isEmpty();

        // 9. A program: paid once, the next session follows without a new payment
        String first = read(post("/api/coach/bookings", Map.of("coachId", amira, "formatId", program,
                "startsAt", freeSlot(amira, program, sarraToken)), sarraToken)).get("id").asString();
        assertThat(post("/api/coach/bookings/" + first + "/next", Map.of("startsAt", freeSlot(amira, program, sarraToken)), sarraToken)
                .statusCode()).as("not paid yet").isEqualTo(409);
        pay(first);
        var second = post("/api/coach/bookings/" + first + "/next", Map.of("startsAt", freeSlot(amira, program, sarraToken)), sarraToken);
        assertThat(second.statusCode()).as(second.body()).isEqualTo(201);
        assertThat(read(second).get("priceMillimes").asInt()).isZero();
        assertThat(read(second).get("sessionNumber").asInt()).isEqualTo(2);
        String secondId = read(second).get("id").asString();

        // 10. Cancelling: free until 24 hours before, refunded when paid; unpaid bookings expire
        int refunds = outbox(Event.Types.BOOKING_REFUND_DUE);
        assertThat(read(post("/api/coach/bookings/" + first + "/cancel", Map.of(), sarraToken)).get("status").asString())
                .isEqualTo("cancelled");
        assertThat(outbox(Event.Types.BOOKING_REFUND_DUE)).isEqualTo(refunds + 1);
        assertThat(read(get("/api/coach/bookings/" + secondId, sarraToken)).get("status").asString())
                .as("the rest of the program goes with it").isEqualTo("cancelled");
        String late = read(post("/api/coach/bookings", Map.of("coachId", amira, "formatId", simulation,
                "startsAt", freeSlot(amira, simulation, sarraToken)), sarraToken)).get("id").asString();
        pay(late);
        rls.asSystem(() -> jdbc.sql("update coach.bookings set starts_at = now() + interval '3 hours' where id = ?")
                .param(UUID.fromString(late)).update());
        assertThat(read(post("/api/coach/bookings/" + late + "/cancel", Map.of(), sarraToken)).get("error").asString())
                .isEqualTo("too_late");
        String unpaid = read(post("/api/coach/bookings", Map.of("coachId", amira, "formatId", simulation,
                "startsAt", freeSlot(amira, simulation, nourToken)), nourToken)).get("id").asString();
        rls.asSystem(() -> jdbc.sql("update coach.bookings set created_at = now() - interval '1 hour' where id = ?")
                .param(UUID.fromString(unpaid)).update());
        bookingService.expire();
        assertThat(read(get("/api/coach/bookings/" + unpaid, nourToken)).get("status").asString()).isEqualTo("expired");
        // 11. The coach's home, then a suspension takes her out of the directory
        JsonNode home = read(get("/api/coach/pro/home", amiraCoach));
        assertThat(home.get("name").asString()).isEqualTo("Amira Ben Salem");
        assertThat(home.get("stats").get("commissionPercent").asInt()).isEqualTo(15);
        assertThat(get("/api/coach/pro/home", bearer(nour, "coach", "coach")).statusCode()).isEqualTo(404);
        post("/api/coach/admin/coaches/" + amira + "/decision", Map.of("decision", "suspend"), admin);
        assertThat(read(get("/api/coach/coaches", sarraToken))).isEmpty();
        assertThat(get("/api/coach/coaches/" + amira, sarraToken).statusCode()).isEqualTo(404);
        assertThat(outbox(Event.Types.COACH_STATUS_CHANGED)).isEqualTo(2);
        // 12. Sarra closes her account: her paid session to come is cancelled and refunded, her data goes
        int before = outbox(Event.Types.BOOKING_REFUND_DUE);
        EventHandler deleted = handlers.stream().filter(h -> h.type().equals(Event.Types.USER_DELETED)).findFirst().orElseThrow();
        rls.asSystem(() -> deleted.handle(new Event(UUID.randomUUID(), Event.Types.USER_DELETED, OffsetDateTime.now(),
                JSON.readTree("{\"userId\":\"" + sarra + "\"}"))));
        assertThat(outbox(Event.Types.BOOKING_REFUND_DUE)).isEqualTo(before + 1);
        assertThat(rls.asSystem(() -> jdbc.sql("select status from coach.bookings where id = ?").param(UUID.fromString(late))
                .query(String.class).single())).isEqualTo("cancelled");
        assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from coach.bookings where candidate_id = ? and status in "
                + "('awaiting_payment', 'requested', 'confirmed')").param(sarra).query(Integer.class).single())).isZero();
    }

    /** A free slot well after the 24-hour notice, so that the seconds of the test never matter. */
    private String freeSlot(UUID coach, String format, String token) {
        return read(get("/api/coach/coaches/" + coach + "/slots?formatId=" + format, token)).get(2).asString();
    }

    private void pay(String bookingId) {
        EventHandler paid = handlers.stream().filter(h -> h.type().equals(Event.Types.COACH_SESSION_PAID)).findFirst().orElseThrow();
        Event event = new Event(UUID.randomUUID(), Event.Types.COACH_SESSION_PAID, OffsetDateTime.now(), JSON.readTree(
                "{\"bookingId\":\"" + bookingId + "\",\"orderId\":\"" + UUID.randomUUID() + "\"}"));
        rls.asSystem(() -> paid.handle(event));
    }

    private int outbox(String type) {
        return rls.asSystem(() -> jdbc.sql("select count(*) from platform.outbox where type = ?").param(type)
                .query(Integer.class).single());
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/internal/chat", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                AI_CALLS.add(exchange.getRequestHeaders().getFirst("Authorization") + " " + body);
                String data;
                if (body.contains("exercise.questions")) {
                    data = """
                            {"questions":[{"kind":"technical","text":"Comment organiseriez-vous les tests de bout en bout d’un paiement ?","expects":"Les étapes, les données de test.","origin":"notes"},
                            {"kind":"behavioral","text":"Racontez un bug grave trouvé avant une mise en production.","expects":"La situation, l’action, le résultat chiffré.","origin":"weakness"},
                            {"kind":"technical","text":"x"}]}""";
                } else if (body.contains("report.write")) {
                    data = """
                            {"acquired":"Un parcours clair.","toWork":"Citer un résultat.","next":"Chiffrer le temps gagné.","message":"Belle séance."}""";
                } else {
                    data = """
                            {"answers":{"score":4,"comment":"Clair."},"structure":{"score":4,"comment":"Bien."},"examples":{"score":3,"comment":"Un chiffre."},"strengths":["a"],"improve":["b"]}""";
                }
                reply(exchange, "{\"text\":\"ok\",\"data\":" + data + ",\"provider\":\"Stub\",\"model\":\"stub\",\"ms\":5}");
            });
            server.createContext("/internal/users/names", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                StringBuilder out = new StringBuilder("{");
                Matcher m = java.util.regex.Pattern.compile("[0-9a-f]{8}-[0-9a-f-]{27}").matcher(body);
                while (m.find()) {
                    String name = NAMES.get(m.group());
                    if (name != null) {
                        out.append(out.length() > 1 ? "," : "").append('"').append(m.group()).append("\":\"").append(name).append('"');
                    }
                }
                reply(exchange, out.append('}').toString());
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
