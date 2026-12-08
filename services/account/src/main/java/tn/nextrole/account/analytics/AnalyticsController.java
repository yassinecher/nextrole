package tn.nextrole.account.analytics;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.events.Outbox;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;

/**
 * §8 C. POST /api/account/analytics/hit: one page seen. Every visit is counted (user decision 2026-12-07: no banner); a
 * visitor without an account by a daily keyed hash, nothing kept in the browser.
 * GET /api/account/admin/analytics: unique visitors, active, new and returning accounts, sign-ins and top pages, per Tunis day.
 * Figures only: no e-mail, no name, no IP address is kept for this.
 */
@RestController
class AnalyticsController {

    /**
     * @param vid the random id the browser keeps after consent; absent without consent
     * @param wd  navigator.webdriver: an automated browser
     */
    record Hit(@Size(max = 300) String path, @Size(max = 500) String ref, @Size(max = 64) String vid, Boolean wd) {
    }

    record Day(String day, long visitors, long accounts, long anonymous, long pageViews, long logins, long newAccounts) {
    }

    record Page(String path, long views, long visitors) {
    }

    record Referrer(String host, long views) {
    }

    /**
     * @param uniqueVisitors distinct visitors of the period (an account once, a consented browser once)
     * @param activeAccounts accounts used in the period (admins aside)
     * @param returningAccounts active in the period, created before it
     */
    record Summary(String from, String to, String timeZone, int retentionDays, long uniqueVisitors, long uniqueAnonymous,
                   long activeAccounts, long newAccounts, long returningAccounts, long logins, long failedLogins, long dau, long wau,
                   long mau, List<Day> days, List<Page> topPages, List<Referrer> referrers) {
    }

    record SettingsBody(@Min(30) @Max(800) int retentionDays) {
    }

    private final Analytics analytics;
    private final JdbcClient jdbc;
    private final RateLimiter limits;
    private final Outbox outbox;

    /** The key of the daily visitor hash: a server secret, never stored with the visits. */
    private final String dailyKey;

    AnalyticsController(Analytics analytics, JdbcClient jdbc, RateLimiter limits, Outbox outbox,
                        tn.nextrole.account.AccountProperties properties) {
        this.dailyKey = properties.internalApiKey();
        this.analytics = analytics;
        this.jdbc = jdbc;
        this.limits = limits;
        this.outbox = outbox;
    }

    /** The site the page was served from (behind the gateway, the forwarded host), without the port. */
    private static String ownHost(HttpServletRequest request) {
        String host = request.getHeader("X-Forwarded-Host");
        if (host == null || host.isBlank()) {
            host = request.getHeader(HttpHeaders.HOST);
        }
        if (host == null) {
            return "";
        }
        host = host.split(",")[0].strip();
        int colon = host.lastIndexOf(':');
        return colon > 0 && !host.endsWith("]") ? host.substring(0, colon) : host;
    }

    @PostMapping("/api/account/analytics/hit")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void hit(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Hit body, HttpServletRequest request) {
        limits.check("hit:" + request.getRemoteAddr(), 1200, Duration.ofHours(1));
        UUID user = jwt == null ? null : UUID.fromString(jwt.getSubject());
        String agent = request.getHeader(HttpHeaders.USER_AGENT);
        analytics.hit(user, body.vid(), Analytics.daily(dailyKey, Analytics.today(), request.getRemoteAddr(), agent), body.path(),
                body.ref(), agent, body.wd(), ownHost(request));
    }

