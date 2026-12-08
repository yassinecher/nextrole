package tn.nextrole.ai.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.ai.model.Quotas;
import tn.nextrole.ai.model.VoiceSessions;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Outbox;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;

/**
 * The plans' limits for the candidate (« Utilisation de l’IA »), the voice call's meter, the interview allowance for
 * coach, and the economics of the plans for the admin. No payment here: billing is off.
 */
@RestController
class QuotaController {

    record OpenBody(UUID session, @Size(max = 4) String mode) {
    }

    record EndBody(@Size(max = 10) String reason) {
    }

    record PlanInfo(String code, String name) {
    }

    /**
     * The candidate's meter, as Claude shows it: the share of the day's and the week's token budget used and when each
     * comes back. No count, no token number, no detail per feature.
     */
    record Me(PlanInfo plan, List<Quotas.Window> windows, int warning) {
    }

    record InterviewQuota(String plan, Integer limit, long completed, long unfinished, Integer left, OffsetDateTime resetsAt) {
    }

    record Economics(Integer shareMinPercent, Integer shareMaxPercent, BigDecimal vatPercent, BigDecimal tndPerUsd,
                     Integer voiceTokensPerSecond) {
    }

    record EconomicsBody(@Min(1) @Max(100) int shareMinPercent, @Min(1) @Max(100) int shareMaxPercent,
                         @DecimalMin("0") @DecimalMax("50") BigDecimal vatPercent,
                         @DecimalMin(value = "0", inclusive = false) @DecimalMax("1000") BigDecimal tndPerUsd,
                         @Min(1) @Max(1000) Integer voiceTokensPerSecond) {
    }

    /** One user who used a lot this month: the beginning of the id only, never a name or an e-mail. */
    record Heavy(String user, String plan, BigDecimal costUsd, long requests, long voiceSeconds, long interviews) {
    }

    record Feature(String task, long requests, BigDecimal costUsd) {
    }

    /**
     * @param targetCostTnd    the AI cost per paying user the target share allows (net monthly price × share), null for Free
     * @param voiceWorstUsd    the voice cost of a user who uses every minute of the month, at the observed price per minute
     * @param voiceSustainable false: the monthly voice allowance alone costs more than the target
     */
    record PlanStats(String code, String name, String status, Quotas.Limits limits, long activeUsers, long assignedUsers,
                     BigDecimal costUsd, BigDecimal avgCostPerUserUsd, BigDecimal voiceCostUsd, BigDecimal avgVoiceCostPerUserUsd,
                     long voiceSeconds, long completedInterviews, long interruptedInterviews, BigDecimal avgCostPerInterviewUsd,
                     int usersAtLimitPercent, Map<String, Long> atLimit, BigDecimal netMonthTnd, BigDecimal targetCostMinTnd,
                     BigDecimal targetCostMaxTnd, BigDecimal avgCostPerUserTnd, BigDecimal costSharePercent,
                     BigDecimal voiceWorstUsd, Boolean voiceSustainable, List<Feature> features) {
    }

    record PlansReport(String month, String zone, Economics economics, BigDecimal voiceUsdPerMinute, long voiceCostedSeconds,
                       List<PlanStats> plans, List<Heavy> heavy) {
    }

    private final Quotas quotas;
    private final VoiceSessions voices;
    private final JdbcClient jdbc;
    private final Rls rls;
    private final RateLimiter limits;
    private final Outbox outbox;

    QuotaController(Quotas quotas, VoiceSessions voices, JdbcClient jdbc, Rls rls, RateLimiter limits, Outbox outbox) {
        this.quotas = quotas;
        this.voices = voices;
        this.jdbc = jdbc;
        this.rls = rls;
        this.limits = limits;
        this.outbox = outbox;
    }

    // ---- the call's meter ----------------------------------------------------------------------------------------

    @PostMapping("/api/ai/voice/sessions")
    VoiceSessions.Opened open(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody OpenBody body) {
        limits.check("voice-open:" + jwt.getSubject(), 60, java.time.Duration.ofHours(1));
        return voices.open(UUID.fromString(jwt.getSubject()), body.session(), body.mode());
    }

