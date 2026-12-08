package tn.nextrole.career.apply;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.security.ActorContext;

/**
 * « Mes chiffres » on the candidate's dashboard (sprint phase 2, §6): what their own applications say, counted from what
 * they did, never estimated. Weeks start on Monday, Tunis time. A rate is null until there are enough sent applications to
 * mean something.
 */
@RestController
class StatsController {

    static final ZoneId ZONE = ZoneId.of("Africa/Tunis");
    static final int WEEKS = 8;
    /** Under that many sent applications, no rate: 1 answer out of 1 is not « 100 % ». */
    static final int MIN_FOR_RATE = 3;
    static final List<String> STAGES = List.of("to_send", "sent", "interview", "offer", "rejected", "dropped");

    record Week(LocalDate start, long added, long sent) {
    }

    /**
     * @param sent         applications sent (a date, or a stage past « à envoyer »)
     * @param answered     sent ones that got an answer: interview, offer or refusal
     * @param interviews   sent ones that reached an interview (or an offer)
     * @param responseRate answered ÷ sent in %, null under {@link #MIN_FOR_RATE} sent
     * @param interviewRate interviews ÷ sent in %, null under {@link #MIN_FOR_RATE} sent
     * @param daysToAnswer median days from the sending to the answer, null without a dated answer
     */
    record Stats(long total, Map<String, Long> stages, long sent, long answered, long interviews, Integer responseRate,
                 Integer interviewRate, Integer daysToAnswer, List<Week> weeks) {
    }

    private final JdbcClient jdbc;

    StatsController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/career/stats")
    Stats stats() {
        UUID me = ActorContext.current().userId();
        Map<String, Long> stages = new LinkedHashMap<>();
        STAGES.forEach(s -> stages.put(s, 0L));
        jdbc.sql("select stage, count(*) from career.applications where user_id = ? group by stage").param(me)
                .query(rs -> {
                    stages.put(rs.getString(1), rs.getLong(2));
                });
        long total = stages.values().stream().mapToLong(Long::longValue).sum();
        record Counts(long sent, long answered, long interviews) {
        }
        Counts c = jdbc.sql("""
                        select count(*) filter (where sent),
                               count(*) filter (where sent and stage in ('interview', 'offer', 'rejected')),
                               count(*) filter (where sent and stage in ('interview', 'offer'))
                        from (select stage, (sent_at is not null or stage in ('sent', 'interview', 'offer', 'rejected')) as sent
                              from career.applications where user_id = ?) a""")
                .param(me).query((rs, n) -> new Counts(rs.getLong(1), rs.getLong(2), rs.getLong(3))).single();
        // The answer's day: the first stage event after the sending that moved it to interview, offer or refusal
        Integer days = jdbc.sql("""
                        select percentile_disc(0.5) within group (order by d)::int from (
                            select (min(e.at) at time zone 'Africa/Tunis')::date - a.sent_at as d
                            from career.applications a join career.application_events e on e.application_id = a.id
                            where a.user_id = ? and a.sent_at is not null and a.stage in ('interview', 'offer', 'rejected')
                              and e.kind = 'stage' and (e.at at time zone 'Africa/Tunis')::date >= a.sent_at
                            group by a.id, a.sent_at) x""")
                .param(me).query(Integer.class).optional().orElse(null);
        LocalDate thisWeek = LocalDate.now(ZONE).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate first = thisWeek.minusWeeks(WEEKS - 1);
        Map<LocalDate, long[]> byWeek = new LinkedHashMap<>();
        for (int i = 0; i < WEEKS; i++) {
            byWeek.put(first.plusWeeks(i), new long[2]);
        }
        jdbc.sql("""
                        select date_trunc('week', created_at at time zone 'Africa/Tunis')::date, count(*) from career.applications
                        where user_id = ? and created_at >= (?::date)::timestamp at time zone 'Africa/Tunis' group by 1""")
                .params(me, first).query(rs -> {
                    long[] w = byWeek.get(rs.getObject(1, LocalDate.class));
                    if (w != null) {
                        w[0] = rs.getLong(2);
                    }
                });
        jdbc.sql("""
                        select date_trunc('week', sent_at)::date, count(*) from career.applications
                        where user_id = ? and sent_at >= ? group by 1""")
                .params(me, first).query(rs -> {
                    long[] w = byWeek.get(rs.getObject(1, LocalDate.class));
                    if (w != null) {
                        w[1] = rs.getLong(2);
                    }
                });
        List<Week> weeks = new ArrayList<>();
        byWeek.forEach((start, w) -> weeks.add(new Week(start, w[0], w[1])));
        boolean enough = c.sent() >= MIN_FOR_RATE;
        return new Stats(total, stages, c.sent(), c.answered(), c.interviews(),
                enough ? (int) Math.round(c.answered() * 100.0 / c.sent()) : null,
                enough ? (int) Math.round(c.interviews() * 100.0 / c.sent()) : null, days, weeks);
    }
}
