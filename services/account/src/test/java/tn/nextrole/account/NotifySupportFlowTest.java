package tn.nextrole.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tn.nextrole.account.notify.Dispatcher;
import tn.nextrole.account.notify.Notifier;
import tn.nextrole.account.support.SupportMail;
import tn.nextrole.account.support.SupportService;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tools.jackson.databind.JsonNode;

/** §7 notifications (in-app, e-mail, SMS, choices) and the support requests, with Brevo played by a stub. */
class NotifySupportFlowTest extends AccountIntegrationTest {

    @Autowired
    Dispatcher dispatcher;
    @Autowired
    Notifier notifier;
    @Autowired
    SupportService support;
    @Autowired
    SupportMail supportMail;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    Rls rls;
    @Autowired
    List<EventHandler> handlers;

    private String status(String notificationKind, String userId, String channel) {
        return rls.asSystem(() -> jdbc.queryForObject("""
                select d.status from notify.deliveries d join notify.notifications n on n.id = d.notification_id
                where n.user_id = ?::uuid and n.kind = ? and d.channel = ? order by d.created_at desc limit 1""",
                String.class, userId, notificationKind, channel));
    }

    /** The e-mails that left to one address since {@code from}. */
    private static List<JsonNode> mailsTo(String address, int from) {
        return BREVO.emails.subList(from, BREVO.emails.size()).stream().map(JSON::readTree)
                .filter(m -> address.equals(m.get("to").get(0).get("email").asString())).toList();
    }

    @Test
    void everyRequestReachesTheTeamAndTheAnswerReachesAVisitor() {
        String admin = tokenFor(login(ADMIN_EMAIL, ADMIN_PASSWORD), "account");
        String adminId = claims(admin).get("sub").asString();
        String visitor = "visite-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test";
        int before = BREVO.emails.size();

        // A bug goes to the help mailbox, a partnership to the contact one; the team answers the person, not nextrole.
        String bug = read(post("/api/account/support/contact", json("email", visitor, "topic", "bug", "subject", "Page <b>blanche</b>",
                "text", "La page Offres reste blanche.\nPage : /app/offres"), "X-Forwarded-For", "10.20.31.1")).get("id").asString();
        read(post("/api/account/support/contact", json("email", visitor, "topic", "partnership", "subject", "Notre école",
                "text", "Travaillons ensemble."), "X-Forwarded-For", "10.20.31.1"));
        assertThat(mailsTo(visitor, before)).as("the form never writes to the address somebody typed").isEmpty();
        while (supportMail.round() > 0) { }
        JsonNode toHelp = mailsTo("aide@nextrole.test", before).stream()
                .filter(m -> m.get("subject").asString().startsWith("[Bug]")).findFirst().orElseThrow();
        assertThat(toHelp.get("subject").asString()).isEqualTo("[Bug] Page <b>blanche</b>");
        assertThat(toHelp.get("replyTo").get("email").asString()).isEqualTo(visitor);
        assertThat(toHelp.get("htmlContent").asString()).contains("Page &lt;b&gt;blanche&lt;/b&gt;", "reste blanche.<br>Page : /app/offres",
                "/admin/support?demande=" + bug).doesNotContain("<b>blanche");
        assertThat(toHelp.get("textContent").asString()).contains("> La page Offres reste blanche.");
        assertThat(mailsTo("contact@nextrole.test", before)).singleElement()
                .satisfies(m -> assertThat(m.get("subject").asString()).isEqualTo("[Partenariat] Notre école"));

        // Every admin sees it in the app; no second e-mail for that.
        assertThat(read(get("/api/account/notifications", "Authorization", bearer(admin))).get("items").toString())
                .contains("support_new", "/admin/support?demande=" + bug);
        assertThat(rls.asSystem(() -> jdbc.queryForObject("""
                select count(*) from notify.deliveries d join notify.notifications n on n.id = d.notification_id
                where n.user_id = ?::uuid and n.kind = 'support_new'""", Integer.class, adminId))).isZero();

        // The answer leaves by e-mail, with the question; a reply comes back to the help mailbox.
        int answers = BREVO.emails.size();
        JsonNode thread = read(post("/api/account/admin/support/" + bug + "/messages", json("text", "C’est corrigé. Merci !"),
                "Authorization", bearer(admin)));
        assertThat(thread.get("messages").get(0).get("mail").asString()).isEqualTo("sent");
        assertThat(thread.get("messages").get(1).get("mail").asString()).isEqualTo("pending");
        while (supportMail.round() > 0) { }
        assertThat(mailsTo(visitor, answers)).singleElement().satisfies(m -> {
            assertThat(m.get("subject").asString()).isEqualTo("nextrole : Page <b>blanche</b>");
            assertThat(m.get("textContent").asString()).contains("C’est corrigé. Merci !", "> La page Offres reste blanche.");
            assertThat(m.get("replyTo").get("email").asString()).isEqualTo("aide@nextrole.test");
        });
        assertThat(read(get("/api/account/admin/support/" + bug, "Authorization", bearer(admin))).get("messages").get(1).get("mail")
                .asString()).isEqualTo("sent");

        // The provider is down: tried again later, then shown as failed.
        read(post("/api/account/admin/support/" + bug + "/messages", json("text", "Encore une chose."), "Authorization", bearer(admin)));
        BREVO.failWith = 500;
        try {
            for (int i = 0; i < 5; i++) {
                supportMail.round();
                rls.asSystem(() -> jdbc.update("update support.messages set mail_next_at = now() where mail = 'pending'"));
            }
        } finally {
            BREVO.failWith = 0;
        }
        assertThat(read(get("/api/account/admin/support/" + bug, "Authorization", bearer(admin))).get("messages").get(2).get("mail")
                .asString()).isEqualTo("failed");
        JsonNode status = read(get("/api/account/admin/notifications", "Authorization", bearer(admin)));
        assertThat(status.get("dailyLimit").asInt()).isEqualTo(300);
        assertThat(status.get("sentToday").get("support").asInt()).isGreaterThanOrEqualTo(2);
        assertThat(status.get("sentToday").get("answer").asInt()).isGreaterThanOrEqualTo(1);

        // A visitor's request goes 12 months after its last message; the newer ones stay.
        rls.asSystem(() -> jdbc.update("update support.requests set updated_at = now() - interval '13 months' where id = ?::uuid", bug));
        assertThat(support.purge()).isEqualTo(1);
        assertThat(get("/api/account/admin/support/" + bug, "Authorization", bearer(admin)).statusCode()).isEqualTo(404);
        assertThat(support.purge()).isZero();
    }

