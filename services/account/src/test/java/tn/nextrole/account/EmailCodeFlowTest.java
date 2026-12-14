package tn.nextrole.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.account.notify.Dispatcher;
import tn.nextrole.account.notify.Notifier;
import tn.nextrole.platform.db.Rls;
import tools.jackson.databind.JsonNode;

/** The codes by e-mail: opening an account, choosing a new password, and what happens when no e-mail can leave. */
class EmailCodeFlowTest extends AccountIntegrationTest {

    private static final String PASSWORD = "un-mot-de-passe-long";
    private static final Pattern CODE = Pattern.compile("^([0-9]{6}) : votre code nextrole$");

    @DynamicPropertySource
    static void codes(DynamicPropertyRegistry registry) {
        registry.add("nextrole.account.verify-email", () -> "true");
    }

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    Rls rls;
    @Autowired
    Notifier notifier;
    @Autowired
    Dispatcher dispatcher;

    private static String address(String name) {
        return name + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test";
    }

    private static List<JsonNode> mails(String address) {
        return BREVO.emails.stream().map(JSON::readTree)
                .filter(m -> address.equals(m.get("to").get(0).get("email").asString())).toList();
    }

    private static String lastCode(String address) {
        Matcher m = CODE.matcher(mails(address).getLast().get("subject").asString());
        assertThat(m.matches()).isTrue();
        return m.group(1);
    }

    private static String otherThan(String code) {
        return code.startsWith("1") ? "2" + code.substring(1) : "1" + code.substring(1);
    }

    /** Sign-ups and sign-ins are limited per client address: each call comes from its own. */
    private static String somewhere() {
        return "10.30." + (int) (Math.random() * 250) + "." + (int) (Math.random() * 250);
    }

    private HttpResponse<String> signUp(String email, String password) {
        return post("/api/account/auth/register", json("email", email, "password", password, "displayName", "Test"),
                "X-Forwarded-For", somewhere());
    }

    private HttpResponse<String> signIn(String email, String password, String code) {
        String body = code == null ? json("email", email, "password", password)
                : json("email", email, "password", password, "code", code);
        return post("/api/account/auth/login", body, "X-Forwarded-For", somewhere());
    }

    private static String error(HttpResponse<String> response) {
        return read(response).get("error").asString();
    }

    /** As if the last code had left long ago. */
    private void minutesLater(int minutes) {
        rls.asSystem(() -> jdbc.update("update accounts.email_codes set sent_at = sent_at - make_interval(mins => ?), "
                + "expires_at = expires_at - make_interval(mins => ?)", minutes, minutes));
    }

    private boolean confirmed(String email) {
        return rls.asSystem(() -> jdbc.queryForObject("select email_verified_at is not null from accounts.users where email = ?",
                Boolean.class, email));
    }

