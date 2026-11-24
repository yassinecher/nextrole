package tn.nextrole.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** « Continuer avec Google, GitHub ou Microsoft », against the local provider stub. */
class OAuthFlowTest extends AccountIntegrationTest {

    record Started(String cookie, Map<String, String> query, String location) {
    }

    @Test
    void theProvidersAreListedInOrder() {
        HttpResponse<String> answer = get("/api/account/oauth/providers");
        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(read(answer).toString()).isEqualTo(
                "[{\"id\":\"google\",\"label\":\"Google\"},{\"id\":\"microsoft\",\"label\":\"Microsoft (Outlook)\"},"
                        + "{\"id\":\"github\",\"label\":\"GitHub\"}]");
        assertThat(get("/api/account/oauth/twitter/start").headers().firstValue("Location").orElseThrow())
                .isEqualTo("http://app.nextrole.test/connexion?erreur=oauth_unknown");
    }

    @Test
    void aNewGooglePersonGetsACandidateAccountWithoutPassword() throws Exception {
        Started start = start("google");
        assertThat(start.location()).startsWith(OAUTH.baseUrl() + "/authorize/google?");
        assertThat(start.query()).containsEntry("client_id", "google-client")
                .containsEntry("redirect_uri", "http://app.nextrole.test/api/account/oauth/google/callback")
                .containsEntry("code_challenge_method", "S256")
                .containsEntry("prompt", "select_account");

        OAUTH.users.put("g-new", "{\"sub\":\"g-1\",\"email\":\"Yosra@Example.test\",\"email_verified\":true,\"name\":\"Yosra\"}");
        HttpResponse<String> back = callback("google", "g-new", start.query().get("state"), start.cookie());
        assertThat(back.statusCode()).isEqualTo(302);
        assertThat(back.headers().firstValue("Location").orElseThrow()).isEqualTo("http://app.nextrole.test/app/premiers-pas");
        assertThat(setCookie(back, "nr_oauth").orElseThrow()).contains("Max-Age=0");

        Map<String, String> form = OAUTH.tokenForms.get("g-new");
        assertThat(form).containsEntry("client_secret", "google-secret").containsEntry("grant_type", "authorization_code");
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(form.get("code_verifier").getBytes(StandardCharsets.US_ASCII)));
        assertThat(challenge).as("PKCE").isEqualTo(start.query().get("code_challenge"));

        String session = sessionCookie(back).orElseThrow();
        String bearer = "Bearer " + tokenFor(session, "account");
        var me = read(get("/api/account/me", "Authorization", bearer));
        assertThat(me.get("email").asString()).isEqualTo("yosra@example.test");
        assertThat(me.get("role").asString()).isEqualTo("candidate");
        assertThat(me.get("hasPassword").asBoolean()).isFalse();
        HttpResponse<String> password = post("/api/account/me/password", json("current", "rien-du-tout-ici", "next", "un-nouveau-mot-de-passe"),
                "Authorization", bearer);
        assertThat(read(password).get("error").asString()).isEqualTo("no_password");

