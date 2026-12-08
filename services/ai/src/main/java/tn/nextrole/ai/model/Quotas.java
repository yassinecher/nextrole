package tn.nextrole.ai.model;

import java.time.DayOfWeek;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;

/**
 * The limits of the plans (ai.plan_limits, a copy of account's payments.plans), counted from what ai already writes:
 * ai.usage (one OK line per answer), ai.interviews (completed = its report was written) and ai.voice_sessions.
 * Days, weeks (from Monday) and months are Tunis time. Everything is checked here, on the server.
 */
@Service
public class Quotas {

    public static final ZoneId ZONE = ZoneId.of("Africa/Tunis");
    /** SQL: the plan an account works with (one parameter, the user id): its own when active, else Free. */
    public static final String PLAN_OF = """
            coalesce((select up.plan from ai.user_plans up join ai.plan_limits pl on pl.code = up.plan and pl.status = 'active'
                      where up.user_id = ?), 'free')""";

    public enum Period { DAY, WEEK, MONTH }

    /** What a limited AI feature counts: its OK answers for these tasks. */
    public enum Kind {
        CHAT("chat_per_day", Period.DAY, List.of("cv.chat", "career.chat")),
        CV_ANALYSIS("cv_analyses_month", Period.MONTH, List.of("cv.review")),
        CV_GENERATION("cv_generations_month", Period.MONTH, List.of("cv.write", "cv.offer")),
        MATCH("matches_per_day", Period.DAY, List.of("offer.match"));

        final String column;
        final Period period;
        final List<String> tasks;

        Kind(String column, Period period, List<String> tasks) {
            this.column = column;
            this.period = period;
            this.tasks = tasks;
        }

        static Kind of(String task) {
            for (Kind k : values()) {
                if (k.tasks.contains(task)) {
                    return k;
                }
            }
            return null;
        }
    }

    /** One plan's limits; null: no limit of that kind. */
    public record Limits(String code, String name, String status, Integer chatPerDay, Integer interviewsPerMonth,
                         Integer voiceMinutesDay, Integer voiceMinutesWeek, Integer voiceMinutesMonth, Integer voiceSessionMinutes,
                         Integer cvAnalysesMonth, Integer cvGenerationsMonth, Integer matchesPerDay, Integer priceMonthMinor,
                         Integer priceQuarterMinor, Integer priceYearMinor, Integer tokensDay, Integer tokensWeek) {

        public Integer tokens(Period period) {
            return period == Period.DAY ? tokensDay : period == Period.WEEK ? tokensWeek : null;
        }

        Integer of(Kind kind) {
            return switch (kind) {
                case CHAT -> chatPerDay;
                case CV_ANALYSIS -> cvAnalysesMonth;
                case CV_GENERATION -> cvGenerationsMonth;
                case MATCH -> matchesPerDay;
            };
        }
    }

    private final JdbcClient jdbc;
    private final Rls rls;
    /** Answers being written now, per account and kind: two requests at once cannot both pass the last unit. */
    private final Map<String, AtomicInteger> inFlight = new ConcurrentHashMap<>();

    Quotas(JdbcClient jdbc, Rls rls) {
        this.jdbc = jdbc;
        this.rls = rls;
    }

    // ---- windows -------------------------------------------------------------------------------------------------

    public static OffsetDateTime start(Period period, ZonedDateTime now) {
        ZonedDateTime day = now.withZoneSameInstant(ZONE).truncatedTo(ChronoUnit.DAYS);
        return switch (period) {
            case DAY -> day.toOffsetDateTime();
            case WEEK -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toOffsetDateTime();
            case MONTH -> day.withDayOfMonth(1).toOffsetDateTime();
        };
    }

    public static OffsetDateTime reset(Period period, ZonedDateTime now) {
        OffsetDateTime s = start(period, now);
        ZonedDateTime z = s.atZoneSameInstant(ZONE);
        return switch (period) {
            case DAY -> z.plusDays(1).toOffsetDateTime();
            case WEEK -> z.plusWeeks(1).toOffsetDateTime();
            case MONTH -> z.plusMonths(1).toOffsetDateTime();
        };
    }

    static ZonedDateTime now() {
        return ZonedDateTime.now(ZONE);
    }

    // ---- plans ---------------------------------------------------------------------------------------------------

    public Limits limitsOf(UUID userId) {
        return rls.asSystem(() -> {
            String code = jdbc.sql("select " + PLAN_OF).param(userId).query(String.class).single();
            return plan(code);
        });
    }

    public Limits plan(String code) {
        return rls.asSystem(() -> jdbc.sql("select * from ai.plan_limits where code = ?").param(code)
                .query((rs, n) -> row(rs)).optional()
                .orElseGet(() -> jdbc.sql("select * from ai.plan_limits where code = 'free'").query((rs, n) -> row(rs)).single()));
    }