    @Test
    void anAccountOpensWithItsPasswordAndTheCodeOnly() {
        String email = address("ines");
        HttpResponse<String> signedUp = signUp(email, PASSWORD);
        assertThat(signedUp.statusCode()).as(signedUp.body()).isEqualTo(202);
        assertThat(read(signedUp).get("next").asString()).isEqualTo("code");
        assertThat(sessionCookie(signedUp)).isEmpty();
        assertThat(mails(email)).hasSize(1);
        String code = lastCode(email);
        JsonNode mail = mails(email).getFirst();
        assertThat(mail.get("htmlContent").asString()).contains(code, "Confirmez votre e-mail");
        assertThat(mail.get("textContent").asString()).contains(code);
        assertThat(mail.get("sender").get("email").asString()).isEqualTo("notifications@nextrole.test");
        // The database holds no readable code.
        assertThat(rls.asSystem(() -> jdbc.queryForObject("""
                select count(*) from accounts.email_codes c join accounts.users u on u.id = c.user_id
                where u.email = ? and position(convert_to(?, 'UTF8') in c.code_hash) = 0""", Integer.class, email, code))).isEqualTo(1);

        // The password alone asks for the code; less than a minute after the first one, no second e-mail leaves.
        HttpResponse<String> alone = signIn(email, PASSWORD, null);
        assertThat(alone.statusCode()).isEqualTo(403);
        assertThat(error(alone)).isEqualTo("email_not_verified");
        assertThat(mails(email)).hasSize(1);
        // The code alone is worth nothing, and a wrong one neither.
        assertThat(signIn(email, "un-autre-mot-de-passe", code).statusCode()).isEqualTo(401);
        HttpResponse<String> wrong = signIn(email, PASSWORD, otherThan(code));
        assertThat(wrong.statusCode()).isEqualTo(400);
        assertThat(error(wrong)).isEqualTo("wrong_code");
        assertThat(signIn(email, PASSWORD, "12ab56").statusCode()).isEqualTo(400);
        assertThat(confirmed(email)).isFalse();

        // Pasted with a space in the middle, it is the same code.
        HttpResponse<String> opened = signIn(email, PASSWORD, code.substring(0, 3) + " " + code.substring(3));
        assertThat(opened.statusCode()).as(opened.body()).isEqualTo(200);
        assertThat(sessionCookie(opened)).isPresent();
        assertThat(confirmed(email)).isTrue();
        assertThat(signIn(email, PASSWORD, null).statusCode()).as("no code any more").isEqualTo(200);
        assertThat(signUp(email, PASSWORD).statusCode()).isEqualTo(409);
    }

    @Test
    void signingUpWithSomebodyElsesAddressNeverOpensTheirAccount() {
        String email = address("victime");
        assertThat(signUp(email, "mot-de-passe-du-voleur").statusCode()).isEqualTo(202);
        String first = lastCode(email);

        // The owner signs up too: the address is not blocked, and the first password is forgotten.
        assertThat(signUp(email, PASSWORD).statusCode()).isEqualTo(202);
        assertThat(signIn(email, "mot-de-passe-du-voleur", first).statusCode()).isEqualTo(401);

        // The thief signs up once more before the owner types the code: their own password opens nothing without the code,
        // and the code does not open the account with a password the owner does not know.
        minutesLater(2);
        assertThat(signUp(email, "mot-de-passe-du-voleur").statusCode()).isEqualTo(202);
        assertThat(signIn(email, PASSWORD, lastCode(email)).statusCode()).isEqualTo(401);
        assertThat(confirmed(email)).isFalse();

        // « Mot de passe oublié » gives the account to the person who reads the mailbox.
        assertThat(post("/api/account/auth/password/forgot", json("email", email)).statusCode()).isEqualTo(202);
        waitForMails(email, 3);
        assertThat(post("/api/account/auth/password/reset", json("email", email, "code", lastCode(email), "password", PASSWORD))
                .statusCode()).isEqualTo(200);
        assertThat(signIn(email, PASSWORD, null).statusCode()).isEqualTo(200);
        assertThat(signIn(email, "mot-de-passe-du-voleur", null).statusCode()).isEqualTo(401);
    }

    @Test
    void aCodeDiesAfterFiveTriesAndAfterTenMinutes() {
        String email = address("tarek");
        signUp(email, PASSWORD);
        String code = lastCode(email);
        for (int i = 0; i < 5; i++) {
            assertThat(error(signIn(email, PASSWORD, otherThan(code)))).isEqualTo("wrong_code");
        }
        assertThat(error(signIn(email, PASSWORD, code))).as("the sixth try, even right").isEqualTo("wrong_code");

        minutesLater(2);
        assertThat(error(signIn(email, PASSWORD, null))).isEqualTo("email_not_verified");
        assertThat(mails(email)).hasSize(2);
        String second = lastCode(email);
        minutesLater(11);
        assertThat(error(signIn(email, PASSWORD, second))).isEqualTo("wrong_code");

        // Five codes an hour for an account, then the person waits.
        for (int i = 0; i < 3; i++) {
            minutesLater(2);
            assertThat(signUp(email, PASSWORD).statusCode()).isEqualTo(202);
        }
        minutesLater(2);
        assertThat(signUp(email, PASSWORD).statusCode()).isEqualTo(429);
        assertThat(mails(email)).hasSize(5);
    }

