package tn.nextrole.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * §8: every request is logged with its tokens, the price version of its time and its cost; a later price never changes
 * an old cost; a request without a price or without usage figures has no cost (never 0); interviews count as completed
 * only with their report; the admin's dashboard, logs and export show figures only.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class UsageFlowTest extends ServiceIntegrationTest {

    private static final HttpServer STUB = stub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database(registry, "ai");
        registry.add("nextrole.ai.key-encryption-key", () -> java.util.Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("nextrole.ai.allow-local-http", () -> "true");
        registry.add("nextrole.ai.nvidia.api-key", () -> "");
        registry.add("nextrole.ai.whisper-url", () -> "http://localhost:" + STUB.getAddress().getPort());
        registry.add("nextrole.ai.gemini.key", () -> "gemini-test-key");
        registry.add("nextrole.ai.gemini.url", () -> "http://localhost:" + STUB.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        STUB.stop(0);
    }

    @Autowired
    JdbcClient jdbc;
    @Autowired
    Rls rls;
    @Autowired
    List<EventHandler> handlers;

    private final String admin = bearer(UUID.randomUUID(), "admin", "ai");

    private String provider(String name) {
        String base = "http://localhost:" + STUB.getAddress().getPort();
        return read(post("/api/ai/admin/providers", Map.of("name", name, "baseUrl", base, "apiKey", "stub-key-123456789"), admin))
                .get("id").asString();
    }

    private String model(String providerId, String model, double in, double out) {
        return read(post("/api/ai/admin/models", Map.of("providerId", providerId, "model", model, "inputPer1m", in, "outputPer1m", out),
                admin)).get("id").asString();
    }

    private JsonNode chat(UUID user, String task, UUID session, String language) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("task", task);
        body.put("messages", List.of(Map.of("role", "user", "content", "Bonjour")));
        if (session != null) {
            body.put("sessionId", session);
            body.put("language", language);
        }
        var answer = post("/internal/chat", body, bearer(user, "candidate", "ai"));
        return answer.statusCode() == 200 ? read(answer) : null;
    }

    private record Row(String provider, String model, int in, int out, int cached, java.math.BigDecimal cost, String incomplete,
                       UUID priceId, UUID session, String language) {
    }

    private List<Row> rows(UUID user) {
        return rls.asSystem(() -> jdbc.sql("""
                        select provider, model, tokens_in, tokens_out, tokens_cached, cost_usd, incomplete, price_id, session_id, language
                        from ai.usage where user_id = ? order by id""")
                .param(user)
                .query((rs, n) -> new Row(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getBigDecimal(6),
                        rs.getString(7), rs.getObject(8, UUID.class), rs.getObject(9, UUID.class), rs.getString(10)))
                .list());
    }

    private void event(String type, Map<String, Object> payload) {
        EventHandler handler = handlers.stream().filter(h -> h.type().equals(type)).findFirst().orElseThrow();
        rls.asSystem(() -> {
            handler.handle(new Event(UUID.randomUUID(), type, OffsetDateTime.now(), JSON.valueToTree(payload)));
            return null;
        });
    }

    @Test
    void costUsesThePriceOfItsTimeAndNeverAGuess() {
        String p = provider("Payant");
        String priced = model(p, "priced-model", 2.0, 8.0);
        put("/api/ai/admin/chains/cv.write", Map.of("modelIds", List.of(priced)), admin);
        UUID user = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        // Prices only here: a plan without limits (Free allows one CV a month)
        event(Event.Types.PLAN_UPDATED, Map.of("code", "t_open", "name", "Test", "status", "active", "limits", Map.of(),
                "pricesTn", Map.of()));
        event(Event.Types.USER_PLAN_CHANGED, Map.of("userId", user.toString(), "plan", "t_open"));

        // 1000 tokens read (200 from the cache), 500 written: (800 × 2 + 200 × 2 + 500 × 8) / 1e6
        assertThat(chat(user, "cv.write", session, "ar-TN")).isNotNull();
        Row first = rows(user).getFirst();
        assertThat(first.provider()).isEqualTo("Payant");
        assertThat(first.in()).isEqualTo(1000);
        assertThat(first.cached()).isEqualTo(200);
        assertThat(first.cost()).isEqualByComparingTo("0.006");
        assertThat(first.incomplete()).isNull();
        assertThat(first.priceId()).isNotNull();
        assertThat(first.session()).isEqualTo(session);
        assertThat(first.language()).isEqualTo("ar-TN");

        // A new price, with a cheaper cache: the old line keeps its cost and its version
        var set = post("/api/ai/admin/usage/prices", Map.of("provider", "Payant", "model", "priced-model", "unit", "token",
                "inputPer1m", 4, "outputPer1m", 16, "cachedPer1m", 1, "source", "https://example.com/prices"), admin);
        assertThat(set.statusCode()).as(set.body()).isEqualTo(201);
        assertThat(chat(user, "cv.write", null, null)).isNotNull();
        List<Row> both = rows(user);
        assertThat(both.get(0).cost()).isEqualByComparingTo("0.006");
        // (800 × 4 + 200 × 1 + 500 × 16) / 1e6
        assertThat(both.get(1).cost()).isEqualByComparingTo("0.0114");
        assertThat(both.get(1).priceId()).isNotEqualTo(both.get(0).priceId());
        JsonNode versions = read(get("/api/ai/admin/usage/prices", admin));
        long closed = 0;
        for (JsonNode v : versions) {
            if (v.get("model").asString().equals("priced-model") && !v.get("validTo").isNull()) {
                closed++;
            }
        }
        assertThat(closed).isEqualTo(1);

        // A model without a price version (added straight in the database by an old version): no cost, never 0
        rls.asSystem(() -> jdbc.sql("update ai.prices set valid_to = now() where model = 'priced-model' and valid_to is null").update());
        assertThat(chat(user, "cv.write", null, null)).isNotNull();
        Row noPrice = rows(user).getLast();
        assertThat(noPrice.cost()).isNull();
        assertThat(noPrice.incomplete()).isEqualTo("no_price");

        // A provider that gives no usage figures: no cost either
        String silent = model(p, "silent-model", 1.0, 1.0);
        put("/api/ai/admin/chains/cv.write", Map.of("modelIds", List.of(silent)), admin);
        assertThat(chat(user, "cv.write", null, null)).isNotNull();
        Row noUsage = rows(user).getLast();
        assertThat(noUsage.model()).isEqualTo("silent-model");
        assertThat(noUsage.cost()).isNull();
        assertThat(noUsage.incomplete()).isEqualTo("no_usage");
        put("/api/ai/admin/chains/cv.write", Map.of("modelIds", List.of()), admin);
    }

    @Test
    void interviewsCountOnceAndOnlyWithTheirReport() {
        String p = provider("Entretiens");
        String m = model(p, "interview-model", 1.0, 1.0);
        put("/api/ai/admin/chains/practice.feedback", Map.of("modelIds", List.of(m)), admin);
        put("/api/ai/admin/settings", Map.of("dailyCallsPerUser", 200, "targetCostPerInterviewUsd", 0.0001, "setTarget", true), admin);
        UUID user = UUID.randomUUID();
        UUID done = UUID.randomUUID();
        UUID left = UUID.randomUUID();
        String now = OffsetDateTime.now().toString();
        String old = OffsetDateTime.now().minusDays(3).toString();
        event(Event.Types.PRACTICE_STARTED, Map.of("sessionId", done, "userId", user, "source", "offer", "mode", "audio",
                "language", "tn", "startedAt", now));
        event(Event.Types.PRACTICE_STARTED, Map.of("sessionId", left, "userId", user, "source", "general", "mode", "text",
                "language", "fr", "startedAt", old));
        // The same start twice (a second delivery): one interview
        event(Event.Types.PRACTICE_STARTED, Map.of("sessionId", done, "userId", user, "source", "offer", "mode", "audio",
                "language", "tn", "startedAt", now));
        chat(user, "practice.feedback", done, "ar-TN");
        chat(user, "practice.feedback", done, "ar-TN");

        String from = LocalDate.now(ZoneId.of("Africa/Tunis")).minusDays(5).toString();
        JsonNode before = read(get("/api/ai/admin/usage/summary?from=" + from + "&interviewType=offer", admin)).get("interviews");
        assertThat(before.get("started").asLong()).isEqualTo(1);
        assertThat(before.get("completed").asLong()).as("no report yet").isZero();

        // The report is written, then the session is reopened and finished again: still one completed interview
        Map<String, Object> reported = Map.of("sessionId", done, "userId", user, "source", "offer", "mode", "audio", "language", "tn",
                "startedAt", now, "finishedAt", now);
        event(Event.Types.PRACTICE_REPORTED, reported);
        event(Event.Types.PRACTICE_REPORTED, reported);
        JsonNode after = read(get("/api/ai/admin/usage/summary?from=" + from + "&language=tn&provider=Entretiens", admin));
        JsonNode interviews = after.get("interviews");
        assertThat(interviews.get("started").asLong()).isEqualTo(1);
        assertThat(interviews.get("completed").asLong()).isEqualTo(1);
        // (40 + 12) / 1e6 per call, two calls
        assertThat(interviews.get("averageCompletedUsd").decimalValue()).isEqualByComparingTo("0.000104");
        assertThat(interviews.get("overTarget").asBoolean()).isTrue();
        assertThat(after.get("topSessions").get(0).get("sessionId").asString()).isEqualTo(done.toString());
        assertThat(after.get("topSessions").get(0).get("status").asString()).isEqualTo("completed");

        JsonNode all = read(get("/api/ai/admin/usage/summary?from=" + from + "&interviewType=general", admin)).get("interviews");
        assertThat(all.get("abandoned").asLong()).as("open for 3 days, nothing since").isEqualTo(1);

        // Filters and logs: figures only, never a prompt or an answer
        JsonNode logs = read(get("/api/ai/admin/usage/logs?from=" + from + "&session=" + done, admin));
        assertThat(logs.get("total").asLong()).isEqualTo(2);
        assertThat(logs.toString()).doesNotContain("Bonjour", "Parfait", "stub-key");
        var csv = get("/api/ai/admin/usage/export.csv?from=" + from + "&provider=Entretiens", admin);
        assertThat(csv.statusCode()).isEqualTo(200);
        assertThat(csv.body()).contains("tokens_cached", done.toString()).doesNotContain("Bonjour");
        assertThat(get("/api/ai/admin/usage/summary", bearer(user, "candidate", "ai")).statusCode()).isEqualTo(403);
        put("/api/ai/admin/settings", Map.of("dailyCallsPerUser", 200, "setTarget", true), admin);
    }

    @Test
    void voiceAndOtherApisAreCounted() {
        UUID user = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        var answer = upload("/api/ai/voice?lang=fr&session=" + session, "audio", "a.webm", "OggS".getBytes(StandardCharsets.UTF_8),
                bearer(user, "candidate", "ai"));
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        // Whisper runs on nextrole's own server: its price is 0, known
        Map<String, Object> stt = rls.asSystem(() -> jdbc.sql("""
                        select kind, provider, units, unit, cost_usd, incomplete, session_id from ai.usage where user_id = ?""")
                .param(user).query().singleRow());
        assertThat(stt.get("kind")).isEqualTo("stt");
        assertThat(stt.get("provider")).isEqualTo("nextrole Whisper");
        assertThat(((java.math.BigDecimal) stt.get("units"))).isEqualByComparingTo("4.2");
        assertThat(((java.math.BigDecimal) stt.get("cost_usd"))).isEqualByComparingTo("0");
        assertThat(stt.get("incomplete")).isNull();
        assertThat(stt.get("session_id")).isEqualTo(session);

        // The live call: Google gives no figures to the server, the line has no cost
        UUID caller = UUID.randomUUID();
        assertThat(post("/api/ai/voice/sessions", Map.of("mode", "live", "session", session), bearer(caller, "candidate", "ai"))
                .statusCode()).isEqualTo(200);
        assertThat(post("/api/ai/live", Map.of("lang", "fr", "session", session), bearer(caller, "candidate", "ai")).statusCode()).isEqualTo(200);
        String incomplete = rls.asSystem(() -> jdbc.sql("select incomplete from ai.usage where user_id = ? and kind = 'live'")
                .param(caller).query(String.class).single());
        assertThat(incomplete).isEqualTo("no_usage");

        // Apify from career: per result, no price yet → incomplete; the provider's own cost when it gives one
        assertThat(post("/internal/usage", Map.of("feature", "search.apify", "provider", "Apify", "model", "linkedin-actor", "ok", true,
                "units", 25, "unit", "result"), internal()).statusCode()).isEqualTo(202);
        assertThat(post("/internal/usage", Map.of("feature", "search.apify", "provider", "Apify", "model", "linkedin-actor", "ok", true,
                "units", 25, "unit", "result", "costUsd", 0.125), internal()).statusCode()).isEqualTo(202);
        assertThat(post("/internal/usage", Map.of("feature", "x", "provider", "x", "model", "x", "ok", true), null).statusCode())
                .isEqualTo(403);
        List<Map<String, Object>> apify = rls.asSystem(() -> jdbc.sql("""
                        select cost_usd, incomplete, cost_source from ai.usage where provider = 'Apify' order by id desc limit 2""")
                .query().listOfRows());
        assertThat(apify.get(0).get("cost_source")).isEqualTo("provider");
        assertThat(((java.math.BigDecimal) apify.get(0).get("cost_usd"))).isEqualByComparingTo("0.125");
        assertThat(apify.get(1).get("cost_usd")).isNull();
        assertThat(apify.get(1).get("incomplete")).isEqualTo("no_price");
    }

    @Test
    void providerLimitsNeedTheirSource() {
        assertThat(post("/api/ai/admin/usage/limits", Map.of("scope", "provider", "provider", "NVIDIA", "metric", "requests",
                "value", 40, "period", "minute"), admin).statusCode()).as("no guessed quota").isEqualTo(400);
        assertThat(post("/api/ai/admin/usage/limits", Map.of("scope", "internal", "provider", "NVIDIA", "metric", "cost_usd",
                "value", 5, "period", "month", "note", "Seuil interne"), admin).statusCode()).isEqualTo(201);
        JsonNode limits = read(get("/api/ai/admin/usage/limits", admin));
        assertThat(limits.toString()).contains("GitHub", "rate-limits-for-the-rest-api", "Seuil interne");
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/chat/completions", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String usage = body.contains("\"silent-model\"") ? ""
                        : body.contains("\"priced-model\"") ? ",\"usage\":{\"prompt_tokens\":1000,\"completion_tokens\":500,"
                        + "\"prompt_tokens_details\":{\"cached_tokens\":200}}"
                        : ",\"usage\":{\"prompt_tokens\":40,\"completion_tokens\":12}";
                byte[] bytes = ("{\"choices\":[{\"message\":{\"content\":\"Parfait.\"}}]" + usage + "}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.createContext("/transcribe", exchange -> {
                exchange.getRequestBody().readAllBytes();
                byte[] bytes = "{\"text\":\"Bonjour.\",\"language\":\"fr\",\"seconds\":4.2}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.createContext("/v1beta/auth_tokens", exchange -> {
                exchange.getRequestBody().readAllBytes();
                byte[] bytes = "{\"name\":\"auth_tokens/t1\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