    public List<Limits> plans() {
        return rls.asSystem(() -> jdbc.sql("select * from ai.plan_limits order by price_month_minor nulls first, code")
                .query((rs, n) -> row(rs)).list());
    }

    private static Limits row(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Limits(rs.getString("code"), rs.getString("name"), rs.getString("status"), integer(rs, "chat_per_day"),
                integer(rs, "interviews_per_month"), integer(rs, "voice_minutes_day"), integer(rs, "voice_minutes_week"),
                integer(rs, "voice_minutes_month"), integer(rs, "voice_session_minutes"), integer(rs, "cv_analyses_month"),
                integer(rs, "cv_generations_month"), integer(rs, "matches_per_day"), integer(rs, "price_month_minor"),
                integer(rs, "price_quarter_minor"), integer(rs, "price_year_minor"), integer(rs, "tokens_day"),
                integer(rs, "tokens_week"));
    }

    private static Integer integer(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        int v = rs.getInt(column);
        return rs.wasNull() ? null : v;
    }

    // ---- AI features ---------------------------------------------------------------------------------------------

    public long used(UUID userId, Kind kind, ZonedDateTime now) {
        return rls.asSystem(() -> jdbc.sql("""
                        select count(*) from ai.usage
                        where user_id = ? and ok and model is not null and task = any (?) and at >= ?""")
                .params(userId, kind.tasks.toArray(String[]::new), start(kind.period, now))
                .query(Long.class).single());
    }

    /** Released once, when the answer is written or failed. */
    public interface Pass extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * A pass for one answer (released when the answer is written, or failed). Every answer for an account needs tokens left
     * in the day and the week (the answer that crosses the budget is finished, as Claude does); a task with a cap per
     * feature also needs a unit left.
     */
    public Pass take(UUID userId, String task) {
        if (userId == null) {
            return () -> { };
        }
        Limits limits = limitsOf(userId);
        ZonedDateTime at = now();
        for (Period p : TOKEN_PERIODS) {
            Integer budget = limits.tokens(p);
            if (budget != null && tokens(userId, p, at) >= budget) {
                throw reached(p, at);
            }
        }
        Kind kind = Kind.of(task);
        if (kind == null) {
            return () -> { };
        }
        Integer limit = limits.of(kind);
        if (limit == null) {
            return () -> { };
        }
        String key = userId + ":" + kind;
        AtomicInteger flying = inFlight.computeIfAbsent(key, k -> new AtomicInteger());
        int mine = flying.incrementAndGet();
        ZonedDateTime now = now();
        if (used(userId, kind, now) + mine > limit) {
            flying.decrementAndGet();
            throw reached(kind.period, now);
        }
        return () -> {
            if (flying.decrementAndGet() <= 0) {
                inFlight.remove(key, flying);
            }
        };
    }