        // The same person again: the same account, sent to the sign-in page (then to their home).
        Started again = start("google");
        OAUTH.users.put("g-again", "{\"sub\":\"g-1\",\"email\":\"yosra@example.test\",\"email_verified\":true,\"name\":\"Yosra\"}");
        HttpResponse<String> second = callback("google", "g-again", again.query().get("state"), again.cookie());
        assertThat(second.headers().firstValue("Location").orElseThrow()).isEqualTo("http://app.nextrole.test/connexion");
        assertThat(claims(tokenFor(sessionCookie(second).orElseThrow(), "account")).get("sub").asString())
                .isEqualTo(me.get("id").asString());
    }

    @Test
    void aWrongStateOrACancelOpensNothing() {
        Started start = start("google");
        OAUTH.users.put("g-state", "{\"sub\":\"g-2\",\"email\":\"x@example.test\",\"email_verified\":true}");
        HttpResponse<String> wrong = callback("google", "g-state", "another-state-another-state", start.cookie());
        assertThat(wrong.headers().firstValue("Location").orElseThrow()).isEqualTo("http://app.nextrole.test/connexion?erreur=oauth_state");
        assertThat(sessionCookie(wrong)).isEmpty();
        assertThat(OAUTH.tokenForms).doesNotContainKey("g-state");

        HttpResponse<String> noCookie = callback("google", "g-state", start.query().get("state"), null);
        assertThat(noCookie.headers().firstValue("Location").orElseThrow()).endsWith("erreur=oauth_state");

        HttpResponse<String> cancelled = get("/api/account/oauth/google/callback?error=access_denied&state=" + start.query().get("state"),
                "Cookie", "nr_oauth=" + start.cookie());
        assertThat(cancelled.headers().firstValue("Location").orElseThrow()).endsWith("erreur=oauth_cancelled");
    }

    @Test
    void aVerifiedGitHubEmailLinksTheExistingAccountButMicrosoftNever() {
        String existing = register("rim@example.test", "un-mot-de-passe-long");
        String id = claims(tokenFor(existing, "account")).get("sub").asString();

        Started github = start("github");
        assertThat(github.query()).doesNotContainKey("prompt");
        OAUTH.users.put("gh-1", "{\"id\":4242,\"login\":\"rim-dev\",\"name\":null}");
        OAUTH.emails.put("gh-1", "[{\"email\":\"old@example.test\",\"primary\":false,\"verified\":true},"
                + "{\"email\":\"rim@example.test\",\"primary\":true,\"verified\":true}]");
        HttpResponse<String> linked = callback("github", "gh-1", github.query().get("state"), github.cookie());
        assertThat(linked.headers().firstValue("Location").orElseThrow()).isEqualTo("http://app.nextrole.test/connexion");
        assertThat(claims(tokenFor(sessionCookie(linked).orElseThrow(), "account")).get("sub").asString()).isEqualTo(id);
        // The password still works.
        login("rim@example.test", "un-mot-de-passe-long");

        Started microsoft = start("microsoft");
        OAUTH.users.put("ms-1", "{\"sub\":\"ms-1\",\"email\":\"rim@example.test\",\"name\":\"Rim\"}");
        HttpResponse<String> refused = callback("microsoft", "ms-1", microsoft.query().get("state"), microsoft.cookie());
        assertThat(refused.headers().firstValue("Location").orElseThrow()).endsWith("erreur=oauth_email_taken");
        assertThat(sessionCookie(refused)).isEmpty();

        Started unverified = start("google");
        OAUTH.users.put("g-unverified", "{\"sub\":\"g-3\",\"email\":\"rim@example.test\",\"email_verified\":false}");
        HttpResponse<String> notLinked = callback("google", "g-unverified", unverified.query().get("state"), unverified.cookie());
        assertThat(notLinked.headers().firstValue("Location").orElseThrow()).endsWith("erreur=oauth_email_taken");
    }

    private Started start(String provider) {
        HttpResponse<String> answer = get("/api/account/oauth/" + provider + "/start");
        assertThat(answer.statusCode()).isEqualTo(302);
        String cookie = setCookie(answer, "nr_oauth").orElseThrow();
        assertThat(cookie).contains("HttpOnly").contains("SameSite=Lax").contains("Path=/api/account/oauth");
        String value = cookie.substring("nr_oauth=".length(), cookie.indexOf(';'));
        String location = answer.headers().firstValue("Location").orElseThrow();
        Map<String, String> query = new LinkedHashMap<>();
        for (String pair : URI.create(location).getRawQuery().split("&")) {
            String[] kv = pair.split("=", 2);
            query.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        return new Started(value, query, location);
    }

    private HttpResponse<String> callback(String provider, String code, String state, String cookie) {
        String path = "/api/account/oauth/" + provider + "/callback?code=" + code + "&state=" + state;
        return cookie == null ? get(path) : get(path, "Cookie", "nr_oauth=" + cookie);
    }
}
