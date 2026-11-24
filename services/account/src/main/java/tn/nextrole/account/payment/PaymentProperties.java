package tn.nextrole.account.payment;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Konnect, sandbox only (« Aucun paiement réel »). The user creates the demo account and puts the
 * key and the wallet id in {@code .env}; without them, payments answer 503 and the rest works.
 * Going live is a code change, on purpose: no setting here can reach the production API.
 *
 * @param konnectBaseUrl    the sandbox API, {@code https://api.sandbox.konnect.network/api/v2}
 * @param konnectApiKey     header {@code x-api-key}; never logged, never sent to the browser
 * @param konnectWalletId   the wallet that receives the payments
 * @param publicBaseUrl     where the payer's browser comes back (Konnect's webhook redirect)
 * @param coachUrl          coach, for the booking a payment is for
 * @param commissionPercent nextrole's share of a coach session (to validate with the user)
 * @param lifespan          how long a Konnect payment page stays open
 */
@ConfigurationProperties("nextrole.payments")
public record PaymentProperties(
        @DefaultValue("https://api.sandbox.konnect.network/api/v2") String konnectBaseUrl,
        String konnectApiKey,
        String konnectWalletId,
        @DefaultValue("http://localhost:3400") String publicBaseUrl,
        @DefaultValue("http://coach:8080") String coachUrl,
        @DefaultValue("15") int commissionPercent,
        @DefaultValue("30m") Duration lifespan) {

    public static final String SANDBOX = "https://api.sandbox.konnect.network/api/v2";
    private static final String SANDBOX_HOST = "api.sandbox.konnect.network";
    /** The sandbox, and a stub on this machine for the tests. */
    private static final Set<String> HOSTS = Set.of(SANDBOX_HOST, "localhost", "127.0.0.1");

    public PaymentProperties {
        konnectBaseUrl = blank(konnectBaseUrl) ? SANDBOX : konnectBaseUrl.strip().replaceAll("/+$", "");
        publicBaseUrl = blank(publicBaseUrl) ? "http://localhost:3400" : publicBaseUrl.strip().replaceAll("/+$", "");
        if (commissionPercent < 0 || commissionPercent > 50) {
            throw new IllegalStateException("nextrole.payments.commission-percent must be between 0 and 50");
        }
        if (lifespan == null || lifespan.toMinutes() < 5 || lifespan.toMinutes() > 120) {
            throw new IllegalStateException("nextrole.payments.lifespan must be between 5 and 120 minutes");
        }
    }

    /** Null when payments can run; otherwise why not, for the logs (never a key). */
    public String problem() {
        if (blank(konnectApiKey) || blank(konnectWalletId)) {
            return "KONNECT_API_KEY and KONNECT_WALLET_ID are not set in .env";
        }
        URI uri;
        try {
            uri = URI.create(konnectBaseUrl);
        } catch (IllegalArgumentException e) {
            return "KONNECT_BASE_URL is not a URL";
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!HOSTS.contains(host)) {
            return "KONNECT_BASE_URL must be the Konnect sandbox (" + SANDBOX + "): no real payment";
        }
        if (SANDBOX_HOST.equals(host) && !"https".equals(uri.getScheme())) {
            return "KONNECT_BASE_URL must use https";
        }
        return null;
    }

    public boolean ready() {
        return problem() == null;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
