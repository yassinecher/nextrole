package tn.nextrole.account;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param cookieSecure     Secure flag on the session cookie: true everywhere except plain-http local runs
 * @param openRegistration anyone may create an account
 * @param verifyEmail      a new account opens with a code sent to its address; only where e-mails really leave (Brevo)
 * @param sessionTtl       how long a session cookie lasts
 * @param tokenTtl         how long an internal token lasts
 * @param audiences        the services an internal token can be made for
 * @param internalApiKey   shared with the gateway for {@code /internal/sessions/exchange}
 * @param jwtPrivateKey    EC P-256 private key, PKCS#8 DER in base64 (from .env)
 * @param jwtPublicKey     the matching public key, X.509 DER in base64
 * @param seed             accounts created at start-up when they do not exist (local only)
 */
@ConfigurationProperties("nextrole.account")
public record AccountProperties(
        @DefaultValue("true") boolean cookieSecure,
        @DefaultValue("false") boolean openRegistration,
        @DefaultValue("true") boolean verifyEmail,
        @DefaultValue("30d") Duration sessionTtl,
        @DefaultValue("5m") Duration tokenTtl,
        @DefaultValue({"account", "ai", "coach", "career"}) List<String> audiences,
        String internalApiKey,
        String jwtPrivateKey,
        String jwtPublicKey,
        @DefaultValue Seed seed) {

    public AccountProperties {
        if (internalApiKey == null || internalApiKey.length() < 32) {
            throw new IllegalStateException("INTERNAL_API_KEY must be set, 32 characters at least (node scripts/make-env.mjs)");
        }
        if (jwtPrivateKey == null || jwtPrivateKey.isBlank() || jwtPublicKey == null || jwtPublicKey.isBlank()) {
            throw new IllegalStateException("JWT_PRIVATE_KEY and JWT_PUBLIC_KEY must be set (node scripts/make-env.mjs)");
        }
        audiences = List.copyOf(audiences);
    }

    public record Seed(
            boolean enabled,
            String adminEmail,
            String adminPassword,
            String candidateEmail,
            String candidatePassword,
            String coachEmail,
            String coachPassword) {
    }
}
