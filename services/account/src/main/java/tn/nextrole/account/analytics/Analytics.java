package tn.nextrole.account.analytics;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tn.nextrole.platform.db.Rls;

/**
 * §8 C: unique visitors and account activity, counted once per Tunis day.
 * <ul>
 *   <li>a signed-in person: by account id, each time the gateway checks their session (no cookie of ours);</li>
 *   <li>a visitor without an account: only with consent, by the SHA-256 of a random id their browser keeps;</li>
 *   <li>a refresh, a second tab or a second page the same day: the same visitor; the same page within 30 minutes: one view;</li>
 *   <li>bots and automated browsers: never stored.</li>
 * </ul>
 */
@Service
public class Analytics {

    public static final ZoneId ZONE = ZoneId.of("Africa/Tunis");

    /** Crawlers, link previews, monitors, headless and automated browsers. */
    static final Pattern BOT = Pattern.compile(
            "(?i)bot|crawl|spider|slurp|bingpreview|facebookexternalhit|embedly|quora link preview|whatsapp|telegram|discord"
                    + "|preview|headless|phantomjs|puppeteer|playwright|selenium|webdriver|lighthouse|pagespeed|gtmetrix|pingdom"
                    + "|uptime|monitor|curl/|wget/|python-|java/|java-http-client|okhttp|go-http-client|httpclient|axios|node-fetch|scrapy|feedfetcher");
    private static final Pattern UUID_SEGMENT = Pattern.compile("/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern NUMBER_SEGMENT = Pattern.compile("/\\d+(?=/|$)");
    private static final Pattern BROWSER_ID = Pattern.compile("[0-9a-fA-F-]{16,64}");

    private static final Logger log = LoggerFactory.getLogger(Analytics.class);

    private final JdbcClient jdbc;
    private final Rls rls;
    /** Accounts already counted today: no write for each session check. */
    private final Map<String, Boolean> seenToday = new ConcurrentHashMap<>();
    private volatile LocalDate seenDay = LocalDate.now(ZONE);

    Analytics(JdbcClient jdbc, Rls rls) {
        this.jdbc = jdbc;
        this.rls = rls;
    }

    public static LocalDate today() {
        return LocalDate.now(ZONE);
    }

    /** An account was used today (its session was checked). */
    public void accountActive(UUID userId) {
        LocalDate day = today();
        if (!day.equals(seenDay)) {
            seenToday.clear();
            seenDay = day;
        }
        if (seenToday.putIfAbsent(userId.toString(), Boolean.TRUE) != null) {
            return;
        }
        try {
            rls.asSystem(() -> jdbc.sql("""
                            insert into analytics.daily_visitors (day, visitor, user_id) values (?, ?, ?)
                            on conflict (day, visitor) do nothing""")
                    .params(day, "u:" + userId, userId)
                    .update());
        } catch (RuntimeException e) {
            seenToday.remove(userId.toString());
            log.warn("Could not count an active account: {}", e.getClass().getSimpleName());
        }
    }

    public static boolean isBot(String userAgent, Boolean automated) {
        return Boolean.TRUE.equals(automated) || userAgent == null || userAgent.isBlank() || userAgent.length() > 512
                || BOT.matcher(userAgent).find();
    }

    /** « /app/offres/3f2a…/postuler?x=1#top » → « /app/offres/:id/postuler ». Null when it is not a path of the site. */
    static String path(String raw) {
        if (raw == null || !raw.startsWith("/") || raw.startsWith("//")) {
            return null;
        }
        String p = raw;
        int cut = p.indexOf('?');
        if (cut >= 0) {
            p = p.substring(0, cut);
        }
        cut = p.indexOf('#');
        if (cut >= 0) {
            p = p.substring(0, cut);
        }
        p = UUID_SEGMENT.matcher(p).replaceAll("/:id");
        p = NUMBER_SEGMENT.matcher(p).replaceAll("/:n");
        if (p.length() > 1 && p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        return p.length() > 200 ? p.substring(0, 200) : p;
    }

    /** The host of the page the visitor came from, when it is another site. */
    static String referrerHost(String referrer, String ownHost) {
        if (referrer == null || referrer.isBlank()) {
            return null;
        }
        try {
            String host = URI.create(referrer.strip()).getHost();
            if (host == null || host.equalsIgnoreCase(ownHost)) {
                return null;
            }
            host = host.toLowerCase().replaceFirst("^www\\.", "");
            return host.length() > 120 ? host.substring(0, 120) : host;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static String anonymous(String browserId) {
        if (browserId == null || !BROWSER_ID.matcher(browserId).matches()) {
            return null;
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(browserId.toLowerCase().getBytes(StandardCharsets.US_ASCII));
            return "a:" + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A visitor without an account and without a browser id: a keyed hash of the day, the address and the browser name.
     * Nothing is kept in the browser and the hash changes every day, so a visitor cannot be followed from one day to the
     * next; the address itself is never stored. The key is a server secret: the hash cannot be recomputed from outside.
     */
    public static String daily(String key, LocalDate day, String ip, String userAgent) {
        if (ip == null || ip.isBlank() || key == null || key.isBlank()) {
            return null;
        }
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal((day + "|" + ip.strip() + "|" + (userAgent == null ? "" : userAgent)).getBytes(StandardCharsets.UTF_8));
            return "a:d" + HexFormat.of().formatHex(hash).substring(0, 63);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public enum Outcome { COUNTED, SAME_PAGE, NO_CONSENT, BOT, NOT_A_PAGE }

    /**
     * A page seen in the browser. userId: the account, when signed in. browserId: the consented random id, or null.
     * A visitor who signs in the same day is one visitor: their anonymous day becomes the account's.
     */
    public Outcome hit(UUID userId, String browserId, String rawPath, String referrer, String userAgent, Boolean automated,
                       String ownHost) {
        return hit(userId, browserId, null, rawPath, referrer, userAgent, automated, ownHost);
    }

    /** dailyId: {@link #daily}, for a visitor without account nor browser id (every visit is counted, nothing is kept in the browser). */
    public Outcome hit(UUID userId, String browserId, String dailyId, String rawPath, String referrer, String userAgent, Boolean automated,
                       String ownHost) {
        if (isBot(userAgent, automated)) {
            return Outcome.BOT;
        }
        String path = path(rawPath);
        if (path == null) {
            return Outcome.NOT_A_PAGE;
        }
        String fromBrowser = anonymous(browserId);
        String anon = fromBrowser != null ? fromBrowser : dailyId;
        if (userId == null && anon == null) {
            return Outcome.NO_CONSENT;
        }
        LocalDate day = today();
        String visitor = userId != null ? "u:" + userId : anon;
        String ref = referrerHost(referrer, ownHost);
        return rls.asSystem(() -> {
            if (userId != null && anon != null) {
                // The same person before signing in: their pages of today move to the account.
                jdbc.sql("update analytics.page_views set visitor = ? where visitor = ? and day = ?").params(visitor, anon, day).update();
                jdbc.sql("delete from analytics.daily_visitors where visitor = ? and day = ?").params(anon, day).update();
            }
            jdbc.sql("""
                            insert into analytics.daily_visitors (day, visitor, user_id, first_path) values (?, ?, ?, ?)
                            on conflict (day, visitor) do update set first_path = coalesce(analytics.daily_visitors.first_path, excluded.first_path)""")
                    .params(day, visitor, userId, path)
                    .update();
            boolean recent = jdbc.sql("""
                            select exists (select 1 from analytics.page_views
                                           where visitor = ? and path = ? and at > now() - interval '30 minutes')""")
                    .params(visitor, path).query(Boolean.class).single();
            if (recent) {
                return Outcome.SAME_PAGE;
            }
            jdbc.sql("insert into analytics.page_views (day, visitor, path, referrer_host) values (?, ?, ?, ?)")
                    .params(day, visitor, path, ref).update();
            return Outcome.COUNTED;
        });
    }

    /** What the visitor allowed is forgotten after the retention: page views and anonymous days go. */
    @Scheduled(cron = "0 17 3 * * *", zone = "Africa/Tunis")
    public void purge() {
        rls.asSystem(() -> {
            int days = jdbc.sql("select retention_days from analytics.settings").query(Integer.class).single();
            LocalDate before = today().minusDays(days);
            int views = jdbc.sql("delete from analytics.page_views where day < ?").param(before).update();
            int anonymous = jdbc.sql("delete from analytics.daily_visitors where day < ? and visitor like 'a:%'").param(before).update();
            if (views + anonymous > 0) {
                log.info("Analytics: {} page views and {} anonymous days older than {} days deleted", views, anonymous, days);
            }
            return null;
        });
    }

    /** A deleted account leaves no visit behind. */
    public void forget(UUID userId) {
        rls.asSystem(() -> {
            jdbc.sql("delete from analytics.page_views where visitor = ?").param("u:" + userId).update();
            jdbc.sql("delete from analytics.daily_visitors where visitor = ?").param("u:" + userId).update();
            return null;
        });
        seenToday.remove(userId.toString());
    }
}