    @Test
    void aCoachApplicationReachesTheTeamLikeARequest() {
        String mail = "coach-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test";
        String user = tokenFor(registerFrom("10.20.30.42", mail, "un-mot-de-passe-long"), "account");
        String userId = claims(user).get("sub").asString();
        int before = BREVO.emails.size();
        EventHandler journal = handlers.stream().filter(h -> h.type().equals(Event.Types.AUDIT_ENTRY)).findFirst().orElseThrow();
        for (String action : List.of("coach.applied", "coach.checked")) {
            Event event = new Event(UUID.randomUUID(), Event.Types.AUDIT_ENTRY, OffsetDateTime.now(), JSON.readTree("{\"actorId\":\"" + userId
                    + "\",\"actorRole\":\"candidate\",\"action\":\"" + action + "\",\"targetType\":\"coach\",\"targetId\":\"" + userId
                    + "\",\"details\":{\"again\":false}}"));
            rls.asSystem(() -> journal.handle(event));
        }
        JsonNode mine = read(get("/api/account/support/requests", "Authorization", bearer(user)));
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).get("subject").asString()).isEqualTo("Candidature de coach");
        while (supportMail.round() > 0) { }
        assertThat(mailsTo("contact@nextrole.test", before)).singleElement().satisfies(m -> {
            assertThat(m.get("subject").asString()).isEqualTo("[Coachs] Candidature de coach");
            assertThat(m.get("replyTo").get("email").asString()).isEqualTo(mail);
            assertThat(m.get("textContent").asString()).contains("Test (candidat)", mail);
        });
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    /** career sends the facts of the day's applications: the e-mail lists them, the app keeps one short line. */
    @Test
    void theReportOfTheApplicationsLeavesWithItsDetails() {
        String mail = "rapport-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test";
        String user = tokenFor(registerFrom("10.20.30.42", mail, "un-mot-de-passe-long"), "account");
        String userId = claims(user).get("sub").asString();
        EventHandler asked = handlers.stream().filter(h -> h.type().equals(Event.Types.NOTIFY)).findFirst().orElseThrow();
        rls.asSystem(() -> asked.handle(new Event(UUID.randomUUID(), Event.Types.NOTIFY, OffsetDateTime.now(), JSON.readTree("""
                {"userId":"%s","kind":"auto_apply_sent","params":{"count":"1"},"link":"/app/candidatures/auto",
                 "applications":[{"title":"Développeur Java","company":"Vermeg","status":"sent","at":"2026-12-14T09:40:00+01:00","to":"rh@vermeg.test",
                  "url":"https://jobs.test/1","cv":"tailored","version":3,"letter":true}]}""".formatted(userId)))));
        JsonNode item = read(get("/api/account/notifications", "Authorization", bearer(user))).get("items").get(0);
        assertThat(item.get("title").asString()).isEqualTo("Vos candidatures du jour");
        assertThat(item.get("body").asString()).isEqualTo("Candidatures envoyées : 1.");
        assertThat(item.has("details")).isFalse();
        int before = BREVO.emails.size();
        while (dispatcher.round() > 0) { }
        assertThat(mailsTo(mail, before)).singleElement().satisfies(m -> {
            assertThat(m.get("htmlContent").asString()).contains("Développeur Java · Vermeg", "rh@vermeg.test", "href=\"https://jobs.test/1\"",
                    "/app/candidatures/auto");
            assertThat(m.get("textContent").asString()).contains("Envoyée le 14/12 à 09:40 à rh@vermeg.test");
        });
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
        assertThat(adminThread.get("messages").get(0).get("mail").asString()).as("also in the team's mailbox").isEqualTo("pending");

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
        assertThat(thread.get("messages").get(0).get("mail").isNull()).as("for the admin only").isTrue();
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
