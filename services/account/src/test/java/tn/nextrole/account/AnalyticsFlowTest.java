package tn.nextrole.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/** §8 C: unique visitors by account or consented browser id, once a day; refreshes, bots and refusals add nothing. */
class AnalyticsFlowTest extends AccountIntegrationTest {

    private static final String BROWSER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    tn.nextrole.platform.db.Rls rls;

    private long count(String sql, Object... args) {
        return rls.asSystem(() -> jdbc.queryForObject(sql, Long.class, args));
    }

    private HttpResponse<String> hit(String path, String vid, String userAgent, String... auth) {
        String body = vid == null ? json("path", path, "ref", "https://www.google.com/search?q=x")
                : json("path", path, "ref", "https://www.google.com/search?q=x", "vid", vid);
        String[] headers = new String[2 + auth.length];
        headers[0] = "User-Agent";
        headers[1] = userAgent;
        System.arraycopy(auth, 0, headers, 2, auth.length);
        return post("/api/account/analytics/hit", body, headers);
    }

    private JsonNode summary(String admin) {
        HttpResponse<String> response = get("/api/account/admin/analytics", "Authorization", "Bearer " + admin);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return read(response);
    }

    private long views(String path) {
        return count("select count(*) from analytics.page_views where path = ?", path);
    }

    @Test
    void visitorsCountOnceWithConsentAndBotsNever() {
        String admin = tokenFor(login(ADMIN_EMAIL, ADMIN_PASSWORD), "account");
        JsonNode before = summary(admin);
        String vid = UUID.randomUUID().toString();
        String page = "/emplois/" + UUID.randomUUID();

        // No banner: a visitor without account nor browser id is counted by a daily hash; the address is not kept.
        assertThat(hit("/offres-test-sans", null, BROWSER).statusCode()).isEqualTo(204);
        assertThat(views("/offres-test-sans")).isEqualTo(1);
        assertThat(count("select count(*) from analytics.page_views where visitor like 'a:d%' and path = '/offres-test-sans'")).isEqualTo(1);
        assertThat(count("select count(*) from analytics.page_views where visitor like '%127.0.0.1%'")).isZero();
        hit("/offres-test-sans", null, BROWSER);
        assertThat(views("/offres-test-sans")).as("a refresh is the same view").isEqualTo(1);
        // Bots, automated browsers and plain HTTP clients: nothing either.
        assertThat(hit("/offres-test-bot", vid, "Mozilla/5.0 (compatible; Googlebot/2.1)").statusCode()).isEqualTo(204);
        assertThat(post("/api/account/analytics/hit", json("path", "/offres-test-bot", "vid", vid) .replace("}", ",\"wd\":true}"),
                "User-Agent", BROWSER).statusCode()).isEqualTo(204);
        assertThat(views("/offres-test-bot")).isZero();

        // With consent: a refresh is the same view, ids are taken out of the path, the referrer keeps only its host.
        hit(page, vid, BROWSER);
        hit(page + "?tab=2#top", vid, BROWSER);
        hit("/accueil", vid, BROWSER);
        assertThat(views("/emplois/:id")).isEqualTo(1);
        assertThat(count("select count(*) from analytics.daily_visitors where visitor like 'a:%' and first_path = '/emplois/:id'"))
                .isEqualTo(1);
        assertThat(rls.asSystem(() -> jdbc.queryForList("select referrer_host from analytics.page_views where path = '/emplois/:id'", String.class)))
                .containsExactly("google.com");
        assertThat(count("select count(*) from analytics.page_views where visitor like ?", "%" + vid + "%"))
                .as("only a hash of the browser id is kept").isZero();

        JsonNode after = summary(admin);
        assertThat(after.get("timeZone").asString()).isEqualTo("Africa/Tunis");
        // The daily visitor and the browser id: two anonymous visitors
        assertThat(after.get("uniqueVisitors").asLong() - before.get("uniqueVisitors").asLong()).isEqualTo(2);
        assertThat(after.get("uniqueAnonymous").asLong() - before.get("uniqueAnonymous").asLong()).isEqualTo(2);

        // The same person signs in: still one visitor, now counted as an account (new, active).
        String session = register("visite-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test", "un-mot-de-passe-long");
        String token = tokenFor(session, "account");
        hit("/app", vid, BROWSER, "Authorization", "Bearer " + token);
        JsonNode signedIn = summary(admin);
        assertThat(signedIn.get("uniqueVisitors").asLong() - before.get("uniqueVisitors").asLong()).isEqualTo(2);
        assertThat(signedIn.get("uniqueAnonymous").asLong() - before.get("uniqueAnonymous").asLong()).isEqualTo(1);
        assertThat(signedIn.get("activeAccounts").asLong() - before.get("activeAccounts").asLong()).isEqualTo(1);
        assertThat(signedIn.get("newAccounts").asLong() - before.get("newAccounts").asLong()).isEqualTo(1);
        assertThat(signedIn.get("logins").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(signedIn.get("topPages").toString()).contains("/emplois/:id").doesNotContain(vid);
        assertThat(signedIn.get("days").size()).isEqualTo(30);

        // Only an admin reads it; the retention is theirs to set, within bounds.
        assertThat(get("/api/account/admin/analytics", "Authorization", "Bearer " + token).statusCode()).isEqualTo(403);
        assertThat(put("/api/account/admin/analytics/settings", "{\"retentionDays\":5}", "Authorization", "Bearer " + admin)
                .statusCode()).isEqualTo(400);
        assertThat(put("/api/account/admin/analytics/settings", "{\"retentionDays\":180}", "Authorization", "Bearer " + admin)
                .statusCode()).isEqualTo(200);
        assertThat(summary(admin).get("retentionDays").asInt()).isEqualTo(180);
        assertThat(get("/api/account/admin/analytics?from=2026-12-07&to=2026-01-01", "Authorization", "Bearer " + admin)
                .statusCode()).isEqualTo(400);

        // A closed account leaves no visit behind.
        String id = claims(token).get("sub").asString();
        assertThat(post("/api/account/me/close", json("confirm", "FERMER", "password", "un-mot-de-passe-long"),
                "Authorization", "Bearer " + token).statusCode()).isEqualTo(204);
        assertThat(count("select count(*) from analytics.daily_visitors where visitor = ?", "u:" + id))
                .isZero();
    }
}