    @PostMapping("/api/ai/voice/sessions/{id}/beat")
    VoiceSessions.Beat beat(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return voices.beat(UUID.fromString(jwt.getSubject()), id);
    }

    @PostMapping("/api/ai/voice/sessions/{id}/end")
    VoiceSessions.Beat end(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody(required = false) EndBody body) {
        return voices.end(UUID.fromString(jwt.getSubject()), id, body == null ? null : body.reason());
    }

    // ---- the candidate -------------------------------------------------------------------------------------------

    @GetMapping("/api/ai/usage/me")
    Me me(@AuthenticationPrincipal Jwt jwt) {
        UUID user = UUID.fromString(jwt.getSubject());
        Quotas.Limits l = quotas.limitsOf(user);
        voices.use(user);
        List<Quotas.Window> windows = quotas.windows(user);
        int top = windows.stream().mapToInt(Quotas.Window::percent).max().orElse(0);
        int warning = top >= 100 ? 100 : top >= 90 ? 90 : top >= 75 ? 75 : 0;
        return new Me(new PlanInfo(l.code(), l.name()), windows, warning);
    }

    /** For coach, with the candidate's own token, before a practice session opens. */
    @GetMapping("/internal/quota/interview")
    InterviewQuota interview(@AuthenticationPrincipal Jwt jwt) {
        UUID user = UUID.fromString(jwt.getSubject());
        Quotas.Interviews i = quotas.interviews(user);
        return new InterviewQuota(quotas.limitsOf(user).code(), i.limit(), i.completed(), i.unfinished(), i.left(), i.resetsAt());
    }

    // ---- the admin -----------------------------------------------------------------------------------------------

    @PutMapping("/api/ai/admin/usage/economics")
    @Transactional
    Economics economics(@Valid @RequestBody EconomicsBody body) {
        if (body.shareMinPercent() > body.shareMaxPercent()) {
            throw ApiException.badRequest("bad_share", "Le minimum dépasse le maximum.");
        }
        jdbc.sql("""
                        update ai.settings set ai_cost_share_min_percent = ?, ai_cost_share_max_percent = ?, vat_percent = ?,
                               tnd_per_usd = ?, voice_tokens_per_second = coalesce(?, voice_tokens_per_second), updated_at = now()""")
                .params(body.shareMinPercent(), body.shareMaxPercent(), body.vatPercent(), body.tndPerUsd(),
                        body.voiceTokensPerSecond()).update();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("shareMinPercent", body.shareMinPercent());
        details.put("shareMaxPercent", body.shareMaxPercent());
        details.put("vatPercent", body.vatPercent());
        details.put("tndPerUsd", body.tndPerUsd());
        details.put("voiceTokensPerSecond", body.voiceTokensPerSecond());
        outbox.audit("ai.economics_updated", "ai_settings", null, details);
        return economics();
    }

    private Economics economics() {
        return rls.asSystem(() -> jdbc.sql("""
                        select ai_cost_share_min_percent, ai_cost_share_max_percent, vat_percent, tnd_per_usd,
                               voice_tokens_per_second from ai.settings""")
                .query((rs, n) -> new Economics((Integer) rs.getObject(1), (Integer) rs.getObject(2), rs.getBigDecimal(3),
                        rs.getBigDecimal(4), (Integer) rs.getObject(5)))
                .single());
    }

    /** The plans compared over a month (Tunis time): cost, voice, interviews, limits reached, target share of the price. */
    @GetMapping("/api/ai/admin/usage/plans")
    PlansReport plans(@RequestParam(name = "month", required = false) String month) {
        YearMonth ym;
        try {
            ym = month == null || month.isBlank() ? YearMonth.now(Quotas.ZONE) : YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("bad_month", "Mois invalide (AAAA-MM).");
        }
        OffsetDateTime from = ym.atDay(1).atStartOfDay(Quotas.ZONE).toOffsetDateTime();
        OffsetDateTime to = ym.plusMonths(1).atDay(1).atStartOfDay(Quotas.ZONE).toOffsetDateTime();
        return rls.asSystem(() -> report(ym, from, to));
    }

