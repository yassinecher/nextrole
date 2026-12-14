package tn.nextrole.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tn.nextrole.account.GmailStub.Answer;
import tn.nextrole.account.GmailStub.Person;
import tn.nextrole.platform.db.Rls;

/** « Connecter Gmail » and the mails that leave through it, against a local stub of Google. */
class GmailFlowTest extends AccountIntegrationTest {

    /** What the gateway lets through for nr_oauth (EdgeFilter). */
    private static final String GATEWAY_COOKIE = "[a-z]{1,12}\\.[A-Za-z0-9_-]{20,64}\\.[A-Za-z0-9_-]{20,64}";
    private static final String PAGE = "http://app.nextrole.test/app/candidatures/auto?gmail=";
    private static final String PASSWORD = random();

    record Someone(UUID id, String bearer) {
    }

    record Started(String cookie, Map<String, String> query) {
    }

    @Autowired
    JdbcClient jdbc;
    @Autowired
    Rls rls;

    @BeforeEach
    void nothingPlanned() {
        GMAIL.answers.clear();
    }

    @Test
    void connectingAsksForSendingOnlyAndKeepsTheTokenSealed() throws Exception {
        Someone p = someone("gmail-connect@example.test", "10.91.0.1");
        assertThat(status(p).get("connected").asBoolean()).isFalse();
        assertThat(get("/api/account/gmail").statusCode()).isEqualTo(401);

        Started start = start(p);
        assertThat(start.query()).containsEntry("client_id", "google-client")
                .containsEntry("redirect_uri", "http://app.nextrole.test/api/account/oauth/google/callback")
                .containsEntry("scope", "openid email " + GmailStub.SEND)
                .containsEntry("access_type", "offline").containsEntry("prompt", "consent")
                .containsEntry("code_challenge_method", "S256");
        assertThat(start.cookie()).as("the gateway lets it through").matches(GATEWAY_COOKIE).startsWith("gmail.");

        GMAIL.codes.put("ok-1", Person.of("Amira.Test@gmail.test"));
        HttpResponse<String> back = callback("ok-1", start.query().get("state"), start.cookie(), p.bearer());
        assertThat(location(back)).isEqualTo(PAGE + "ok");
        assertThat(setCookie(back, "nr_oauth").orElseThrow()).contains("Max-Age=0");
        assertThat(sessionCookie(back)).as("the session stays as it was").isEmpty();
        Map<String, String> form = GMAIL.forms.get("ok-1");
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(form.get("code_verifier").getBytes(StandardCharsets.US_ASCII)));
        assertThat(challenge).as("PKCE").isEqualTo(start.query().get("code_challenge"));

        var status = status(p);
        assertThat(status.get("connected").asBoolean()).isTrue();
        assertThat(status.get("broken").asBoolean()).isFalse();
        assertThat(status.get("email").asString()).isEqualTo("amira.test@gmail.test");
        assertThat(status.toString()).doesNotContain("refresh-");
        byte[] kept = rls.asSystem(() -> jdbc.sql("select refresh_token from mail.gmail_links where user_id = ?").param(p.id())
                .query((rs, n) -> rs.getBytes(1)).single());
        assertThat(new String(kept, StandardCharsets.ISO_8859_1)).as("sealed in the database").doesNotContain("refresh-ok-1");