    @Test
    void aForgottenPasswordIsChosenAgainWithACode() {
        String email = address("sonia");
        signUp(email, PASSWORD);
        String session = sessionCookie(signIn(email, PASSWORD, lastCode(email))).orElseThrow();
        String bearer = "Bearer " + tokenFor(session, "account");

        // The same answer for an address without an account, and nothing leaves.
        String unknown = address("personne");
        assertThat(post("/api/account/auth/password/forgot", json("email", unknown)).statusCode()).isEqualTo(202);
        assertThat(put("/api/account/notifications/preferences", "{\"email\":true,\"sms\":false,\"language\":\"ar\"}",
                "Authorization", bearer).statusCode()).isEqualTo(200);
        assertThat(post("/api/account/auth/password/forgot", json("email", email.toUpperCase())).statusCode()).isEqualTo(202);
        waitForMails(email, 2);
        JsonNode mail = mails(email).getLast();
        assertThat(mail.get("htmlContent").asString()).as("in the person's language").contains("dir=\"rtl\"", "اختر كلمة مرور جديدة");
        Matcher m = Pattern.compile("[0-9]{6}").matcher(mail.get("subject").asString());
        assertThat(m.find()).isTrue();
        String code = m.group();
        assertThat(mails(unknown)).isEmpty();

        String next = "un-nouveau-mot-de-passe";
        assertThat(error(reset(email, otherThan(code), next))).isEqualTo("wrong_code");
        assertThat(error(reset(unknown, code, next))).isEqualTo("wrong_code");
        assertThat(error(reset(email, code, "court"))).as("the code is not spent").isEqualTo("invalid");
        HttpResponse<String> done = reset(email, code, next);
        assertThat(done.statusCode()).as(done.body()).isEqualTo(200);
        assertThat(sessionCookie(done)).isPresent();
        assertThat(error(reset(email, code, next))).as("a code works once").isEqualTo("wrong_code");

        assertThat(exchange(session, "account", INTERNAL_KEY).statusCode()).as("the other browsers are signed out").isEqualTo(401);
        assertThat(signIn(email, PASSWORD, null).statusCode()).isEqualTo(401);
        assertThat(signIn(email, next, null).statusCode()).isEqualTo(200);
        String journal = rls.asSystem(() -> jdbc.queryForObject("""
                select details::text from audit.events where action = 'account.password_changed'
                and target_id = (select id::text from accounts.users where email = ?)""", String.class, email));
        assertThat(journal).contains("code").doesNotContain(code, email);
    }