    private PlansReport report(YearMonth ym, OffsetDateTime from, OffsetDateTime to) {
        Economics eco = economics();
        // The observed price of a minute of voice: the live lines whose cost is known, over the seconds of their calls.
        record VoicePrice(BigDecimal cost, long seconds) {
        }
        VoicePrice vp = jdbc.sql("""
                        select coalesce(sum(u.cost_usd), 0), coalesce((select sum(v.used_seconds) from ai.voice_sessions v
                            where v.opened_at >= ? and v.opened_at < ? and exists (select 1 from ai.usage w where w.kind = 'live'
                                and w.session_id = v.session_id and w.cost_usd is not null)), 0)
                        from ai.usage u where u.kind = 'live' and u.at >= ? and u.at < ? and u.cost_usd is not null""")
                .params(from, to, from, to)
                .query((rs, n) -> new VoicePrice(rs.getBigDecimal(1), rs.getLong(2))).single();
        BigDecimal perMinute = vp.seconds() > 0
                ? vp.cost().multiply(BigDecimal.valueOf(60)).divide(BigDecimal.valueOf(vp.seconds()), 6, RoundingMode.HALF_UP) : null;
        Map<String, Long> assigned = new HashMap<>();
        jdbc.sql("select plan, count(*) from ai.user_plans group by plan").query(rs -> {
            assigned.put(rs.getString(1), rs.getLong(2));
        });
        List<PlanStats> out = new ArrayList<>();
        for (Quotas.Limits l : quotas.plans()) {
            out.add(stats(l, from, to, eco, perMinute, assigned.getOrDefault(l.code(), 0L)));
        }
        List<Heavy> heavy = jdbc.sql("""
                        select u.user_id, max(u.plan) as plan, coalesce(sum(u.cost_usd), 0) as cost, count(*) as requests,
                               coalesce((select sum(v.used_seconds) from ai.voice_sessions v
                                         where v.user_id = u.user_id and v.opened_at >= ? and v.opened_at < ?), 0) as voice,
                               (select count(*) from ai.interviews i where i.user_id = u.user_id and i.completed_at >= ?
                                    and i.completed_at < ?) as interviews
                        from ai.usage u where u.user_id is not null and u.at >= ? and u.at < ?
                        group by u.user_id order by cost desc, requests desc limit 10""")
                .params(from, to, from, to, from, to)
                .query((rs, n) -> new Heavy(rs.getString(1).substring(0, 8), rs.getString(2), rs.getBigDecimal(3), rs.getLong(4),
                        rs.getLong(5), rs.getLong(6)))
                .list();
        return new PlansReport(ym.toString(), Quotas.ZONE.getId(), eco, perMinute, vp.seconds(), out, heavy);
    }