    @GetMapping("/api/account/admin/analytics")
    Summary summary(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
        LocalDate end = to == null ? Analytics.today() : to;
        LocalDate start = from == null ? end.minusDays(29) : from;
        if (start.isAfter(end) || start.plusDays(400).isBefore(end)) {
            throw ApiException.badRequest("bad_dates", "Choisissez une période de 400 jours au plus, dans l’ordre.");
        }
        LocalDate today = Analytics.today();
        // Accounts of people, not of the team: admins aside.
        String people = "(select id from accounts.users where role <> 'admin')";
        // [start 00:00, end+1 00:00) in Tunis time
        String inTunis = ">= ((cast(? as date))::timestamp at time zone 'Africa/Tunis') and %s < ((cast(? as date) + 1)::timestamp at time zone 'Africa/Tunis')";
        Object[] period = {start, end};
        long unique = count("select count(distinct visitor) from analytics.daily_visitors where day between ? and ?"
                + " and (user_id is null or user_id in " + people + ")", period);
        long anonymous = count("select count(distinct visitor) from analytics.daily_visitors where day between ? and ? and visitor like 'a:%'", period);
        long active = count("select count(distinct user_id) from analytics.daily_visitors where day between ? and ? and user_id in " + people, period);
        long created = count("select count(*) from accounts.users where role <> 'admin' and created_at " + inTunis.formatted("created_at"), period);
        long returning = count("""
                        select count(distinct v.user_id) from analytics.daily_visitors v join accounts.users u on u.id = v.user_id
                        where v.day between ? and ? and u.role <> 'admin' and u.created_at < (cast(? as date))::timestamp at time zone 'Africa/Tunis'""",
                start, end, start);
        long logins = count("select count(*) from audit.events e where e.action = 'account.login' and e.at " + inTunis.formatted("e.at"), period);
        long failed = count("select count(*) from audit.events e where e.action = 'account.login_failed' and e.at " + inTunis.formatted("e.at"), period);
        long dau = count("select count(distinct user_id) from analytics.daily_visitors where day = ? and user_id in " + people, today);
        long wau = count("select count(distinct user_id) from analytics.daily_visitors where day > ? and user_id in " + people, today.minusDays(7));
        long mau = count("select count(distinct user_id) from analytics.daily_visitors where day > ? and user_id in " + people, today.minusDays(30));
        List<Day> days = jdbc.sql("""
                        with d as (select generate_series(cast(? as date), cast(? as date), interval '1 day')::date as day)
                        select to_char(d.day, 'YYYY-MM-DD') as day,
                               (select count(*) from analytics.daily_visitors v where v.day = d.day
                                  and (v.user_id is null or v.user_id in (select id from accounts.users where role <> 'admin'))) as visitors,
                               (select count(*) from analytics.daily_visitors v where v.day = d.day
                                  and v.user_id in (select id from accounts.users where role <> 'admin')) as accounts,
                               (select count(*) from analytics.daily_visitors v where v.day = d.day and v.visitor like 'a:%') as anonymous,
                               (select count(*) from analytics.page_views p where p.day = d.day) as views,
                               (select count(*) from audit.events e where e.action = 'account.login'
                                  and (e.at at time zone 'Africa/Tunis')::date = d.day) as logins,
                               (select count(*) from accounts.users u where u.role <> 'admin'
                                  and (u.created_at at time zone 'Africa/Tunis')::date = d.day) as created
                        from d order by d.day""")
                .params(start, end)
                .query((rs, n) -> new Day(rs.getString("day"), rs.getLong("visitors"), rs.getLong("accounts"), rs.getLong("anonymous"),
                        rs.getLong("views"), rs.getLong("logins"), rs.getLong("created")))
                .list();
        List<Page> pages = jdbc.sql("""
                        select path, count(*) as views, count(distinct visitor) as visitors from analytics.page_views
                        where day between ? and ? group by path order by visitors desc, views desc limit 20""")
                .params(start, end)
                .query((rs, n) -> new Page(rs.getString("path"), rs.getLong("views"), rs.getLong("visitors")))
                .list();
        List<Referrer> referrers = jdbc.sql("""
                        select referrer_host, count(*) as views from analytics.page_views
                        where day between ? and ? and referrer_host is not null group by 1 order by 2 desc limit 10""")
                .params(start, end)
                .query((rs, n) -> new Referrer(rs.getString(1), rs.getLong(2)))
                .list();
        int retention = jdbc.sql("select retention_days from analytics.settings").query(Integer.class).single();
        return new Summary(start.toString(), end.toString(), Analytics.ZONE.getId(), retention, unique, anonymous, active, created,
                returning, logins, failed, dau, wau, mau, days, pages, referrers);
    }

    @PutMapping("/api/account/admin/analytics/settings")
    @Transactional
    Map<String, Integer> settings(@Valid @RequestBody SettingsBody body) {
        jdbc.sql("update analytics.settings set retention_days = ?, updated_at = now()").param(body.retentionDays()).update();
        outbox.audit("analytics.settings_updated", "analytics_settings", null, Map.of("retentionDays", body.retentionDays()));
        return Map.of("retentionDays", body.retentionDays());
    }

    private long count(String sql, Object... params) {
        return jdbc.sql(sql).params(params).query(Long.class).single();
    }
}