        // « M’envoyer un test »: from the Gmail to itself
        int before = GMAIL.sent.size();
        assertThat(post("/api/account/gmail/test", "{}", "Authorization", p.bearer()).statusCode()).isEqualTo(200);
        assertThat(GMAIL.sent).hasSize(before + 1);
        GmailStub.Sent mail = GMAIL.sent.getLast();
        assertThat(mail.bearer()).isEqualTo("access-ok-1");
        assertThat(mail.header("To")).isEqualTo("amira.test@gmail.test");
        assertThat(mail.header("From")).isEqualTo("\"Test\" <amira.test@gmail.test>");
        assertThat(mail.text()).contains("votre Gmail est bien connecté");
        assertThat(status(p).get("sentToday").asInt()).isEqualTo(1);
    }

    @Test
    void theConnectionGoesOnlyToThePersonWhoAskedForIt() {
        Someone a = someone("gmail-a@example.test", "10.91.0.2");
        Someone b = someone("gmail-b@example.test", "10.91.0.2");
        GMAIL.codes.put("steal", Person.of("victim@gmail.test"));

        Started start = start(a);
        String state = start.query().get("state");
        assertThat(location(callback("steal", state, start.cookie(), b.bearer()))).as("another account").isEqualTo(PAGE + "gmail_state");
        assertThat(location(callback("steal", "x".repeat(43), start.cookie(), a.bearer()))).as("another state").isEqualTo(PAGE + "gmail_state");
        assertThat(location(callback("steal", state, start.cookie(), null))).as("signed out").isEqualTo(PAGE + "gmail_signed_out");
        assertThat(GMAIL.forms).as("Google is not asked").doesNotContainKey("steal");

        HttpResponse<String> cancelled = get("/api/account/oauth/google/callback?error=access_denied&state=" + state,
                "Cookie", "nr_oauth=" + start.cookie(), "Authorization", a.bearer());
        assertThat(location(cancelled)).isEqualTo(PAGE + "gmail_cancelled");

        // The box unticked on Google's page, no refresh token, an address Google has not verified
        GMAIL.codes.put("no-scope", new Person("a@gmail.test", true, "openid email", true, 3600));
        GMAIL.codes.put("no-refresh", new Person("a@gmail.test", true, "openid email " + GmailStub.SEND, false, 3600));
        GMAIL.codes.put("not-verified", new Person("a@gmail.test", false, "openid email " + GmailStub.SEND, true, 3600));
        assertThat(location(callback("no-scope", state, start.cookie(), a.bearer()))).isEqualTo(PAGE + "gmail_scope");
        assertThat(location(callback("no-refresh", state, start.cookie(), a.bearer()))).isEqualTo(PAGE + "gmail_failed");
        assertThat(location(callback("not-verified", state, start.cookie(), a.bearer()))).isEqualTo(PAGE + "gmail_failed");
        for (Someone p : List.of(a, b)) {
            assertThat(status(p).get("connected").asBoolean()).isFalse();
        }
        assertThat(read(post("/api/account/gmail/test", "{}", "Authorization", a.bearer())).get("error").asString())
                .isEqualTo("gmail_not_connected");
    }

    @Test
    void careerSendsAnApplicationWithTheCvAndTheDayHasALimit() {
        Someone p = connected("gmail-send@example.test", "10.91.0.3", "send-1", 3600);
        assertThat(post("/internal/gmail/send", application(p, "x@example.com", null)).statusCode()).as("no key").isEqualTo(403);
        assertThat(post("/internal/gmail/status", json("userId", p.id().toString()), "X-Internal-Key", "wrong").statusCode()).isEqualTo(403);

        byte[] pdf = "%PDF-1.7 a CV".getBytes(StandardCharsets.US_ASCII);
        HttpResponse<String> sent = internal("/internal/gmail/send", application(p, "recrutement@example.com", pdf));
        assertThat(sent.statusCode()).as(sent.body()).isEqualTo(200);
        assertThat(read(sent).get("id").asString()).startsWith("gmail-");
        GmailStub.Sent mail = GMAIL.sent.getLast();
        assertThat(mail.header("To")).isEqualTo("recrutement@example.com");
        assertThat(mail.header("Subject")).startsWith("=?UTF-8?B?");
        assertThat(mail.text()).isEqualTo("Madame, Monsieur,\r\n\r\nVoici ma candidature.");
        assertThat(mail.message()).contains("Content-Type: application/pdf; name=\"CV - Amira.pdf\"",
                Base64.getEncoder().encodeToString(pdf), "Content-Type: application/pdf; name=\"Lettre - Amira.pdf\"",
                Base64.getEncoder().encodeToString("%PDF-1.7 a letter".getBytes(StandardCharsets.US_ASCII)));

        var status = read(internal("/internal/gmail/status", json("userId", p.id().toString())));
        assertThat(status.get("connected").asBoolean()).isTrue();
        assertThat(status.get("sentToday").asInt()).isEqualTo(1);
        assertThat(status.has("email")).as("career does not need the address").isFalse();

        // Bad requests leave nothing
        int before = GMAIL.sent.size();
        assertThat(code(internal("/internal/gmail/send", application(p, "not an address", pdf)))).isEqualTo("bad_address");
        assertThat(code(internal("/internal/gmail/send", application(p, "a@example.com, b@example.com", pdf)))).isEqualTo("bad_address");
        assertThat(code(internal("/internal/gmail/send", application(p, "rh@example.com", new byte[3 * 1024 * 1024 + 1])))).isEqualTo("bad_attachment");
        assertThat(GMAIL.sent).hasSize(before);

        // daily-limit is 4 in the tests
        for (int i = 0; i < 3; i++) {
            assertThat(internal("/internal/gmail/send", application(p, "rh" + i + "@example.com", pdf)).statusCode()).isEqualTo(200);
        }
        HttpResponse<String> full = internal("/internal/gmail/send", application(p, "rh9@example.com", pdf));
        assertThat(full.statusCode()).isEqualTo(429);
        assertThat(code(full)).isEqualTo("gmail_daily_limit");
        assertThat(GMAIL.sent).hasSize(before + 3);
    }

    @Test
    void aClosedAccessStopsTheMailsAndTellsThePerson() {
        Someone p = connected("gmail-closed@example.test", "10.91.0.4", "closed-1", 60);
        assertThat(internal("/internal/tokens/background", background(p)).statusCode()).isEqualTo(200);

        GMAIL.closed.add("refresh-closed-1");
        HttpResponse<String> refused = internal("/internal/gmail/send", application(p, "rh@example.com", null));
        assertThat(refused.statusCode()).isEqualTo(409);
        assertThat(code(refused)).isEqualTo("gmail_reconnect");
        assertThat(GMAIL.forms.get("refresh-closed-1")).containsEntry("grant_type", "refresh_token").containsEntry("client_secret", "google-secret");
        assertThat(status(p).get("broken").asBoolean()).isTrue();
        assertThat(get("/api/account/notifications", "Authorization", p.bearer()).body()).contains("gmail_reconnect", "/app/candidatures/auto");
        assertThat(code(internal("/internal/tokens/background", background(p)))).isEqualTo("gmail_not_connected");
        assertThat(code(internal("/internal/gmail/send", application(p, "rh@example.com", null)))).isEqualTo("gmail_reconnect");

        // Connecting again repairs it
        connect(p, "closed-2", 3600);
        assertThat(status(p).get("broken").asBoolean()).isFalse();
        assertThat(internal("/internal/gmail/send", application(p, "rh@example.com", null)).statusCode()).isEqualTo(200);
        assertThat(GMAIL.sent.getLast().bearer()).isEqualTo("access-closed-2");
    }

    @Test
    void gmailsRefusalsKeepTheirMeaning() {
        Someone p = connected("gmail-errors@example.test", "10.91.0.5", "err-1", 3600);
        GMAIL.answers.add(new Answer(403, "{\"error\":{\"code\":403,\"errors\":[{\"reason\":\"rateLimitExceeded\"}]}}"));
        assertRefused(p, 429, "gmail_google_limit");
        GMAIL.answers.add(new Answer(400, "{\"error\":{\"code\":400,\"errors\":[{\"reason\":\"invalidArgument\"}]}}"));
        assertRefused(p, 400, "gmail_rejected");
        GMAIL.answers.add(new Answer(500, "{}"));
        assertRefused(p, 503, "gmail_unavailable");
        // The Gmail API not turned on in nextrole's Google project: nothing the person could repair
        GMAIL.answers.add(new Answer(403, "{\"error\":{\"code\":403,\"errors\":[{\"domain\":\"usageLimits\",\"reason\":\"accessNotConfigured\"}]}}"));
        assertRefused(p, 503, "gmail_not_open");
        assertThat(status(p).get("broken").asBoolean()).as("none of these closes the link").isFalse();

        // An access token Google has already forgotten: a new one, and the mail leaves once
        int before = GMAIL.sent.size();
        GMAIL.answers.add(new Answer(401, "{\"error\":{\"code\":401,\"status\":\"UNAUTHENTICATED\"}}"));
        assertThat(internal("/internal/gmail/send", application(p, "rh@example.com", null)).statusCode()).isEqualTo(200);
        assertThat(GMAIL.sent).hasSize(before + 1);
        assertThat(GMAIL.sent.getLast().bearer()).isNotEqualTo("access-err-1").startsWith("access-");

        // The permission itself is gone
        GMAIL.answers.add(new Answer(403, "{\"error\":{\"code\":403,\"errors\":[{\"reason\":\"insufficientPermissions\"}]}}"));
        assertRefused(p, 409, "gmail_reconnect");
        assertThat(status(p).get("broken").asBoolean()).isTrue();
    }

    @Test
    void theBackgroundTokenIsForTheAiOnlyAndOnlyWithAWorkingGmail() {
        Someone p = someone("gmail-token@example.test", "10.91.0.6");
        assertThat(post("/internal/tokens/background", background(p)).statusCode()).as("no key").isEqualTo(403);
        assertThat(code(internal("/internal/tokens/background", background(p)))).isEqualTo("gmail_not_connected");
        connect(p, "token-1", 3600);
        var token = read(internal("/internal/tokens/background", background(p)));
        assertThat(token.get("role").asString()).isEqualTo("candidate");
        assertThat(token.get("expiresIn").asInt()).isBetween(60, 300);
        var claims = claims(token.get("token").asString());
        assertThat(claims.get("sub").asString()).isEqualTo(p.id().toString());
        assertThat(claims.get("aud").toString()).contains("ai").doesNotContain("account", "career", "coach");
        assertThat(internal("/internal/tokens/background", json("userId", p.id().toString(), "purpose", "anything")).statusCode()).isEqualTo(400);
        assertThat(internal("/internal/tokens/background", json("userId", UUID.randomUUID().toString(), "purpose", "auto_apply")).statusCode())
                .isEqualTo(404);
    }

    @Test
    void disconnectingOrClosingTheAccountWithdrawsTheAccessAtGoogle() {
        Someone p = connected("gmail-bye@example.test", "10.91.0.7", "bye-1", 3600);
        assertThat(delete("/api/account/gmail", "Authorization", p.bearer()).statusCode()).isEqualTo(204);
        assertThat(GMAIL.revoked).contains("refresh-bye-1");
        assertThat(status(p).get("connected").asBoolean()).isFalse();
        assertThat(code(internal("/internal/gmail/send", application(p, "rh@example.com", null)))).isEqualTo("gmail_not_connected");

        connect(p, "bye-2", 3600);
        HttpResponse<String> closed = post("/api/account/me/close", json("confirm", "FERMER", "password", PASSWORD), "Authorization", p.bearer());
        assertThat(closed.statusCode()).as(closed.body()).isEqualTo(204);
        assertThat(GMAIL.revoked).contains("refresh-bye-2");
        assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from mail.gmail_links where user_id = ?").param(p.id())
                .query(Integer.class).single())).isZero();
    }

    // ---------------------------------------------------------------- helpers

    private void assertRefused(Someone p, int status, String code) {
        HttpResponse<String> answer = internal("/internal/gmail/send", application(p, "rh@example.com", null));
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(status);
        assertThat(code(answer)).isEqualTo(code);
    }

    private static String code(HttpResponse<String> answer) {
        return read(answer).path("error").asString("");
    }

    private tools.jackson.databind.JsonNode status(Someone p) {
        return read(get("/api/account/gmail", "Authorization", p.bearer()));
    }

    private Someone someone(String email, String address) {
        String token = tokenFor(registerFrom(address, email, PASSWORD), "account");
        return new Someone(UUID.fromString(claims(token).get("sub").asString()), "Bearer " + token);
    }

    private Someone connected(String email, String address, String code, int expiresIn) {
        Someone p = someone(email, address);
        connect(p, code, expiresIn);
        return p;
    }

    private void connect(Someone p, String code, int expiresIn) {
        Started start = start(p);
        GMAIL.codes.put(code, new Person(code + "@gmail.test", true, "openid email " + GmailStub.SEND, true, expiresIn));
        assertThat(location(callback(code, start.query().get("state"), start.cookie(), p.bearer()))).isEqualTo(PAGE + "ok");
    }

    private Started start(Someone p) {
        HttpResponse<String> answer = post("/api/account/gmail/connect", "{}", "Authorization", p.bearer());
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        String cookie = setCookie(answer, "nr_oauth").orElseThrow();
        assertThat(cookie).contains("HttpOnly").contains("SameSite=Lax").contains("Path=/api/account/oauth");
        String url = read(answer).get("url").asString();
        assertThat(url).startsWith(OAUTH.baseUrl() + "/authorize/google?");
        Map<String, String> query = new LinkedHashMap<>();
        for (String pair : URI.create(url).getRawQuery().split("&")) {
            String[] kv = pair.split("=", 2);
            query.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        return new Started(cookie.substring("nr_oauth=".length(), cookie.indexOf(';')), query);
    }

    private HttpResponse<String> callback(String code, String state, String cookie, String bearer) {
        String path = "/api/account/oauth/google/callback?code=" + code + "&state=" + state;
        return bearer == null ? get(path, "Cookie", "nr_oauth=" + cookie)
                : get(path, "Cookie", "nr_oauth=" + cookie, "Authorization", bearer);
    }

    private static String location(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(302);
        return response.headers().firstValue("Location").orElseThrow();
    }

    private HttpResponse<String> internal(String path, String body) {
        return post(path, body, "X-Internal-Key", INTERNAL_KEY);
    }

    private static String background(Someone p) {
        return json("userId", p.id().toString(), "purpose", "auto_apply");
    }

    private static String application(Someone p, String to, byte[] pdf) {
        String base = json("userId", p.id().toString(), "purpose", "application", "to", to, "subject", "Candidature : Développeuse Java",
                "text", "Madame, Monsieur,\n\nVoici ma candidature.");
        return pdf == null ? base : base.substring(0, base.length() - 1) + ",\"attachments\":[{\"name\":\"CV - Amira.pdf\",\"base64\":\""
                + Base64.getEncoder().encodeToString(pdf) + "\"},{\"name\":\"Lettre - Amira.pdf\",\"base64\":\""
                + Base64.getEncoder().encodeToString("%PDF-1.7 a letter".getBytes(StandardCharsets.US_ASCII)) + "\"}]}";
    }
}