    private PlanStats stats(Quotas.Limits l, OffsetDateTime from, OffsetDateTime to, Economics eco, BigDecimal perMinute,
                            long assigned) {
        String code = l.code();
        record Cost(long users, BigDecimal cost, BigDecimal voice) {
        }
        Cost c = jdbc.sql("""
                        select count(distinct user_id), coalesce(sum(cost_usd), 0), coalesce(sum(cost_usd) filter (where kind = 'live'), 0)
                        from ai.usage where plan = ? and at >= ? and at < ?""")
                .params(code, from, to)
                .query((rs, n) -> new Cost(rs.getLong(1), rs.getBigDecimal(2), rs.getBigDecimal(3))).single();
        long voiceSeconds = jdbc.sql("select coalesce(sum(used_seconds), 0) from ai.voice_sessions where plan = ? and opened_at >= ? and opened_at < ?")
                .params(code, from, to).query(Long.class).single();
        String planOfInterview = "coalesce((select up.plan from ai.user_plans up where up.user_id = i.user_id), 'free') = ?";
        long completed = jdbc.sql("select count(*) from ai.interviews i where completed_at >= ? and completed_at < ? and " + planOfInterview)
                .params(from, to, code).query(Long.class).single();
        long interrupted = jdbc.sql("""
                        select count(*) from ai.interviews i where started_at >= ? and started_at < ? and completed_at is null
                            and (deleted_at is not null or started_at < now() - interval '24 hours')""" + " and " + planOfInterview)
                .params(from, to, code).query(Long.class).single();
        BigDecimal interviewCost = jdbc.sql("""
                        select coalesce(sum(u.cost_usd), 0) from ai.usage u join ai.interviews i on i.session_id = u.session_id
                        where i.completed_at >= ? and i.completed_at < ? and u.plan = ?""")
                .params(from, to, code).query(BigDecimal.class).single();
        List<Feature> features = jdbc.sql("""
                        select task, count(*), coalesce(sum(cost_usd), 0) from ai.usage where plan = ? and at >= ? and at < ?
                        group by task order by 3 desc, 2 desc limit 8""")
                .params(code, from, to)
                .query((rs, n) -> new Feature(rs.getString(1), rs.getLong(2), rs.getBigDecimal(3))).list();
        Map<String, Long> atLimit = atLimit(l, from, to);
        Set<String> anyone = new HashSet<>();
        jdbc.sql("""
                        select distinct user_id::text from ai.usage where plan = ? and at >= ? and at < ? and user_id is not null
                        union select distinct user_id::text from ai.voice_sessions where plan = ? and opened_at >= ? and opened_at < ?""")
                .params(code, from, to, code, from, to).query(rs -> {
                    anyone.add(rs.getString(1));
                });
        Set<String> limited = limitedUsers(l, from, to);
        limited.retainAll(anyone);
        int atLimitPercent = anyone.isEmpty() ? 0 : (int) Math.round(limited.size() * 100.0 / anyone.size());
        long users = Math.max(c.users(), anyone.size());
        BigDecimal avg = users == 0 ? null : c.cost().divide(BigDecimal.valueOf(users), 6, RoundingMode.HALF_UP);
        BigDecimal avgVoice = users == 0 ? null : c.voice().divide(BigDecimal.valueOf(users), 6, RoundingMode.HALF_UP);
        BigDecimal perInterview = completed == 0 ? null : interviewCost.divide(BigDecimal.valueOf(completed), 6, RoundingMode.HALF_UP);
        // The target: AI cost per paying user = the monthly price without VAT × the share (25–30 %).
        BigDecimal net = null;
        BigDecimal targetMin = null;
        BigDecimal targetMax = null;
        if (l.priceMonthMinor() != null && l.priceMonthMinor() > 0 && eco.vatPercent() != null) {
            net = BigDecimal.valueOf(l.priceMonthMinor()).divide(BigDecimal.valueOf(1000), 3, RoundingMode.HALF_UP)
                    .divide(BigDecimal.ONE.add(eco.vatPercent().divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP)), 3,
                            RoundingMode.HALF_UP);
            if (eco.shareMinPercent() != null) {
                targetMin = net.multiply(BigDecimal.valueOf(eco.shareMinPercent())).divide(BigDecimal.valueOf(100), 3, RoundingMode.HALF_UP);
            }
            if (eco.shareMaxPercent() != null) {
                targetMax = net.multiply(BigDecimal.valueOf(eco.shareMaxPercent())).divide(BigDecimal.valueOf(100), 3, RoundingMode.HALF_UP);
            }
        }
        BigDecimal avgTnd = avg == null || eco.tndPerUsd() == null ? null : avg.multiply(eco.tndPerUsd()).setScale(3, RoundingMode.HALF_UP);
        BigDecimal share = avgTnd == null || net == null || net.signum() == 0 ? null
                : avgTnd.multiply(BigDecimal.valueOf(100)).divide(net, 1, RoundingMode.HALF_UP);
        BigDecimal voiceWorst = perMinute == null || l.voiceMinutesMonth() == null ? null
                : perMinute.multiply(BigDecimal.valueOf(l.voiceMinutesMonth())).setScale(4, RoundingMode.HALF_UP);
        Boolean sustainable = null;
        if (voiceWorst != null && eco.tndPerUsd() != null) {
            BigDecimal worstTnd = voiceWorst.multiply(eco.tndPerUsd());
            // Free earns nothing: its voice is a cost to keep small; a paid plan's voice must fit in its target.
            sustainable = targetMax == null ? null : worstTnd.compareTo(targetMax) <= 0;
        }
        return new PlanStats(code, l.name(), l.status(), l, users, assigned, c.cost(), avg, c.voice(), avgVoice, voiceSeconds,
                completed, interrupted, perInterview, atLimitPercent, atLimit, net, targetMin, targetMax, avgTnd, share,
                voiceWorst, sustainable, features);
    }

    /** How many users reached each limit at least once in the month (on this plan). */
    private Map<String, Long> atLimit(Quotas.Limits l, OffsetDateTime from, OffsetDateTime to) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> e : limitedByKind(l, from, to).entrySet()) {
            out.put(e.getKey(), (long) e.getValue().size());
        }
        return out;
    }

    private Set<String> limitedUsers(Quotas.Limits l, OffsetDateTime from, OffsetDateTime to) {
        Set<String> all = new HashSet<>();
        limitedByKind(l, from, to).values().forEach(all::addAll);
        return all;
    }

    private Map<String, Set<String>> limitedByKind(Quotas.Limits l, OffsetDateTime from, OffsetDateTime to) {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        String zone = Quotas.ZONE.getId();
        // The token budget of a day (text tokens + seconds of voice × the rate), reached on at least one day of the month
        out.put("tokens", users("""
                select user_id::text from (
                    select user_id, (at at time zone '%1$s')::date as d, sum(tokens_in + tokens_out)::bigint as t from ai.usage
                    where plan = ? and ok and at >= ? and at < ? and user_id is not null group by 1, 2
                    union all
                    select user_id, (opened_at at time zone '%1$s')::date, sum(used_seconds)::bigint * ? from ai.voice_sessions
                    where plan = ? and opened_at >= ? and opened_at < ? group by 1, 2) x
                group by user_id, d having sum(t) >= ?""".formatted(zone), l.code(), from, to, quotas.voiceTokensPerSecond(),
                l.code(), from, to, l.tokensDay()));
        out.put("chat", users("""
                select user_id::text from ai.usage where plan = ? and ok and model is not null and task in ('cv.chat', 'career.chat')
                    and at >= ? and at < ? group by user_id, (at at time zone '%s')::date having count(*) >= ?""".formatted(zone),
                l.code(), from, to, l.chatPerDay()));
        out.put("match", users("""
                select user_id::text from ai.usage where plan = ? and ok and model is not null and task = 'offer.match'
                    and at >= ? and at < ? group by user_id, (at at time zone '%s')::date having count(*) >= ?""".formatted(zone),
                l.code(), from, to, l.matchesPerDay()));
        out.put("cv_analysis", users("""
                select user_id::text from ai.usage where plan = ? and ok and model is not null and task = 'cv.review'
                    and at >= ? and at < ? group by user_id having count(*) >= ?""", l.code(), from, to, l.cvAnalysesMonth()));
        out.put("cv_generation", users("""
                select user_id::text from ai.usage where plan = ? and ok and model is not null and task in ('cv.write', 'cv.offer')
                    and at >= ? and at < ? group by user_id having count(*) >= ?""", l.code(), from, to, l.cvGenerationsMonth()));
        out.put("voice", users("""
                select user_id::text from ai.voice_sessions where plan = ? and opened_at >= ? and opened_at < ?
                    group by user_id having sum(used_seconds) >= ?""", l.code(), from, to,
                l.voiceMinutesMonth() == null ? null : l.voiceMinutesMonth() * 60));
        Set<String> voiceDay = users("""
                select user_id::text from ai.voice_sessions where plan = ? and opened_at >= ? and opened_at < ?
                    group by user_id, (opened_at at time zone '%s')::date having sum(used_seconds) >= ?""".formatted(zone),
                l.code(), from, to, l.voiceMinutesDay() == null ? null : l.voiceMinutesDay() * 60);
        out.get("voice").addAll(voiceDay);
        out.put("interviews", users("""
                select i.user_id::text from ai.interviews i where i.completed_at >= ? and i.completed_at < ? and i.source <> 'exercise'
                    and coalesce((select up.plan from ai.user_plans up where up.user_id = i.user_id), 'free') = ?
                    group by i.user_id having count(*) >= ?""", from, to, l.code(), l.interviewsPerMonth()));
        return out;
    }

    /** The last parameter is the limit: null (no limit) gives nobody. */
    private Set<String> users(String sql, Object... params) {
        if (params[params.length - 1] == null) {
            return new HashSet<>();
        }
        return new HashSet<>(jdbc.sql(sql).params(params).query(String.class).list());
    }
}
