package tn.nextrole.account.payment;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tn.nextrole.platform.web.ServiceClients;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The two Konnect calls nextrole needs (docs.konnect.network, API v2, read on 2026-11-24): start a
 * payment, then read it. Nothing about the payer is sent: no name, e-mail or phone, and
 * {@code checkoutForm} stays off. The API key travels in {@code x-api-key} and is never logged.
 */
@Component
class KonnectClient {

    /** {@code payUrl}: the Konnect page the payer goes to; {@code paymentRef}: the id to read it back. */
    record Started(String payUrl, String paymentRef) {
    }

    /** What Konnect says about a payment; only {@code status = completed} means paid. */
    record Payment(String status, Long amount, String token, String orderId, OffsetDateTime expiresAt) {

        boolean completed() {
            return "completed".equals(status);
        }
    }

    static final Pattern REF = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final PaymentProperties properties;
    private final RestClient http;
    private final JsonMapper json;

    KonnectClient(PaymentProperties properties, JsonMapper json) {
        this.properties = properties;
        this.json = json;
        this.http = ServiceClients.create(properties.konnectBaseUrl(), Duration.ofSeconds(15));
    }

    /**
     * {@code POST /payments/init-payment}. The webhook gets {@code ?payment_ref=} and, not being
     * silent, is where Konnect sends the payer's browser back.
     */
    Started start(UUID orderId, int amountMillimes, String description, int lifespanMinutes, String webhook) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("receiverWalletId", properties.konnectWalletId());
        body.put("token", "TND");
        body.put("amount", amountMillimes);
        body.put("type", "immediate");
        body.put("description", description);
        body.put("acceptedPaymentMethods", List.of("bank_card", "wallet", "e-DINAR"));
        body.put("lifespan", lifespanMinutes);
        body.put("checkoutForm", false);
        body.put("addPaymentFeesToAmount", false);
        body.put("orderId", orderId.toString());
        body.put("webhook", webhook);
        body.put("theme", "light");
        String answer = http.post().uri("/payments/init-payment")
                .header("x-api-key", properties.konnectApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(json.writeValueAsString(body))
                .retrieve()
                .body(String.class);
        JsonNode node = answer == null ? null : json.readTree(answer);
        String payUrl = text(node, "payUrl");
        String ref = text(node, "paymentRef");
        if (payUrl == null || !safeUrl(payUrl) || payUrl.length() > 500 || ref == null || !REF.matcher(ref).matches()) {
            throw new IllegalStateException("Konnect answered without a usable payUrl and paymentRef");
        }
        return new Started(payUrl, ref);
    }

    /** {@code GET /payments/:paymentId}. */
    Payment payment(String paymentRef) {
        if (!REF.matcher(paymentRef).matches()) {
            throw new IllegalArgumentException("Bad payment reference");
        }
        String answer = http.get().uri("/payments/{id}", paymentRef)
                .header("x-api-key", properties.konnectApiKey())
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(String.class);
        JsonNode root = answer == null ? null : json.readTree(answer);
        JsonNode p = root == null ? null : root.get("payment");
        if (p == null || !p.isObject()) {
            throw new IllegalStateException("Konnect answered without a payment");
        }
        JsonNode amount = p.get("amount");
        return new Payment(text(p, "status"), amount != null && amount.isNumber() ? amount.asLong() : null,
                text(p, "token"), text(p, "orderId"), date(text(p, "expirationDate")));
    }

    /** The page the browser is sent to: Konnect's https page, or the local stub of the tests. */
    private static boolean safeUrl(String url) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            return host != null && ("https".equals(uri.getScheme())
                    || ("http".equals(uri.getScheme()) && ("localhost".equals(host) || "127.0.0.1".equals(host))));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static OffsetDateTime date(String value) {
        if (value == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeParseException e) {
            try {
                return Instant.parse(value).atOffset(ZoneOffset.UTC);
            } catch (DateTimeParseException ignored) {
                return null;
            }
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }
}
