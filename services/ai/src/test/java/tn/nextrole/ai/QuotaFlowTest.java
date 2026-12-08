package tn.nextrole.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.ai.model.Quotas;
import tn.nextrole.ai.model.VoiceSessions;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tn.nextrole.platform.test.ServiceIntegrationTest;
import tools.jackson.databind.JsonNode;

/**
 * The plans' limits, counted on the server: AI answers per day or month, completed interviews per month, minutes of
 * voice per day, week, month and practice session. Resets are Tunis time; refreshes, reconnections and parallel requests
 * give nothing twice; a paid plan that is off counts as Free.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class QuotaFlowTest extends ServiceIntegrationTest {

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
    @Autowired
    Quotas quotas;
    @Autowired
    VoiceSessions voices;

    private final String admin = bearer(UUID.randomUUID(), "admin", "ai");
    private static boolean chains;

    @BeforeEach
    void models() {
        // Free with caps per feature (empty by default since V4): these tests check that a cap still holds
        Map<String, Object> free = limits(20, 2, 10, 15, 20, 10, 2, 1, 10);
        free.put("tokensDay", 100000);
        free.put("tokensWeek", 300000);
        event(Event.Types.PLAN_UPDATED, Map.of("code", "free", "name", "Gratuit", "status", "active", "limits", free,
                "pricesTn", Map.of("month", 0)));
        if (chains) {
            return;
        }
        String base = "http://localhost:" + STUB.getAddress().getPort();
        String p = read(post("/api/ai/admin/providers", Map.of("name", "Quota", "baseUrl", base, "apiKey", "stub-key-123456789"), admin))
                .get("id").asString();
        String m = read(post("/api/ai/admin/models", Map.of("providerId", p, "model", "quota-model", "inputPer1m", 1.0, "outputPer1m", 2.0),
                admin)).get("id").asString();
        for (String task : List.of("cv.write", "cv.offer", "cv.review", "cv.chat", "offer.match", "letter.write")) {
            put("/api/ai/admin/chains/" + task, Map.of("modelIds", List.of(m)), admin);
        }
        chains = true;
    }

    private int chat(UUID user, String task) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("task", task);
        body.put("messages", List.of(Map.of("role", "user", "content", "Bonjour")));
        return post("/internal/chat", body, bearer(user, "candidate", "ai")).statusCode();
    }

    private void event(String type, Map<String, Object> payload) {
        EventHandler handler = handlers.stream().filter(h -> h.type().equals(type)).findFirst().orElseThrow();
        rls.asSystem(() -> {
            handler.handle(new Event(UUID.randomUUID(), type, OffsetDateTime.now(), JSON.valueToTree(payload)));
            return null;
        });
    }

    private static Map<String, Object> limits(Integer chat, Integer interviews, Integer day, Integer week, Integer month,
                                              Integer session, Integer analyses, Integer generations, Integer matches) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("chatPerDay", chat);
        l.put("interviewsPerMonth", interviews);
        l.put("voiceMinutesDay", day);
        l.put("voiceMinutesWeek", week);
        l.put("voiceMinutesMonth", month);
        l.put("voiceSessionMinutes", session);
        l.put("cvAnalysesMonth", analyses);
        l.put("cvGenerationsMonth", generations);
        l.put("matchesPerDay", matches);
        l.put("tokensDay", null);
        l.put("tokensWeek", null);
        return l;
    }

    private void plan(String code, String status, Map<String, Object> limits) {
        event(Event.Types.PLAN_UPDATED, Map.of("code", code, "name", code, "status", status, "limits", limits,
                "pricesTn", Map.of("month", 19900, "quarter", 54000, "year", 199000)));
    }

    private void assign(UUID user, String code) {
        event(Event.Types.USER_PLAN_CHANGED, Map.of("userId", user.toString(), "plan", code));
    }

    private void sql(String sql, Object... params) {
        rls.asSystem(() -> jdbc.sql(sql).params(params).update());
    }

    /** The detail per feature: the admin's and the server's, never shown to the candidate. */
    private JsonNode meters(UUID user) {
        return JSON.valueToTree(quotas.meters(user, voices.use(user)));
    }

    private JsonNode me(UUID user) {
        var r = get("/api/ai/usage/me", bearer(user, "candidate", "ai"));
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return read(r);
    }

    // ---- windows ---------------------------------------------------------------------------------------------------

    @Test
    void windowsAreTunisDaysWeeksFromMondayAndMonths() {
        ZonedDateTime wednesday = ZonedDateTime.of(2026, 12, 9, 10, 0, 0, 0, Quotas.ZONE);
        assertThat(Quotas.start(Quotas.Period.DAY, wednesday)).isEqualTo(OffsetDateTime.parse("2026-12-09T00:00+01:00"));
        assertThat(Quotas.start(Quotas.Period.WEEK, wednesday)).isEqualTo(OffsetDateTime.parse("2026-12-07T00:00+01:00"));
        assertThat(Quotas.start(Quotas.Period.MONTH, wednesday)).isEqualTo(OffsetDateTime.parse("2026-12-01T00:00+01:00"));
        assertThat(Quotas.reset(Quotas.Period.DAY, wednesday)).isEqualTo(OffsetDateTime.parse("2026-12-10T00:00+01:00"));
        assertThat(Quotas.reset(Quotas.Period.WEEK, wednesday)).isEqualTo(OffsetDateTime.parse("2026-12-14T00:00+01:00"));
        // 23:30 in Tunis on 31 December is still December; the month resets at midnight, Tunis time
        ZonedDateTime late = ZonedDateTime.of(2026, 12, 31, 23, 30, 0, 0, Quotas.ZONE);
        assertThat(Quotas.reset(Quotas.Period.MONTH, late)).isEqualTo(OffsetDateTime.parse("2027-01-01T00:00+01:00"));
        assertThat(Quotas.start(Quotas.Period.DAY, late.withZoneSameInstant(java.time.ZoneOffset.UTC)))
                .isEqualTo(OffsetDateTime.parse("2026-12-31T00:00+01:00"));
        assertThat(Quotas.meter("x", 20, 15, "count", null).warning()).isEqualTo(75);
        assertThat(Quotas.meter("x", 20, 18, "count", null).warning()).isEqualTo(90);
        assertThat(Quotas.meter("x", 20, 20, "count", null).warning()).isEqualTo(100);
        assertThat(Quotas.meter("x", 20, 14, "count", null).warning()).isZero();
        assertThat(Quotas.meter("x", null, 999, "count", null).left()).isNull();
    }

    // ---- AI answers ------------------------------------------------------------------------------------------------

    @Test
    void freeLimitsStopAtTheirCountAndAPaidPlanOffCountsAsFree() {
        UUID user = UUID.randomUUID();
        // Free: 1 CV made per month (cv.write and cv.offer together), 2 analyses
        assertThat(chat(user, "cv.write")).isEqualTo(200);
        assertThat(chat(user, "cv.offer")).isEqualTo(429);
        var refused = post("/internal/chat", Map.of("task", "cv.write", "messages", List.of(Map.of("role", "user", "content", "x"))),
                bearer(user, "candidate", "ai"));
        assertThat(refused.statusCode()).isEqualTo(429);
        assertThat(read(refused).get("error").asString()).isEqualTo("quota_reached");
        assertThat(read(refused).get("message").asString()).contains("limite de votre forfait");
        assertThat(chat(user, "cv.review")).isEqualTo(200);
        assertThat(chat(user, "cv.review")).isEqualTo(200);
        assertThat(chat(user, "cv.review")).isEqualTo(429);
        // Not limited by a plan: letters
        assertThat(chat(user, "letter.write")).isEqualTo(200);
        // A refused request writes nothing that counts
        long ok = rls.asSystem(() -> jdbc.sql("select count(*) from ai.usage where user_id = ? and ok").param(user).query(Long.class).single());
        assertThat(ok).isEqualTo(4);
        // Each line keeps the plan of its time
        assertThat(rls.asSystem(() -> jdbc.sql("select distinct plan from ai.usage where user_id = ?").param(user)
                .query(String.class).list())).containsExactly("free");

        // On « pro » while it is off: Free's limits
        plan("pro", "disabled", limits(80, 6, 20, 35, 60, 15, 10, 5, 50));
        assign(user, "pro");
        assertThat(chat(user, "cv.write")).isEqualTo(429);
        JsonNode mine = me(user);
        assertThat(mine.get("plan").get("code").asString()).isEqualTo("free");
        assertThat(meters(user).get("cv_generation").get("warning").asInt()).isEqualTo(100);
        assertThat(meters(user).get("cv_analysis").get("left").asInt()).isZero();
        // The candidate sees only the share of the token budget, no count per feature
        assertThat(mine.has("meters")).isFalse();
        assertThat(mine.get("windows").size()).isEqualTo(2);

        // The admin turns it on (billing on, later): its limits apply at once; off again: Free
        plan("pro", "active", limits(80, 6, 20, 35, 60, 15, 10, 5, 50));
        assertThat(chat(user, "cv.write")).isEqualTo(200);
        assertThat(me(user).get("plan").get("code").asString()).isEqualTo("pro");
        plan("pro", "disabled", limits(80, 6, 20, 35, 60, 15, 10, 5, 50));
        assertThat(chat(user, "cv.write")).isEqualTo(429);
    }

    @Test
    void parallelRequestsCannotPassTheLastUnit() throws Exception {
        plan("t_par", "active", limits(3, null, null, null, null, null, null, null, null));
        UUID user = UUID.randomUUID();
        assign(user, "t_par");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Integer>> all = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                all.add(pool.submit((Callable<Integer>) () -> chat(user, "cv.chat")));
            }
            int ok = 0;
            int refused = 0;
            for (Future<Integer> f : all) {
                int status = f.get();
                ok += status == 200 ? 1 : 0;
                refused += status == 429 ? 1 : 0;
            }
            assertThat(ok).isEqualTo(3);
            assertThat(refused).isEqualTo(5);
        } finally {
            pool.shutdown();
        }
        JsonNode chat = meters(user).get("chat");
        assertThat(chat.get("used").asInt()).isEqualTo(3);
        assertThat(chat.get("left").asInt()).isZero();
        // Yesterday's answers do not count today (the day resets)
        sql("update ai.usage set at = at - interval '1 day' where user_id = ?", user);
        assertThat(chat(user, "cv.chat")).isEqualTo(200);
    }

    // ---- the token budget -------------------------------------------------------------------------------------------

    @Test
    void theTokenBudgetIsOneMeterAndStopsTheNextAnswer() {
        // Each stub answer: 40 + 12 = 52 tokens
        Map<String, Object> l = limits(null, null, null, null, null, null, null, null, null);
        l.put("tokensDay", 100);
        l.put("tokensWeek", 1000);
        plan("t_tok", "active", l);
        UUID user = UUID.randomUUID();
        assign(user, "t_tok");
        assertThat(chat(user, "cv.chat")).isEqualTo(200);
        // The answer that crosses the budget is finished; the next one is refused until tomorrow
        assertThat(chat(user, "letter.write")).isEqualTo(200);
        var refused = post("/internal/chat", Map.of("task", "cv.review", "messages", List.of(Map.of("role", "user", "content", "x"))),
                bearer(user, "candidate", "ai"));
        assertThat(refused.statusCode()).isEqualTo(429);
        assertThat(read(refused).get("message").asString()).contains("demain");
        JsonNode mine = me(user);
        assertThat(mine.get("windows").get(0).get("key").asString()).isEqualTo("day");
        assertThat(mine.get("windows").get(0).get("percent").asInt()).isEqualTo(100);
        assertThat(mine.get("windows").get(1).get("key").asString()).isEqualTo("week");
        assertThat(mine.get("windows").get(1).get("percent").asInt()).isEqualTo(10);
        assertThat(mine.get("warning").asInt()).isEqualTo(100);
        // Only shares: no token number reaches the candidate
        assertThat(mine.toString()).doesNotContain("104", "tokens", "used", "limit");
        // No voice either: the day's budget is spent
        assertThat(post("/api/ai/voice/sessions", Map.of("mode", "own"), bearer(user, "candidate", "ai")).statusCode()).isEqualTo(429);
        // Yesterday's answers leave today's budget
        sql("update ai.usage set at = at - interval '1 day' where user_id = ?", user);
        assertThat(me(user).get("windows").get(0).get("percent").asInt()).isZero();
        assertThat(chat(user, "cv.chat")).isEqualTo(200);
    }

    @Test
    void voiceSpendsTheTokenBudget() {
        Map<String, Object> l = limits(null, null, null, null, null, null, null, null, null);
        l.put("tokensDay", 32 * 120);
        plan("t_tokv", "active", l);
        UUID user = UUID.randomUUID();
        String token = bearer(user, "candidate", "ai");
        assign(user, "t_tokv");
        // 32 tokens a second (the default rate): 120 s of voice in the day's budget
        JsonNode open = read(post("/api/ai/voice/sessions", Map.of("mode", "own"), token));
        assertThat(open.get("grantedSeconds").asInt()).isEqualTo(120);
        assertThat(open.get("limitedBy").asString()).isEqualTo("day");
        String id = open.get("id").asString();
        post("/api/ai/voice/sessions/" + id + "/beat", Map.of(), token);
        sql("update ai.voice_sessions set used_seconds = 45, last_beat_at = now() - interval '15 seconds' where id = ?::uuid", id);
        post("/api/ai/voice/sessions/" + id + "/end", Map.of("reason", "done"), token);
        // 60 s used: half the day's budget
        assertThat(me(user).get("windows").get(0).get("percent").asInt()).isEqualTo(50);
        assertThat(read(post("/api/ai/voice/sessions", Map.of("mode", "own"), token)).get("grantedSeconds").asInt()).isEqualTo(60);
    }

    // ---- interviews ------------------------------------------------------------------------------------------------

    @Test
    void anInterviewCountsOnceItsReportIsWritten() {
        UUID user = UUID.randomUUID();
        String token = bearer(user, "candidate", "ai");
        List<UUID> sessions = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        String now = OffsetDateTime.now().toString();
        for (UUID s : sessions) {
            event(Event.Types.PRACTICE_STARTED, Map.of("sessionId", s.toString(), "userId", user.toString(), "source", "general",
                    "mode", "audio", "language", "fr", "startedAt", now));
        }
        // One report written, twice (a resumed session): still one interview
        Map<String, Object> report = Map.of("sessionId", sessions.get(0).toString(), "userId", user.toString(), "source", "general",
                "mode", "audio", "language", "fr", "startedAt", now, "finishedAt", now);
        event(Event.Types.PRACTICE_REPORTED, report);
        event(Event.Types.PRACTICE_REPORTED, report);
        JsonNode q = read(get("/internal/quota/interview", token));
        assertThat(q.get("plan").asString()).isEqualTo("free");
        assertThat(q.get("limit").asInt()).isEqualTo(2);
        assertThat(q.get("completed").asInt()).isEqualTo(1);
        // The two others: no report (failed or not finished): not counted, but not finished either
        assertThat(q.get("unfinished").asInt()).isEqualTo(2);
        assertThat(q.get("left").asInt()).isEqualTo(1);
        // A completed interview deleted by the candidate still counts
        event(Event.Types.PRACTICE_DELETED, Map.of("sessionId", sessions.get(0).toString()));
        assertThat(read(get("/internal/quota/interview", token)).get("completed").asInt()).isEqualTo(1);
        event(Event.Types.PRACTICE_REPORTED, Map.of("sessionId", sessions.get(1).toString(), "userId", user.toString(), "source", "general",
                "mode", "audio", "language", "fr", "startedAt", now, "finishedAt", now));
        JsonNode full = read(get("/internal/quota/interview", token));
        assertThat(full.get("left").asInt()).isZero();
        assertThat(meters(user).get("interviews").get("warning").asInt()).isEqualTo(100);
        assertThat(get("/internal/quota/interview", null).statusCode()).isEqualTo(401);
    }

    // ---- voice -----------------------------------------------------------------------------------------------------

    @Test
    void voiceCountsConnectedTimeAndGivesNothingTwice() {
        UUID user = UUID.randomUUID();
        String token = bearer(user, "candidate", "ai");
        UUID practice = UUID.randomUUID();
        // Free: 10 min a day, 15 a week, 20 a month, 10 per session
        JsonNode open = read(post("/api/ai/voice/sessions", Map.of("session", practice, "mode", "live"), token));
        assertThat(open.get("grantedSeconds").asInt()).isEqualTo(600);
        String id = open.get("id").asString();
        // Before the connection, nothing counts; the first beat connects
        JsonNode first = read(post("/api/ai/voice/sessions/" + id + "/beat", Map.of(), token));
        assertThat(first.get("usedSeconds").asInt()).isZero();
        // 15 s connected
        sql("update ai.voice_sessions set last_beat_at = now() - interval '15 seconds' where id = ?::uuid", id);
        assertThat(read(post("/api/ai/voice/sessions/" + id + "/beat", Map.of(), token)).get("usedSeconds").asInt()).isEqualTo(15);
        // A long silence of the browser (lost connection): at most 20 s counted
        sql("update ai.voice_sessions set last_beat_at = now() - interval '50 seconds' where id = ?::uuid", id);
        assertThat(read(post("/api/ai/voice/sessions/" + id + "/beat", Map.of(), token)).get("usedSeconds").asInt()).isEqualTo(35);
        // Another person cannot beat for it
        assertThat(post("/api/ai/voice/sessions/" + id + "/beat", Map.of(), bearer(UUID.randomUUID(), "candidate", "ai")).statusCode())
                .isEqualTo(404);

        // A refresh: the open call closes (its time stays), the new one gets what is left of the session
        JsonNode again = read(post("/api/ai/voice/sessions", Map.of("session", practice, "mode", "live"), token));
        assertThat(again.get("grantedSeconds").asInt()).isEqualTo(565);
        assertThat(read(post("/api/ai/voice/sessions/" + id + "/beat", Map.of(), token)).get("stop").asBoolean()).isTrue();
        String id2 = again.get("id").asString();
        post("/api/ai/voice/sessions/" + id2 + "/beat", Map.of(), token);
        // The limit: the server stops the call
        sql("update ai.voice_sessions set used_seconds = 555, last_beat_at = now() - interval '15 seconds' where id = ?::uuid", id2);
        JsonNode last = read(post("/api/ai/voice/sessions/" + id2 + "/beat", Map.of(), token));
        assertThat(last.get("usedSeconds").asInt()).isEqualTo(565);
        assertThat(last.get("stop").asBoolean()).isTrue();
        assertThat(last.get("reason").asString()).isEqualTo("limit");
        // No door once it is over, and no new call for this session nor today
        assertThat(post("/api/ai/live", Map.of("lang", "fr"), token).statusCode()).isEqualTo(429);
        var sessionOver = post("/api/ai/voice/sessions", Map.of("session", practice, "mode", "live"), token);
        assertThat(sessionOver.statusCode()).isEqualTo(429);
        assertThat(sessionOver.body()).contains("séance");
        var dayOver = post("/api/ai/voice/sessions", Map.of("session", UUID.randomUUID(), "mode", "live"), token);
        assertThat(dayOver.statusCode()).isEqualTo(429);
        assertThat(read(dayOver).get("error").asString()).isEqualTo("quota_reached");

        JsonNode meters = meters(user);
        assertThat(meters.get("voice_day").get("used").asInt()).isEqualTo(600);
        assertThat(meters.get("voice_day").get("warning").asInt()).isEqualTo(100);
        assertThat(meters.get("voice_week").get("limit").asInt()).isEqualTo(900);
        assertThat(meters.get("voice_month").get("left").asInt()).isEqualTo(600);
    }

    @Test
    void voiceWindowsResetAndAStaleCallKeepsOnlyItsBeats() {
        UUID user = UUID.randomUUID();
        String token = bearer(user, "candidate", "ai");
        ZonedDateTime now = ZonedDateTime.now(Quotas.ZONE);
        OffsetDateTime dayStart = Quotas.start(Quotas.Period.DAY, now);
        OffsetDateTime weekStart = Quotas.start(Quotas.Period.WEEK, now);
        OffsetDateTime monthStart = Quotas.start(Quotas.Period.MONTH, now);
        // Past calls: 5 min yesterday evening, 4 min last month (or earlier this week)
        OffsetDateTime yesterday = dayStart.minusHours(2);
        OffsetDateTime lastMonth = monthStart.minusDays(3);
        sql("""
                insert into ai.voice_sessions (user_id, plan, mode, opened_at, granted_seconds, connected_at, last_beat_at, used_seconds,
                                               closed_at, end_reason)
                values (?, 'free', 'live', ?, 600, ?, ?, 300, ?, 'done'), (?, 'free', 'live', ?, 600, ?, ?, 240, ?, 'done')""",
                user, yesterday, yesterday, yesterday, yesterday, user, lastMonth, lastMonth, lastMonth, lastMonth);
        long week = (yesterday.isBefore(weekStart) ? 0 : 300) + (lastMonth.isBefore(weekStart) ? 0 : 240);
        long month = (yesterday.isBefore(monthStart) ? 0 : 300) + (lastMonth.isBefore(monthStart) ? 0 : 240);
        long expected = Math.min(600, Math.min(900 - week, 1200 - month));
        JsonNode open = read(post("/api/ai/voice/sessions", Map.of("mode", "own"), token));
        assertThat(open.get("grantedSeconds").asInt()).isEqualTo((int) expected);
        // The page closed without a word: the call ends when read, with the time of its beats only
        String id = open.get("id").asString();
        post("/api/ai/voice/sessions/" + id + "/beat", Map.of(), token);
        sql("update ai.voice_sessions set used_seconds = 30, last_beat_at = now() - interval '5 minutes' where id = ?::uuid", id);
        JsonNode meters = meters(user);
        assertThat(meters.get("voice_day").get("used").asInt()).isEqualTo(30);
        String reason = rls.asSystem(() -> jdbc.sql("select end_reason from ai.voice_sessions where id = ?::uuid").param(id)
                .query(String.class).single());
        assertThat(reason).isEqualTo("expired");
        // Calls opened and never connected: limited per day
        for (int i = 0; i < 10; i++) {
            post("/api/ai/voice/sessions", Map.of("mode", "live"), token);
        }
        var looping = post("/api/ai/voice/sessions", Map.of("mode", "live"), token);
        assertThat(looping.statusCode()).isEqualTo(429);
        assertThat(looping.body()).contains("voice_retry_limit");
    }

    // ---- admin -----------------------------------------------------------------------------------------------------

    @Test
    void adminComparesThePlansWithoutPersonalData() {
        UUID user = UUID.randomUUID();
        chat(user, "cv.review");
        String candidate = bearer(user, "candidate", "ai");
        assertThat(get("/api/ai/admin/usage/plans", candidate).statusCode()).isEqualTo(403);
        assertThat(put("/api/ai/admin/usage/economics", Map.of("shareMinPercent", 25, "shareMaxPercent", 30, "vatPercent", 19,
                "tndPerUsd", 3.1), candidate).statusCode()).isEqualTo(403);
        var bad = put("/api/ai/admin/usage/economics", Map.of("shareMinPercent", 40, "shareMaxPercent", 30, "vatPercent", 19,
                "tndPerUsd", 3.1), admin);
        assertThat(bad.statusCode()).isEqualTo(400);
        var set = put("/api/ai/admin/usage/economics", Map.of("shareMinPercent", 25, "shareMaxPercent", 30, "vatPercent", 19,
                "tndPerUsd", 3.1), admin);
        assertThat(set.statusCode()).as(set.body()).isEqualTo(200);
        var report = get("/api/ai/admin/usage/plans", admin);
        assertThat(report.statusCode()).as(report.body()).isEqualTo(200);
        JsonNode r = read(report);
        assertThat(r.get("zone").asString()).isEqualTo("Africa/Tunis");
        assertThat(r.get("economics").get("tndPerUsd").asDouble()).isEqualTo(3.1);
        JsonNode free = null;
        JsonNode premium = null;
        for (JsonNode p : r.get("plans")) {
            if (p.get("code").asString().equals("free")) {
                free = p;
            }
            if (p.get("code").asString().equals("premium")) {
                premium = p;
            }
        }
        assertThat(free).isNotNull();
        assertThat(free.get("activeUsers").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(free.get("costUsd").decimalValue()).isPositive();
        assertThat(free.get("targetCostMaxTnd").isNull()).isTrue();
        // Premium: 39,9 TND, 19 % VAT → 33,529 TND net; 25–30 % → 8,382 to 10,059 TND of AI per user
        assertThat(premium.get("netMonthTnd").decimalValue()).isEqualByComparingTo("33.529");
        assertThat(premium.get("targetCostMinTnd").decimalValue()).isEqualByComparingTo("8.382");
        assertThat(premium.get("targetCostMaxTnd").decimalValue()).isEqualByComparingTo("10.059");
        // Users appear by the beginning of their id only
        assertThat(report.body()).doesNotContain(user.toString());
        assertThat(get("/api/ai/admin/usage/plans?month=2026-13", admin).statusCode()).isEqualTo(400);
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/chat/completions", exchange -> {
                exchange.getRequestBody().readAllBytes();
                try {
                    // Slow enough for parallel requests to meet
                    Thread.sleep(150);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                byte[] bytes = "{\"choices\":[{\"message\":{\"content\":\"Parfait.\"}}],\"usage\":{\"prompt_tokens\":40,\"completion_tokens\":12}}"
                        .getBytes(StandardCharsets.UTF_8);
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
            server.setExecutor(Executors.newFixedThreadPool(8));
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
