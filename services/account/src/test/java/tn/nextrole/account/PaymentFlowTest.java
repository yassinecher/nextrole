package tn.nextrole.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tn.nextrole.account.payment.PaymentProperties;
import tn.nextrole.account.user.AuthService;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Konnect sandbox payments against the local stub: passes, coach sessions, refunds, earnings. */
class PaymentFlowTest extends AccountIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    List<EventHandler> handlers;
    @Autowired
    Rls rls;
    @Autowired
    AuthService auth;

    @Test
    void aPassIsPaidOnceAndCoachIsToldOnce() {
        String token = tokenFor(account("pass-buyer@example.test", "un-mot-de-passe-long"), "account");
        String userId = claims(token).get("sub").asString();

        JsonNode passes = read(get("/api/account/payments/passes", auth(token)));
        assertThat(passes.get("ready").asBoolean()).isTrue();
        assertThat(passes.get("passes").size()).isEqualTo(3);

        HttpResponse<String> started = post("/api/account/payments", "{\"kind\":\"pass\",\"days\":30}", auth(token));
        assertThat(started.statusCode()).isEqualTo(201);
        String orderId = read(started).get("orderId").asString();
        String payUrl = read(started).get("payUrl").asString();
        String ref = payUrl.substring(payUrl.lastIndexOf('/') + 1);

        JsonNode sent = KONNECT.initBodies.get(ref);
        assertThat(sent.get("amount").asInt()).as("39 DT in millimes").isEqualTo(39_000);
        assertThat(sent.get("token").asString()).isEqualTo("TND");
        assertThat(sent.get("receiverWalletId").asString()).isEqualTo(KonnectStub.WALLET);
        assertThat(sent.get("orderId").asString()).isEqualTo(orderId);
        assertThat(sent.get("webhook").asString()).endsWith("/api/account/payments/konnect/return");
        assertThat(sent.has("email") || sent.has("firstName") || sent.has("lastName") || sent.has("phoneNumber"))
                .as("nothing about the payer goes to Konnect").isFalse();

        assertThat(read(post("/api/account/payments", "{\"kind\":\"pass\",\"days\":30}", auth(token))).get("orderId").asString())
                .as("a second click reuses the open page").isEqualTo(orderId);
        assertThat(post("/api/account/payments", "{\"kind\":\"pass\",\"days\":12}", auth(token)).statusCode()).isEqualTo(400);
        assertThat(read(get("/api/account/payments/" + orderId, auth(token))).get("status").asString()).isEqualTo("pending");

        String other = tokenFor(account("someone-else@example.test", "un-mot-de-passe-long"), "account");
        assertThat(get("/api/account/payments/" + orderId, auth(other)).statusCode()).as("another person's order").isEqualTo(404);

        KONNECT.complete(ref);
        HttpResponse<String> back = get("/api/account/payments/konnect/return?payment_ref=" + ref);
        assertThat(back.statusCode()).isEqualTo(302);
        assertThat(back.headers().firstValue("Location")).hasValue("/paiement/retour?commande=" + orderId);
        get("/api/account/payments/konnect/return?payment_ref=" + ref);

        JsonNode order = read(get("/api/account/payments/" + orderId, auth(token)));
        assertThat(order.get("status").asString()).isEqualTo("paid");
        assertThat(order.get("payUrl").isNull()).isTrue();
        assertThat(outbox(Event.Types.PASS_ACTIVATED, orderId)).as("one event, whatever the returns").isEqualTo(1);
        JsonNode event = JSON.readTree(rls.asSystem(() -> jdbc.queryForObject(
                "select payload::text from platform.outbox where type = ? and payload->>'orderId' = ?", String.class,
                Event.Types.PASS_ACTIVATED, orderId)));
        assertThat(event.get("userId").asString()).isEqualTo(userId);
        assertThat(event.get("days").asInt()).isEqualTo(30);

        assertThat(get("/api/account/payments/konnect/return?payment_ref=nope").headers().firstValue("Location"))
                .hasValue("/paiement/retour?erreur=introuvable");
    }

    @Test
    void aSessionIsPaidAtTheCoachPriceAndARefundIsVirtual() {
        String coachSession = account("coach-earner@example.test", "un-mot-de-passe-long");
        String coachId = claims(tokenFor(coachSession, "account")).get("sub").asString();
        makeCoach(coachId);
        String coachToken = tokenFor(coachSession, "account");
        String token = tokenFor(account("session-buyer@example.test", "un-mot-de-passe-long"), "account");
        String me = claims(token).get("sub").asString();

        UUID kept = booking(me, coachId, 60_000, OffsetDateTime.now());
        UUID declined = booking(me, coachId, 80_000, OffsetDateTime.now());
        UUID late = booking(me, coachId, 60_000, OffsetDateTime.now().minusMinutes(28));
        String stranger = tokenFor(account("stranger@example.test", "un-mot-de-passe-long"), "account");
        assertThat(post("/api/account/payments", session(kept), auth(stranger)).statusCode()).as("not their booking").isEqualTo(404);
        assertThat(post("/api/account/payments", session(late), auth(token)).statusCode()).as("too late").isEqualTo(409);
        assertThat(post("/api/account/payments", "{\"kind\":\"coach_session\"}", auth(token)).statusCode()).isEqualTo(400);

        String keptOrder = payAndConfirm(token, kept);
        String declinedOrder = payAndConfirm(token, declined);
        assertThat(outbox(Event.Types.COACH_SESSION_PAID, keptOrder)).isEqualTo(1);
        assertThat(post("/api/account/payments", session(kept), auth(token)).statusCode())
                .as("paid: coach no longer waits for a payment").isEqualTo(409);

        EventHandler refunds = handlers.stream().filter(h -> h.type().equals(Event.Types.BOOKING_REFUND_DUE)).findFirst().orElseThrow();
        Event refund = new Event(UUID.randomUUID(), Event.Types.BOOKING_REFUND_DUE, OffsetDateTime.now(), JSON.readTree(
                "{\"bookingId\":\"" + declined + "\",\"orderId\":\"" + declinedOrder + "\",\"userId\":\"" + me
                        + "\",\"amountMillimes\":80000,\"reason\":\"declined\"}"));
        rls.asSystem(() -> refunds.handle(refund));
        rls.asSystem(() -> refunds.handle(refund));
        assertThat(read(get("/api/account/payments/" + declinedOrder, auth(token))).get("status").asString()).isEqualTo("refunded");

        assertThat(get("/api/account/payments/earnings", auth(token)).statusCode()).as("candidates have no earnings").isEqualTo(403);
        JsonNode earnings = read(get("/api/account/payments/earnings", auth(coachToken)));
        assertThat(earnings.get("count").asInt()).isEqualTo(1);
        assertThat(earnings.get("paidMillimes").asInt()).isEqualTo(60_000);
        assertThat(earnings.get("commissionMillimes").asInt()).as("15 %").isEqualTo(9_000);
        assertThat(earnings.get("netMillimes").asInt()).isEqualTo(51_000);
        assertThat(earnings.get("refundedMillimes").asInt()).isEqualTo(80_000);
        assertThat(earnings.get("lines").size()).isEqualTo(2);
        assertThat(earnings.get("lines").get(0).get("client").asString()).isEqualTo("Test");
        assertThat(earnings.get("next").get("netMillimes").asInt()).isEqualTo(51_000);
    }

    @Test
    void aPromoCodeTakesItsShareAndAtAHundredPercentNoKonnect() {
        String admin = tokenFor(login(ADMIN_EMAIL, ADMIN_PASSWORD), "account");
        String token = tokenFor(account("coupon-user@example.test", "un-mot-de-passe-long"), "account");
        assertThat(post("/api/account/admin/coupons", "{\"percent\":100,\"maxUses\":2,\"days\":30}", auth(token)).statusCode())
                .as("admins only").isEqualTo(403);
        JsonNode free = read(post("/api/account/admin/coupons", "{\"code\":\"test-free\",\"percent\":100,\"maxUses\":1,\"days\":30,\"note\":\"tests\"}", auth(admin)));
        assertThat(free.get("code").asString()).isEqualTo("TEST-FREE");
        JsonNode half = read(post("/api/account/admin/coupons", "{\"percent\":50,\"maxUses\":5,\"days\":7}", auth(admin)));
        assertThat(half.get("code").asString()).startsWith("NR-");

        assertThat(read(get("/api/account/payments/coupons/test-free", auth(token))).get("percent").asInt()).isEqualTo(100);
        assertThat(get("/api/account/payments/coupons/NOPE-NOPE", auth(token)).statusCode()).isEqualTo(400);
        assertThat(post("/api/account/payments", "{\"kind\":\"pass\",\"days\":30,\"coupon\":\"NOPE-NOPE\"}", auth(token)).statusCode())
                .isEqualTo(400);

        int pages = KONNECT.initBodies.size();
        JsonNode started = read(post("/api/account/payments", "{\"kind\":\"pass\",\"days\":30,\"coupon\":\"test-free\"}", auth(token)));
        String orderId = started.get("orderId").asString();
        assertThat(started.get("payUrl").asString()).isEqualTo("/paiement/retour?commande=" + orderId);
        assertThat(KONNECT.initBodies.size()).as("no Konnect page for a free order").isEqualTo(pages);
        JsonNode order = read(get("/api/account/payments/" + orderId, auth(token)));
        assertThat(order.get("status").asString()).isEqualTo("paid");
        assertThat(order.get("amountMillimes").asInt()).isZero();
        assertThat(outbox(Event.Types.PASS_ACTIVATED, orderId)).isEqualTo(1);
        assertThat(post("/api/account/payments", "{\"kind\":\"pass\",\"days\":30,\"coupon\":\"TEST-FREE\"}", auth(token)).statusCode())
                .as("one use only").isEqualTo(400);

        String payUrl = read(post("/api/account/payments", "{\"kind\":\"pass\",\"days\":30,\"coupon\":\"" + half.get("code").asString() + "\"}",
                auth(token))).get("payUrl").asString();
        String ref = payUrl.substring(payUrl.lastIndexOf('/') + 1);
        assertThat(KONNECT.initBodies.get(ref).get("amount").asInt()).as("half of 39 DT").isEqualTo(19_500);

        JsonNode list = read(get("/api/account/admin/coupons", auth(admin)));
        assertThat(list.toString()).contains("TEST-FREE");
        assertThat(post("/api/account/admin/coupons/" + half.get("code").asString() + "/disable", "{}", auth(admin)).statusCode()).isEqualTo(204);
        assertThat(get("/api/account/payments/coupons/" + half.get("code").asString(), auth(token)).statusCode()).isEqualTo(400);
    }

    @Test
    void anAnswerAboutAnotherAmountIsNotAPayment() {
        String token = tokenFor(account("tamper@example.test", "un-mot-de-passe-long"), "account");
        String payUrl = read(post("/api/account/payments", "{\"kind\":\"pass\",\"days\":7}", auth(token))).get("payUrl").asString();
        String ref = payUrl.substring(payUrl.lastIndexOf('/') + 1);
        String orderId = KONNECT.initBodies.get(ref).get("orderId").asString();
        KONNECT.payments.get(ref).put("amount", 1);
        KONNECT.complete(ref);
        assertThat(read(get("/api/account/payments/" + orderId, auth(token))).get("status").asString()).isEqualTo("failed");
        assertThat(outbox(Event.Types.PASS_ACTIVATED, orderId)).isZero();
    }

    @Test
    void onlyTheSandboxCanBeCalled() {
        assertThat(new PaymentProperties(PaymentProperties.SANDBOX, "k", "w", null, null, 15, java.time.Duration.ofMinutes(30))
                .problem()).isNull();
        assertThat(new PaymentProperties("https://api.konnect.network/api/v2", "k", "w", null, null, 15,
                java.time.Duration.ofMinutes(30)).problem()).contains("no real payment");
        assertThat(new PaymentProperties("", "", "w", null, null, 15, java.time.Duration.ofMinutes(30)).problem())
                .contains("not set");
    }

    private String payAndConfirm(String token, UUID bookingId) {
        HttpResponse<String> started = post("/api/account/payments", session(bookingId), auth(token));
        assertThat(started.statusCode()).isEqualTo(201);
        String orderId = read(started).get("orderId").asString();
        String payUrl = read(started).get("payUrl").asString();
        String ref = payUrl.substring(payUrl.lastIndexOf('/') + 1);
        assertThat(KONNECT.initBodies.get(ref).get("amount").asInt())
                .isEqualTo(KONNECT.bookings.get(bookingId.toString()).get("priceMillimes").asInt());
        KONNECT.complete(ref);
        assertThat(get("/api/account/payments/konnect/return?payment_ref=" + ref).statusCode()).isEqualTo(302);
        assertThat(read(get("/api/account/payments/" + orderId, auth(token))).get("status").asString()).isEqualTo("paid");
        // coach now holds the booking as paid: it no longer waits for a payment.
        KONNECT.bookings.get(bookingId.toString()).put("status", "requested");
        return orderId;
    }

    /** Straight to the service: the sign-up page allows 10 an hour per address, and the other tests use them. */
    private String account(String email, String password) {
        return auth.register(email, password, "Test").sessionToken();
    }

    private UUID booking(String candidateId, String coachId, int price, OffsetDateTime createdAt) {
        UUID id = UUID.randomUUID();
        ObjectNode b = JSON.createObjectNode();
        b.put("id", id.toString());
        b.put("candidateId", candidateId);
        b.put("coachId", coachId);
        b.put("title", "Simulation d’entretien RH");
        b.put("priceMillimes", price);
        b.put("startsAt", OffsetDateTime.now().plusDays(2).toString());
        b.put("status", "awaiting_payment");
        b.put("createdAt", createdAt.toString());
        KONNECT.bookings.put(id.toString(), b);
        return id;
    }

    private void makeCoach(String userId) {
        EventHandler handler = handlers.stream().filter(h -> h.type().equals(Event.Types.COACH_STATUS_CHANGED)).findFirst().orElseThrow();
        rls.asSystem(() -> handler.handle(new Event(UUID.randomUUID(), Event.Types.COACH_STATUS_CHANGED, OffsetDateTime.now(),
                JSON.readTree("{\"userId\":\"" + userId + "\",\"status\":\"approved\"}"))));
    }

    private long outbox(String type, String orderId) {
        return rls.asSystem(() -> jdbc.queryForObject(
                "select count(*) from platform.outbox where type = ? and payload->>'orderId' = ?", Long.class, type, orderId));
    }

    private static String session(UUID bookingId) {
        return "{\"kind\":\"coach_session\",\"bookingId\":\"" + bookingId + "\"}";
    }

    private static String[] auth(String token) {
        return new String[]{"Authorization", "Bearer " + token};
    }
}