    public static ApiException reached(Period period, ZonedDateTime now) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "quota_reached",
                "Vous avez atteint la limite de votre forfait. " + resetText(period, now));
    }

    public static String resetText(Period period, ZonedDateTime now) {
        ZonedDateTime r = reset(period, now).atZoneSameInstant(ZONE);
        return switch (period) {
            case DAY -> "Elle revient demain à 00:00.";
            case WEEK -> "Elle revient lundi à 00:00.";
            case MONTH -> "Elle revient le " + r.format(DateTimeFormatter.ofPattern("d MMMM", Locale.FRENCH)) + ".";
        };
    }

    // ---- tokens ------------------------------------------------------------------------------------------------------

    /** The windows of the token budget: the day and the week (from Monday), Tunis time. */
    public static final List<Period> TOKEN_PERIODS = List.of(Period.DAY, Period.WEEK);

    /** A second of voice in tokens (ai.settings): Gemini Live gives no token count to the server. */
    public int voiceTokensPerSecond() {
        return rls.asSystem(() -> jdbc.sql("select voice_tokens_per_second from ai.settings").query(Integer.class).optional()
                .orElse(32));
    }

    /** Tokens used in the window: what the models read and wrote for the account, plus its seconds of voice. */
    public long tokens(UUID userId, Period period, ZonedDateTime now) {
        OffsetDateTime from = start(period, now);
        return rls.asSystem(() -> {
            long text = jdbc.sql("select coalesce(sum(tokens_in + tokens_out), 0) from ai.usage where user_id = ? and ok and at >= ?")
                    .params(userId, from).query(Long.class).single();
            long voice = jdbc.sql("select coalesce(sum(used_seconds), 0) from ai.voice_sessions where user_id = ? and opened_at >= ?")
                    .params(userId, from).query(Long.class).single();
            return text + voice * voiceTokensPerSecond();
        });
    }

    /** One window of the candidate's meter: the share used and when it comes back, never the numbers. */
    public record Window(String key, int percent, OffsetDateTime resetsAt) {
    }

    /** The day and the week, as Claude shows them. No budget for a window: not shown. */
    public List<Window> windows(UUID userId) {
        ZonedDateTime now = now();
        Limits l = limitsOf(userId);
        List<Window> out = new java.util.ArrayList<>();
        for (Period p : TOKEN_PERIODS) {
            Integer budget = l.tokens(p);
            if (budget != null) {
                Meter m = meter(p.name().toLowerCase(Locale.ROOT), budget, tokens(userId, p, now), "tokens", reset(p, now));
                out.add(new Window(m.key(), m.percent(), m.resetsAt()));
            }
        }
        return out;
    }

    /** Seconds of voice the token budget still allows, and the window that limits them (null: no budget). */
    public record VoiceRoom(long seconds, Period period) {
    }

    public VoiceRoom voiceRoom(UUID userId) {
        ZonedDateTime now = now();
        Limits l = limitsOf(userId);
        int rate = voiceTokensPerSecond();
        VoiceRoom room = new VoiceRoom(Long.MAX_VALUE, null);
        for (Period p : TOKEN_PERIODS) {
            Integer budget = l.tokens(p);
            if (budget != null) {
                long seconds = Math.max(0, budget - tokens(userId, p, now)) / rate;
                if (seconds < room.seconds()) {
                    room = new VoiceRoom(seconds, p);
                }
            }
        }
        return room;
    }

    // ---- interviews ----------------------------------------------------------------------------------------------

    /** Completed interviews this month (a deleted one still counts), and those started this month and not finished. */
    public record Interviews(Integer limit, long completed, long unfinished, OffsetDateTime resetsAt) {

        public Integer left() {
            return limit == null ? null : (int) Math.max(0, limit - completed);
        }
    }

    public Interviews interviews(UUID userId) {
        ZonedDateTime now = now();
        OffsetDateTime from = start(Period.MONTH, now);
        return rls.asSystem(() -> {
            long completed = jdbc.sql("""
                            select count(*) from ai.interviews
                            where user_id = ? and source <> 'exercise' and completed_at >= ?""")
                    .params(userId, from).query(Long.class).single();
            long unfinished = jdbc.sql("""
                            select count(*) from ai.interviews
                            where user_id = ? and source <> 'exercise' and completed_at is null and deleted_at is null and started_at >= ?""")
                    .params(userId, from).query(Long.class).single();
            return new Interviews(limitsOf(userId).interviewsPerMonth(), completed, unfinished, reset(Period.MONTH, now));
        });
    }

    // ---- summary for the candidate -------------------------------------------------------------------------------

    /** @param warning 0, 75, 90 or 100: the highest share of a limit reached */
    public record Meter(String key, Integer limit, long used, Integer left, String unit, OffsetDateTime resetsAt, int percent,
                        int warning) {
    }

    public static Meter meter(String key, Integer limit, long used, String unit, OffsetDateTime resetsAt) {
        int percent = limit == null ? 0 : limit == 0 ? 100 : (int) Math.min(100, Math.round(used * 100.0 / limit));
        int warning = limit == null ? 0 : percent >= 100 ? 100 : percent >= 90 ? 90 : percent >= 75 ? 75 : 0;
        return new Meter(key, limit, used, limit == null ? null : (int) Math.max(0, limit - used), unit, resetsAt, percent, warning);
    }

    public Map<String, Meter> meters(UUID userId, VoiceUse voice) {
        ZonedDateTime now = now();
        Limits l = limitsOf(userId);
        Map<String, Meter> out = new LinkedHashMap<>();
        for (Kind k : Kind.values()) {
            out.put(k.name().toLowerCase(Locale.ROOT), meter(k.name().toLowerCase(Locale.ROOT), l.of(k), used(userId, k, now),
                    "count", reset(k.period, now)));
        }
        Interviews i = interviews(userId);
        out.put("interviews", meter("interviews", i.limit(), i.completed(), "count", i.resetsAt()));
        out.put("voice_day", meter("voice_day", minutes(l.voiceMinutesDay()), voice.day(), "seconds", reset(Period.DAY, now)));
        out.put("voice_week", meter("voice_week", minutes(l.voiceMinutesWeek()), voice.week(), "seconds", reset(Period.WEEK, now)));
        out.put("voice_month", meter("voice_month", minutes(l.voiceMinutesMonth()), voice.month(), "seconds",
                reset(Period.MONTH, now)));
        return out;
    }

    /** Seconds of voice used in the day, the week and the month. */
    public record VoiceUse(long day, long week, long month) {
    }

    static Integer minutes(Integer m) {
        return m == null ? null : m * 60;
    }
}
