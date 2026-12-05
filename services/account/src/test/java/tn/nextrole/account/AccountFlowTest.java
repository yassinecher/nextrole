package tn.nextrole.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tn.nextrole.platform.security.Actor;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.security.Role;
import tools.jackson.databind.JsonNode;

class AccountFlowTest extends AccountIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    java.util.List<tn.nextrole.platform.events.EventHandler> handlers;
    @Autowired
    tn.nextrole.platform.db.Rls rls;
    @Autowired
    tn.nextrole.account.user.AuthService auth;

    @Test
    void anApprovedCoachGetsTheCoachRoleAndASuspendedOneLosesIt() {
        String session = register("amira@example.test", "un-mot-de-passe-long");
        String id = claims(tokenFor(session, "account")).get("sub").asString();
        var handler = handlers.stream().filter(h -> h.type().equals(tn.nextrole.platform.events.Event.Types.COACH_STATUS_CHANGED))
                .findFirst().orElseThrow();
        for (String status : java.util.List.of("approved", "approved")) {
            var event = new tn.nextrole.platform.events.Event(UUID.randomUUID(), tn.nextrole.platform.events.Event.Types.COACH_STATUS_CHANGED,
                    java.time.OffsetDateTime.now(), JSON.readTree("{\"userId\":\"" + id + "\",\"status\":\"" + status + "\"}"));
            rls.asSystem(() -> handler.handle(event));
        }
        assertThat(claims(tokenFor(session, "account")).get("role").asString()).as("same session, new role").isEqualTo("coach");
        var suspended = new tn.nextrole.platform.events.Event(UUID.randomUUID(), tn.nextrole.platform.events.Event.Types.COACH_STATUS_CHANGED,
                java.time.OffsetDateTime.now(), JSON.readTree("{\"userId\":\"" + id + "\",\"status\":\"suspended\"}"));
        rls.asSystem(() -> handler.handle(suspended));
        assertThat(claims(tokenFor(session, "account")).get("role").asString()).isEqualTo("candidate");
    }

    @Test
    void signUpGivesAnHttpOnlySessionAndATokenPerService() {
        HttpResponse<String> response = post("/api/account/auth/register",
                json("email", "  Nadia@Example.TEST ", "password", "un-mot-de-passe-long", "displayName", "Nadia"));

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(setCookie(response, "nr_session")).hasValueSatisfying(cookie ->
                assertThat(cookie).contains("HttpOnly").contains("SameSite=Lax").contains("Path=/"));
        JsonNode user = read(response);
        assertThat(user.get("email").asString()).isEqualTo("nadia@example.test");
        assertThat(user.get("role").asString()).isEqualTo("candidate");
        String session = sessionCookie(response).orElseThrow();

        assertThat(exchange(session, "account", "wrong-key-wrong-key-wrong-key-wrong").statusCode()).isEqualTo(403);
        assertThat(exchange(session, "billing", INTERNAL_KEY).statusCode()).isEqualTo(400);

        String token = tokenFor(session, "account");
        JsonNode claims = claims(token);
        assertThat(claims.get("aud").asString()).isEqualTo("account");
        assertThat(claims.get("role").asString()).isEqualTo("candidate");
        assertThat(claims.get("sub").asString()).isEqualTo(user.get("id").asString());

        HttpResponse<String> me = get("/api/account/me", "Authorization", "Bearer " + token);
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(read(me).get("email").asString()).isEqualTo("nadia@example.test");

        // A token made for another service is refused here.
        String coachToken = tokenFor(session, "coach");
        assertThat(get("/api/account/me", "Authorization", "Bearer " + coachToken).statusCode()).isEqualTo(401);
        assertThat(get("/api/account/me").statusCode()).isEqualTo(401);
        assertThat(get("/api/account/admin/users", "Authorization", "Bearer " + token).statusCode()).isEqualTo(403);
    }

    @Test
    void adminChangesARoleThenDisablesTheAccount() {
        String admin = tokenFor(login(ADMIN_EMAIL, ADMIN_PASSWORD), "account");
        String userSession = register("sami@example.test", "un-mot-de-passe-long");
        String userId = claims(tokenFor(userSession, "account")).get("sub").asString();

        HttpResponse<String> list = get("/api/account/admin/users?size=100", "Authorization", "Bearer " + admin);
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(read(list).get("total").asLong()).isGreaterThanOrEqualTo(2);
        assertThat(read(list).get("byRole").get("admin").asLong()).isGreaterThanOrEqualTo(1);
        JsonNode found = read(get("/api/account/admin/users?q=SAMI@example&role=candidate", "Authorization", "Bearer " + admin));
        assertThat(found.get("total").asLong()).isEqualTo(1);
        assertThat(found.get("items").get(0).get("lastLoginAt").isNull()).isFalse();
        assertThat(read(get("/api/account/admin/users?q=sami&role=coach", "Authorization", "Bearer " + admin))
                .get("total").asLong()).isZero();

        HttpResponse<String> promoted = patch("/api/account/admin/users/" + userId, json("role", "coach"),
                "Authorization", "Bearer " + admin);
        assertThat(promoted.statusCode()).isEqualTo(200);
        assertThat(read(promoted).get("role").asString()).isEqualTo("coach");
        // A change signs the account out; the next sign-in carries the new role.
        assertThat(exchange(userSession, "coach", INTERNAL_KEY).statusCode()).isEqualTo(401);
        String coachSession = login("sami@example.test", "un-mot-de-passe-long");
        JsonNode coachClaims = claims(tokenFor(coachSession, "coach"));
        assertThat(coachClaims.get("role").asString()).isEqualTo("coach");
        assertThat(coachClaims.get("aud").toString()).contains("\"coach\"", "\"ai\"", "\"career\"");

        HttpResponse<String> disabled = patch("/api/account/admin/users/" + userId, json("status", "disabled"),
                "Authorization", "Bearer " + admin);
        assertThat(disabled.statusCode()).isEqualTo(200);
        assertThat(exchange(coachSession, "account", INTERNAL_KEY).statusCode()).isEqualTo(401);
        assertThat(post("/api/account/auth/login", json("email", "sami@example.test", "password", "un-mot-de-passe-long"))
                .statusCode()).isEqualTo(403);

        // The journal shows the changes and the refused sign-in, never the e-mail that was typed.
        JsonNode changes = read(get("/api/account/admin/audit?kind=accounts", "Authorization", "Bearer " + admin));
        assertThat(changes.get("items").toString()).contains("account.user_updated", "\"previousRole\":\"candidate\"");
        JsonNode refused = read(get("/api/account/admin/audit?kind=denied", "Authorization", "Bearer " + admin));
        assertThat(refused.get("items").get(0).get("details").get("reason").asString()).isEqualTo("disabled");
        assertThat(refused.toString()).doesNotContain("un-mot-de-passe-long");
        assertThat(get("/api/account/admin/audit?kind=nope", "Authorization", "Bearer " + admin).statusCode())
                .isEqualTo(400);

        String adminId = claims(admin).get("sub").asString();
        assertThat(patch("/api/account/admin/users/" + adminId, json("role", "candidate"),
                "Authorization", "Bearer " + admin).statusCode()).isEqualTo(409);
        assertThat(patch("/api/account/admin/users/" + userId, json("role", "owner"),
                "Authorization", "Bearer " + admin).statusCode()).isEqualTo(400);
    }

    @Test
    void wrongPasswordAndUnknownEmailGetTheSameAnswer() {
        HttpResponse<String> wrongPassword = post("/api/account/auth/login",
                json("email", ADMIN_EMAIL, "password", "pas-le-bon-mot-de-passe"));
        HttpResponse<String> unknown = post("/api/account/auth/login",
                json("email", "personne@example.test", "password", "pas-le-bon-mot-de-passe"));

        assertThat(wrongPassword.statusCode()).isEqualTo(401);
        assertThat(unknown.statusCode()).isEqualTo(401);
        assertThat(wrongPassword.body()).isEqualTo(unknown.body());
        assertThat(sessionCookie(wrongPassword)).isEmpty();
    }

    @Test
    void theUserChangesTheirNameAndPassword() {
        String first = register("salma@example.test", "un-mot-de-passe-long");
        String other = login("salma@example.test", "un-mot-de-passe-long");
        String bearer = "Bearer " + tokenFor(first, "account");

        HttpResponse<String> saved = put("/api/account/me", json("displayName", "  Salma B. ", "locale", "en"), "Authorization", bearer);
        assertThat(saved.statusCode()).isEqualTo(200);
        assertThat(read(saved).get("displayName").asString()).isEqualTo("Salma B.");
        assertThat(read(saved).get("locale").asString()).isEqualTo("en");
        assertThat(put("/api/account/me", json("displayName", " ", "locale", "fr"), "Authorization", bearer).statusCode()).isEqualTo(400);

        HttpResponse<String> wrong = post("/api/account/me/password", json("current", "pas-le-bon-mot", "next", "un-autre-mot-de-passe"),
                "Authorization", bearer);
        assertThat(wrong.statusCode()).isEqualTo(400);
        assertThat(read(wrong).get("error").asString()).isEqualTo("wrong_password");
        assertThat(post("/api/account/me/password", json("current", "un-mot-de-passe-long", "next", "court"), "Authorization", bearer)
                .statusCode()).isEqualTo(400);

        HttpResponse<String> changed = post("/api/account/me/password", json("current", "un-mot-de-passe-long", "next", "un-autre-mot-de-passe"),
                "Authorization", bearer);
        assertThat(changed.statusCode()).isEqualTo(200);
        String fresh = sessionCookie(changed).orElseThrow();
        assertThat(exchange(other, "account", INTERNAL_KEY).statusCode()).as("other sessions closed").isEqualTo(401);
        assertThat(exchange(first, "account", INTERNAL_KEY).statusCode()).isEqualTo(401);
        assertThat(exchange(fresh, "account", INTERNAL_KEY).statusCode()).isEqualTo(200);
        assertThat(post("/api/account/auth/login", json("email", "salma@example.test", "password", "un-mot-de-passe-long")).statusCode())
                .isEqualTo(401);
        login("salma@example.test", "un-autre-mot-de-passe");
    }

    @Test
    void aCandidateClosesTheirAccountWithTheWordAndThePassword() {
        // Made through the service: the sign-up limit per address is shared by every test.
        String first = auth.register("yasmine@example.test", "un-mot-de-passe-long", "Yasmine").sessionToken();
        String other = login("yasmine@example.test", "un-mot-de-passe-long");
        String bearer = "Bearer " + tokenFor(first, "account");
        UUID id = UUID.fromString(claims(tokenFor(first, "account")).get("sub").asString());
        // A paid order of hers: the books keep it, without her.
        UUID order = rls.asSystem(() -> jdbc.queryForObject("""
                insert into payments.orders (user_id, kind, pass_days, title, amount_millimes, status, expires_at, paid_at)
                values (?, 'pass', 30, 'Pass Coach 30 jours', 30000, 'paid', now() + interval '1 hour', now()) returning id""",
                UUID.class, id));

        HttpResponse<String> noWord = post("/api/account/me/close", json("confirm", "oui", "password", "un-mot-de-passe-long"),
                "Authorization", bearer);
        assertThat(noWord.statusCode()).isEqualTo(400);
        assertThat(read(noWord).get("error").asString()).isEqualTo("wrong_word");
        HttpResponse<String> wrong = post("/api/account/me/close", json("confirm", "FERMER", "password", "pas-le-bon-mot"),
                "Authorization", bearer);
        assertThat(wrong.statusCode()).isEqualTo(400);
        assertThat(read(wrong).get("error").asString()).isEqualTo("wrong_password");
        assertThat(post("/api/account/me/close", json("confirm", "FERMER"), "Authorization", bearer).statusCode())
                .as("a password account needs its password").isEqualTo(400);
        assertThat(post("/api/account/me/close", json("confirm", "FERMER", "password", "un-mot-de-passe-long")).statusCode())
                .as("signed out").isEqualTo(401);

        HttpResponse<String> closed = post("/api/account/me/close", json("confirm", " fermer ", "password", "un-mot-de-passe-long"),
                "Authorization", bearer);
        assertThat(closed.statusCode()).as(closed.body()).isEqualTo(204);
        assertThat(setCookie(closed, "nr_session")).hasValueSatisfying(c -> assertThat(c).contains("Max-Age=0"));

        // Every session is gone, the account too; the order stays without her.
        assertThat(exchange(first, "account", INTERNAL_KEY).statusCode()).isEqualTo(401);
        assertThat(exchange(other, "account", INTERNAL_KEY).statusCode()).isEqualTo(401);
        assertThat(post("/api/account/auth/login", json("email", "yasmine@example.test", "password", "un-mot-de-passe-long"))
                .statusCode()).isEqualTo(401);
        assertThat(rls.asSystem(() -> jdbc.queryForObject("select count(*) from accounts.users where id = ?", Integer.class, id)))
                .isZero();
        assertThat(rls.asSystem(() -> jdbc.queryForObject("select user_id is null from payments.orders where id = ?",
                Boolean.class, order))).isTrue();
        // career, coach and ai hear it; the event carries the id only.
        String event = rls.asSystem(() -> jdbc.queryForObject(
                "select payload::text from platform.outbox where type = 'account.user_deleted' and payload->>'userId' = ?",
                String.class, id.toString()));
        assertThat(event).doesNotContain("yasmine");

        String admin = tokenFor(login(ADMIN_EMAIL, ADMIN_PASSWORD), "account");
        JsonNode journal = read(get("/api/account/admin/audit?kind=accounts", "Authorization", "Bearer " + admin));
        assertThat(journal.get("items").toString()).contains("account.deleted", "\"by\":\"self\"", "\"sessions\":2");
        // The same e-mail can start again from nothing.
        assertThat(auth.findIdByEmail("yasmine@example.test")).isEmpty();
        auth.register("yasmine@example.test", "un-mot-de-passe-long", "Yasmine");
    }

    @Test
    void aGoogleAccountClosesWithTheWordAndLosesItsSignIn() {
        UUID id = auth.registerExternal("karim@example.test", "Karim", "google");
        rls.asSystem(() -> jdbc.update("insert into accounts.identities (provider, subject, user_id, email) values ('google', 'g-karim', ?, ?)",
                id, "karim@example.test"));
        String session = auth.openExternal(id, "google").sessionToken();
        String bearer = "Bearer " + tokenFor(session, "account");

        assertThat(read(post("/api/account/me/close", json("confirm", "non"), "Authorization", bearer)).get("error").asString())
                .isEqualTo("wrong_word");
        assertThat(post("/api/account/me/close", json("confirm", "FERMER"), "Authorization", bearer).statusCode()).isEqualTo(204);
        assertThat(exchange(session, "account", INTERNAL_KEY).statusCode()).isEqualTo(401);
        assertThat(rls.asSystem(() -> jdbc.queryForObject("select count(*) from accounts.identities where subject = 'g-karim'",
                Integer.class))).as("the Google sign-in is unlinked").isZero();

        // An admin is closed by another admin, not here.
        String admin = "Bearer " + tokenFor(login(ADMIN_EMAIL, ADMIN_PASSWORD), "account");
        HttpResponse<String> refused = post("/api/account/me/close", json("confirm", "FERMER", "password", ADMIN_PASSWORD),
                "Authorization", admin);
        assertThat(refused.statusCode()).isEqualTo(409);
        assertThat(read(refused).get("error").asString()).isEqualTo("admin_account");
    }

    @Test
    void signOutEndsTheSession() {
        String session = register("lina@example.test", "un-mot-de-passe-long");

        HttpResponse<String> response = post("/api/account/auth/logout", null, "Cookie", "nr_session=" + session);

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(setCookie(response, "nr_session")).hasValueSatisfying(c -> assertThat(c).contains("Max-Age=0"));
        assertThat(exchange(session, "account", INTERNAL_KEY).statusCode()).isEqualTo(401);
    }

    @Test
    void badInputIsRefusedWithFieldMessages() {
        HttpResponse<String> response = post("/api/account/auth/register",
                json("email", "pas-un-email", "password", "court", "displayName", ""));

        assertThat(response.statusCode()).isEqualTo(400);
        JsonNode body = read(response);
        assertThat(body.get("error").asString()).isEqualTo("invalid");
        assertThat(body.get("fields").has("email")).isTrue();
        assertThat(body.get("fields").has("password")).isTrue();
        assertThat(body.get("fields").has("displayName")).isTrue();
        assertThat(post("/api/account/auth/register", json("email", ADMIN_EMAIL, "password", "un-mot-de-passe-long",
                "displayName", "Copie")).statusCode()).isEqualTo(409);
    }

    @Test
    void rowLevelSecurityKeepsAccountsApart() {
        UUID amine = UUID.fromString(claims(tokenFor(register("amine@example.test", "un-mot-de-passe-long"), "account"))
                .get("sub").asString());
        UUID other = UUID.fromString(claims(tokenFor(register("rania@example.test", "un-mot-de-passe-long"), "account"))
                .get("sub").asString());
        Actor asAmine = Actor.of(amine, Role.CANDIDATE);

        Integer visible = ActorContext.callAs(asAmine, () ->
                jdbc.queryForObject("select count(*) from accounts.users", Integer.class));
        assertThat(visible).isEqualTo(1);
        Integer anonymous = ActorContext.callAs(Actor.ANONYMOUS, () ->
                jdbc.queryForObject("select count(*) from accounts.users", Integer.class));
        assertThat(anonymous).isZero();
        Integer sessions = ActorContext.callAs(asAmine, () ->
                jdbc.queryForObject("select count(*) from accounts.sessions", Integer.class));
        assertThat(sessions).isZero();

        int changed = ActorContext.callAs(asAmine, () ->
                jdbc.update("update accounts.users set display_name = 'x' where id = ?", other));
        assertThat(changed).isZero();
        assertThatThrownBy(() -> ActorContext.runAs(asAmine, () ->
                jdbc.update("update accounts.users set role = 'admin' where id = ?", amine)))
                .hasMessageContaining("only an admin");
        Integer audit = ActorContext.callAs(asAmine, () ->
                jdbc.queryForObject("select count(*) from audit.events", Integer.class));
        assertThat(audit).isZero();
    }

    @Test
    void jwksPublishesOnlyThePublicKey() {
        HttpResponse<String> response = get("/internal/jwks");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode key = read(response).get("keys").get(0);
        assertThat(key.get("kty").asString()).isEqualTo("EC");
        assertThat(key.get("crv").asString()).isEqualTo("P-256");
        assertThat(key.has("kid")).isTrue();
        assertThat(key.has("d")).isFalse();
        assertThat(get("/actuator/health/readiness").statusCode()).isEqualTo(200);
        assertThat(get("/internal/anything").statusCode()).isEqualTo(401);
    }
}