    @Test
    void whenNoEmailCanLeaveNobodyIsKeptOutAndGoogleSettlesTheAddress() {
        String email = address("walid");
        BREVO.failWith = 500;
        String session;
        try {
            HttpResponse<String> signedUp = signUp(email, PASSWORD);
            assertThat(signedUp.statusCode()).as(signedUp.body()).isEqualTo(201);
            session = sessionCookie(signedUp).orElseThrow();
            assertThat(signIn(email, PASSWORD, null).statusCode()).isEqualTo(200);
        } finally {
            BREVO.failWith = 0;
        }
        assertThat(confirmed(email)).isFalse();
        UUID id = UUID.fromString(claims(tokenFor(session, "account")).get("sub").asString());

        // No notification by e-mail to an address nobody proved; it stays in the app.
        notifier.notify(id, "coach_message", Map.of(), "/app/messages");
        while (dispatcher.round() > 0) { }
        assertThat(rls.asSystem(() -> jdbc.queryForObject("""
                select d.status || ' ' || d.error from notify.deliveries d join notify.notifications n on n.id = d.notification_id
                where n.user_id = ?""", String.class, id))).isEqualTo("skipped not_confirmed");
        assertThat(mails(email)).isEmpty();
        // E-mails leave again: the next sign-in asks for the code. Once opened, the account cannot be taken by a new sign-up.
        assertThat(error(signIn(email, PASSWORD, null))).isEqualTo("email_not_verified");
        assertThat(signUp(email, "un-autre-mot-de-passe").statusCode()).isEqualTo(409);

        // Google says the address is this person's: whoever made the account with a password is out.
        HttpResponse<String> start = get("/api/account/oauth/google/start");
        String cookie = setCookie(start, "nr_oauth").orElseThrow();
        String state = URI.create(start.headers().firstValue("Location").orElseThrow()).getRawQuery()
                .replaceAll("^(?:.*&)?state=([^&]+).*$", "$1");
        OAUTH.users.put("g-walid", "{\"sub\":\"g-walid\",\"email\":\"" + email + "\",\"email_verified\":true,\"name\":\"Walid\"}");
        HttpResponse<String> back = get("/api/account/oauth/google/callback?code=g-walid&state=" + state,
                "Cookie", cookie.substring(0, cookie.indexOf(';')));
        String google = sessionCookie(back).orElseThrow();
        assertThat(claims(tokenFor(google, "account")).get("sub").asString()).isEqualTo(id.toString());
        assertThat(confirmed(email)).isTrue();
        assertThat(exchange(session, "account", INTERNAL_KEY).statusCode()).isEqualTo(401);
        assertThat(signIn(email, PASSWORD, null).statusCode()).isEqualTo(401);
        assertThat(read(get("/api/account/me", "Authorization", "Bearer " + tokenFor(google, "account"))).get("hasPassword").asBoolean())
                .isFalse();
    }

    @Test
    void aFullDayKeepsRoomForTheCodes() {
        LocalDate today = LocalDate.now(ZoneId.of("Africa/Tunis"));
        String email = address("leila");
        signUp(email, PASSWORD);
        UUID id = UUID.fromString(claims(tokenFor(sessionCookie(signIn(email, PASSWORD, lastCode(email))).orElseThrow(), "account"))
                .get("sub").asString());
        rls.asSystem(() -> jdbc.update("""
                insert into mail.app_sends (day, kind, sent) values (?, 'notification', 200)
                on conflict (day, kind) do update set sent = mail.app_sends.sent + 200""", today));
        try {
            notifier.notify(id, "coach_message", Map.of(), "/app/messages");
            while (dispatcher.round() > 0) { }
            Map<String, Object> delivery = rls.asSystem(() -> jdbc.queryForMap("""
                    select d.status, d.error, d.attempts, d.next_at > now() + interval '6 hours' as later from notify.deliveries d
                    join notify.notifications n on n.id = d.notification_id where n.user_id = ?""", id));
            assertThat(delivery).containsEntry("status", "pending").containsEntry("error", "daily_limit")
                    .containsEntry("attempts", 0);
            String other = address("nour");
            assertThat(signUp(other, PASSWORD).statusCode()).as("a code still leaves").isEqualTo(202);
        } finally {
            rls.asSystem(() -> jdbc.update("update mail.app_sends set sent = greatest(sent - 200, 0) where day = ? and kind = 'notification'",
                    today));
            rls.asSystem(() -> jdbc.update("delete from notify.notifications where user_id = ?", id));
        }
    }

    private HttpResponse<String> reset(String email, String code, String password) {
        return post("/api/account/auth/password/reset", json("email", email, "code", code, "password", password));
    }

    /** The code leaves in the background: wait for it, five seconds at most. */
    private static void waitForMails(String address, int count) {
        OffsetDateTime end = OffsetDateTime.now().plus(Duration.ofSeconds(5));
        while (mails(address).size() < count && OffsetDateTime.now().isBefore(end)) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        assertThat(mails(address)).hasSize(count);
    }
}
