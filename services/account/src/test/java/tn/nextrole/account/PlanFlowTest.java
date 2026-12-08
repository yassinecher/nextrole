package tn.nextrole.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/** Plans Free, Pro, Premium: billing is off, so Free is the only active plan and everybody is on it. */
class PlanFlowTest extends AccountIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    tn.nextrole.platform.db.Rls rls;

    private long count(String sql, Object... args) {
        return rls.asSystem(() -> jdbc.queryForObject(sql, Long.class, args));
    }

    private JsonNode plan(JsonNode plans, String code) {
        for (JsonNode p : plans) {
            if (p.get("code").asString().equals(code)) {
                return p;
            }
        }
        throw new AssertionError("no plan " + code);
    }

    private static String limits(int chat) {
        return "{\"chatPerDay\":" + chat + ",\"interviewsPerMonth\":6,\"voiceMinutesDay\":20,\"voiceMinutesWeek\":35,"
                + "\"voiceMinutesMonth\":60,\"voiceSessionMinutes\":15,\"cvAnalysesMonth\":10,\"cvGenerationsMonth\":5,"
                + "\"matchesPerDay\":50,\"tokensDay\":400000,\"tokensWeek\":1200000}";
    }

    @Test
    void everybodyIsOnFreeAndPaidPlansStayOff() {
        String session = registerFrom("10.9.8.7", "forfait-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test", "un-mot-de-passe-long");
        String candidate = tokenFor(session, "account");
        String admin = tokenFor(login(ADMIN_EMAIL, ADMIN_PASSWORD), "account");
        String userId = claims(candidate).get("sub").asString();

        // The candidate sees the plans, is on Free, and billing is off: no price to pay, no way to change.
        HttpResponse<String> mine = get("/api/account/plans", "Authorization", "Bearer " + candidate);
        assertThat(mine.statusCode()).as(mine.body()).isEqualTo(200);
        JsonNode catalog = read(mine);
        assertThat(catalog.get("current").asString()).isEqualTo("free");
        assertThat(catalog.get("billingEnabled").asBoolean()).isFalse();
        JsonNode plans = catalog.get("plans");
        assertThat(plan(plans, "free").get("status").asString()).isEqualTo("active");
        assertThat(plan(plans, "pro").get("status").asString()).isEqualTo("disabled");
        assertThat(plan(plans, "premium").get("status").asString()).isEqualTo("disabled");
        JsonNode free = plan(plans, "free").get("limits");
        // One budget of tokens per day and per week (V9); the counts per feature are empty caps
        assertThat(free.get("tokensDay").asInt()).isEqualTo(100000);
        assertThat(free.get("tokensWeek").asInt()).isEqualTo(300000);
        assertThat(free.get("interviewsPerMonth").asInt()).isEqualTo(2);
        assertThat(free.get("voiceSessionMinutes").asInt()).isEqualTo(10);
        assertThat(free.get("chatPerDay").isNull()).isTrue();
        assertThat(free.get("voiceMinutesDay").isNull()).isTrue();
        assertThat(free.get("cvGenerationsMonth").isNull()).isTrue();
        assertThat(plan(plans, "premium").get("limits").get("tokensWeek").asInt()).isEqualTo(3000000);
        // TND, in millimes, per country: 19,9 / 54 / 199 and 39,9 / 108 / 399.
        assertThat(plan(plans, "pro").get("prices").toString())
                .contains("\"country\":\"TN\"", "\"currency\":\"TND\"", "\"period\":\"month\",\"amountMinor\":19900",
                        "\"period\":\"quarter\",\"amountMinor\":54000", "\"period\":\"year\",\"amountMinor\":199000");
        assertThat(plan(plans, "premium").get("prices").toString())
                .contains("\"amountMinor\":39900", "\"amountMinor\":108000", "\"amountMinor\":399000");
        assertThat(count("select count(*) from accounts.users where id = ?::uuid and plan = 'free'", userId)).isEqualTo(1);

        // Only an admin reads and changes them.
        assertThat(get("/api/account/admin/plans", "Authorization", "Bearer " + candidate).statusCode()).isEqualTo(403);
        assertThat(put("/api/account/admin/plans/pro", "{\"status\":\"active\"}", "Authorization", "Bearer " + candidate)
                .statusCode()).isEqualTo(403);
        HttpResponse<String> adminView = get("/api/account/admin/plans", "Authorization", "Bearer " + admin);
        assertThat(adminView.statusCode()).isEqualTo(200);
        assertThat(read(adminView).get("members").get("free").asLong()).isGreaterThanOrEqualTo(2);

        // Billing off: a paid plan cannot be turned on, Free cannot be turned off, nobody moves to a paid plan.
        HttpResponse<String> on = put("/api/account/admin/plans/pro", "{\"status\":\"active\"}", "Authorization", "Bearer " + admin);
        assertThat(on.statusCode()).isEqualTo(409);
        assertThat(on.body()).contains("billing_disabled");
        assertThat(put("/api/account/admin/plans/free", "{\"status\":\"disabled\"}", "Authorization", "Bearer " + admin)
                .statusCode()).isEqualTo(409);
        HttpResponse<String> move = put("/api/account/admin/users/" + userId + "/plan", "{\"plan\":\"premium\"}",
                "Authorization", "Bearer " + admin);
        assertThat(move.statusCode()).isEqualTo(409);
        assertThat(count("select count(*) from accounts.users where plan <> 'free'")).isZero();

        // Prices and limits are the admin's to set; the change is in the journal and goes to ai (outbox).
        long events = count("select count(*) from platform.outbox where type = 'account.plan_updated'");
        HttpResponse<String> changed = put("/api/account/admin/plans/pro",
                "{\"limits\":" + limits(90) + ",\"prices\":[{\"country\":\"TN\",\"currency\":\"TND\",\"period\":\"month\",\"amountMinor\":21900}]}",
                "Authorization", "Bearer " + admin);
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
        JsonNode pro = read(changed);
        assertThat(pro.get("status").asString()).isEqualTo("disabled");
        assertThat(pro.get("limits").get("chatPerDay").asInt()).isEqualTo(90);
        assertThat(pro.get("limits").get("tokensDay").asInt()).isEqualTo(400000);
        assertThat(pro.get("prices").toString()).contains("\"amountMinor\":21900", "\"amountMinor\":54000");
        assertThat(count("select count(*) from platform.outbox where type = 'account.plan_updated'")).isEqualTo(events + 1);
        assertThat(count("select count(*) from audit.events where action = 'billing.plan_updated' and target_id = 'pro'"))
                .isGreaterThanOrEqualTo(1);
        // Bad values are refused; Free stays at 0.
        assertThat(put("/api/account/admin/plans/pro", "{\"limits\":" + limits(-1) + "}", "Authorization", "Bearer " + admin)
                .statusCode()).isEqualTo(400);
        assertThat(put("/api/account/admin/plans/free",
                "{\"prices\":[{\"country\":\"TN\",\"currency\":\"TND\",\"period\":\"month\",\"amountMinor\":1000}]}",
                "Authorization", "Bearer " + admin).statusCode()).isEqualTo(400);

        // Free can be given again (it is active): the event tells ai.
        long moved = count("select count(*) from platform.outbox where type = 'account.user_plan_changed'");
        assertThat(put("/api/account/admin/users/" + userId + "/plan", "{\"plan\":\"free\"}", "Authorization", "Bearer " + admin)
                .statusCode()).isEqualTo(204);
        assertThat(count("select count(*) from platform.outbox where type = 'account.user_plan_changed'")).isEqualTo(moved + 1);
    }
}
