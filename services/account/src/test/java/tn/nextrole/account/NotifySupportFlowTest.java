package tn.nextrole.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tn.nextrole.account.notify.Dispatcher;
import tn.nextrole.account.notify.Notifier;
import tn.nextrole.platform.db.Rls;
import tools.jackson.databind.JsonNode;

/** §7 notifications (in-app, e-mail, SMS, choices) and the support requests, with Brevo played by a stub. */
class NotifySupportFlowTest extends AccountIntegrationTest {

    @Autowired
    Dispatcher dispatcher;
    @Autowired
    Notifier notifier;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    Rls rls;

    private String status(String notificationKind, String userId, String channel) {
        return rls.asSystem(() -> jdbc.queryForObject("""
                select d.status from notify.deliveries d join notify.notifications n on n.id = d.notification_id
                where n.user_id = ?::uuid and n.kind = ? and d.channel = ? order by d.created_at desc limit 1""",
                String.class, userId, notificationKind, channel));
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    @Test
    void notificationsFollowTheUsersChoicesAndSupportAnswersReachThem() {
        String mail = "aide-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test";
        String user = tokenFor(registerFrom("10.20.30.40", mail, "un-mot-de-passe-long"), "account");
        String userId = claims(user).get("sub").asString();
        String other = tokenFor(registerFrom("10.20.30.41", "autre-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test",
                "un-mot-de-passe-long"), "account");
        String admin = tokenFor(login(ADMIN_EMAIL, ADMIN_PASSWORD), "account");

        // Choices: e-mail on, SMS off, French by default; a bad number or SMS without a number is refused.
        JsonNode prefs = read(get("/api/account/notifications/preferences", "Authorization", bearer(user)));
        assertThat(prefs.get("email").asBoolean()).isTrue();
        assertThat(prefs.get("sms").asBoolean()).isFalse();
        assertThat(prefs.get("language").asString()).isEqualTo("fr");
        assertThat(put("/api/account/notifications/preferences", "{\"email\":true,\"sms\":true,\"phone\":\"20123456\",\"language\":\"ar\"}",
                "Authorization", bearer(user)).statusCode()).isEqualTo(400);
        assertThat(put("/api/account/notifications/preferences", "{\"email\":true,\"sms\":true,\"language\":\"ar\"}",
                "Authorization", bearer(user)).statusCode()).isEqualTo(400);
        HttpResponse<String> saved = put("/api/account/notifications/preferences",
                "{\"email\":true,\"sms\":true,\"phone\":\"+216 20 123 456\",\"language\":\"ar\",\"muted\":[\"practice_report\",\"support_reply\"]}",
                "Authorization", bearer(user));
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        assertThat(read(saved).get("phone").asString()).isEqualTo("+21620123456");
        // Support answers cannot be muted: only the kinds a user may turn off are kept.
        assertThat(read(saved).get("muted").toString()).isEqualTo("[\"practice_report\"]");

        // A muted kind writes nothing; an unknown kind neither.
        assertThat(notifier.notify(UUID.fromString(userId), "practice_report", Map.of(), "/app/entrainement")).isNull();
        assertThat(notifier.notify(UUID.fromString(userId), "nothing_like_this", Map.of(), null)).isNull();

        // A signed-in user opens a request: in-app confirmation, in Arabic, and an e-mail (no SMS for this kind).
        assertThat(post("/api/account/support/contact", "{\"topic\":\"cv\",\"subject\":\"Mon CV\",\"text\":\"Bonjour\",\"website\":\"x\"}",
                "Authorization", bearer(user)).statusCode()).isEqualTo(400);
        HttpResponse<String> opened = post("/api/account/support/contact",
                "{\"topic\":\"cv\",\"subject\":\"Mon CV ne s’importe pas\",\"text\":\"Le PDF reste vide.\"}", "Authorization", bearer(user));
        assertThat(opened.statusCode()).as(opened.body()).isEqualTo(201);
        String requestId = read(opened).get("id").asString();
        assertThat(read(opened).get("followed").asBoolean()).isTrue();
        JsonNode inbox = read(get("/api/account/notifications", "Authorization", bearer(user)));
        assertThat(inbox.get("unread").asLong()).isEqualTo(1);
        JsonNode first = inbox.get("items").get(0);
        assertThat(first.get("kind").asString()).isEqualTo("support_received");
        assertThat(first.get("title").asString()).isEqualTo("وصلنا طلبك");
        assertThat(first.get("body").asString()).contains("Mon CV ne s’importe pas");
        assertThat(first.get("link").asString()).isEqualTo("/aide/demandes/" + requestId);
        assertThat(status("support_received", userId, "email")).isEqualTo("pending");

        // The background sender: the e-mail goes out right to left, with no SMS.
        int before = BREVO.emails.size();
        while (dispatcher.round() > 0) { } // drain: a round sends at most 10
        assertThat(status("support_received", userId, "email")).isEqualTo("sent");
        // Other classes share the database: their pending mails may leave in the same round.
        List<String> mine = BREVO.emails.subList(before, BREVO.emails.size()).stream()
                .filter(m -> m.contains("/aide/demandes/" + requestId)).toList();
        assertThat(mine).hasSize(1);
        assertThat(mine.getFirst()).contains(mail, "dir=\\\"rtl\\\"", "lang=\\\"ar\\\"");

        // A visitor must give an e-mail; then the request is not followed in the app.
        assertThat(post("/api/account/support/contact", "{\"topic\":\"other\",\"subject\":\"Question\",\"text\":\"Bonjour\"}")
                .statusCode()).isEqualTo(400);
        HttpResponse<String> guest = post("/api/account/support/contact",
                "{\"email\":\"visiteur@example.test\",\"topic\":\"other\",\"subject\":\"Question\",\"text\":\"Bonjour\"}");
        assertThat(guest.statusCode()).as(guest.body()).isEqualTo(201);
        assertThat(read(guest).get("followed").asBoolean()).isFalse();
        assertThat(read(get("/api/account/support/info")).get("email").asString()).isEqualTo("aide@nextrole.test");

        // Only an admin sees every request; another user cannot read this one.
        assertThat(get("/api/account/admin/support", "Authorization", bearer(user)).statusCode()).isEqualTo(403);
        assertThat(get("/api/account/support/requests/" + requestId, "Authorization", bearer(other)).statusCode()).isEqualTo(404);
        JsonNode open = read(get("/api/account/admin/support?status=open", "Authorization", bearer(admin)));
        assertThat(open.get("items").toString()).contains(requestId);
        JsonNode adminThread = read(get("/api/account/admin/support/" + requestId, "Authorization", bearer(admin)));
        assertThat(adminThread.get("email").asString()).isEqualTo(mail);
        assertThat(adminThread.get("guest").asBoolean()).isFalse();

        // The admin answers: the request is answered, the user is told in the app, by e-mail and by SMS.
        HttpResponse<String> answered = post("/api/account/admin/support/" + requestId + "/messages",
                "{\"text\":\"Essayez d’exporter le PDF en texte.\"}", "Authorization", bearer(admin));
        assertThat(answered.statusCode()).as(answered.body()).isEqualTo(200);
        assertThat(read(answered).get("request").get("status").asString()).isEqualTo("answered");
        int smsBefore = BREVO.sms.size();
        while (dispatcher.round() > 0) { }
        assertThat(status("support_reply", userId, "email")).isEqualTo("sent");
        assertThat(status("support_reply", userId, "sms")).isEqualTo("sent");
        List<String> texts = BREVO.sms.subList(smsBefore, BREVO.sms.size()).stream()
                .filter(m -> m.contains("\"recipient\":\"21620123456\"")).toList();
        assertThat(texts).hasSize(1);
        assertThat(texts.getFirst()).contains("\"recipient\":\"21620123456\"", "رد فريق الدعم");

        // The user reads the answer and writes again: the request is open again.
        JsonNode thread = read(get("/api/account/support/requests/" + requestId, "Authorization", bearer(user)));
        assertThat(thread.get("messages").size()).isEqualTo(2);
        assertThat(thread.get("request").get("lastAuthor").asString()).isEqualTo("admin");
        JsonNode again = read(post("/api/account/support/requests/" + requestId + "/messages", "{\"text\":\"Merci, ça marche.\"}",
                "Authorization", bearer(user)));
        assertThat(again.get("request").get("status").asString()).isEqualTo("open");
        assertThat(read(post("/api/account/support/requests/" + requestId + "/close", "{}", "Authorization", bearer(user)))
                .get("request").get("status").asString()).isEqualTo("closed");
        assertThat(read(get("/api/account/support/requests", "Authorization", bearer(user))).size()).isEqualTo(1);

        // The bell: unread count, read all, delete one; another user cannot touch them.
        JsonNode items = read(get("/api/account/notifications", "Authorization", bearer(user))).get("items");
        assertThat(read(get("/api/account/notifications/unread", "Authorization", bearer(user))).get("unread").asLong()).isEqualTo(2);
        String one = items.get(0).get("id").asString();
        assertThat(post("/api/account/notifications/" + one + "/read", "{}", "Authorization", bearer(other)).statusCode()).isEqualTo(404);
        assertThat(post("/api/account/notifications/" + one + "/read", "{}", "Authorization", bearer(user)).statusCode()).isEqualTo(204);
        assertThat(read(post("/api/account/notifications/read-all", "{}", "Authorization", bearer(user))).get("read").asInt()).isEqualTo(1);
        assertThat(read(get("/api/account/notifications/unread", "Authorization", bearer(user))).get("unread").asLong()).isZero();
        assertThat(delete("/api/account/notifications/" + one, "Authorization", bearer(other)).statusCode()).isEqualTo(404);
        assertThat(delete("/api/account/notifications/" + one, "Authorization", bearer(user)).statusCode()).isEqualTo(204);
        assertThat(delete("/api/account/notifications/" + one, "Authorization", bearer(user)).statusCode()).isEqualTo(404);

        // A provider failure is tried again later; the notification stays in the app.
        BREVO.failWith = 500;
        try {
            assertThat(read(post("/api/account/admin/notifications/test", "{}", "Authorization", bearer(admin))).get("sent").asBoolean()).isTrue();
            dispatcher.round();
            String adminId = claims(admin).get("sub").asString();
            assertThat(status("test", adminId, "email")).isEqualTo("pending");
            assertThat(rls.asSystem(() -> jdbc.queryForObject("""
                    select d.error from notify.deliveries d join notify.notifications n on n.id = d.notification_id
                    where n.user_id = ?::uuid and n.kind = 'test' order by d.created_at desc limit 1""", String.class, adminId)))
                    .isEqualTo("http_500");
        } finally {
            BREVO.failWith = 0;
        }
        JsonNode providers = read(get("/api/account/admin/notifications", "Authorization", bearer(admin)));
        assertThat(providers.get("email").get("effective").asString()).isEqualTo("brevo");
        assertThat(providers.get("last").toString()).doesNotContain(mail, "+216");
        assertThat(get("/api/account/admin/notifications", "Authorization", bearer(user)).statusCode()).isEqualTo(403);
    }
}
