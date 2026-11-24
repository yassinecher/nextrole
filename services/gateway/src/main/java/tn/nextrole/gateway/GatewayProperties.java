package tn.nextrole.gateway;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param accountUrl        where account answers inside the cluster
 * @param internalApiKey    shared with account for the session exchange
 * @param appOrigin         the web app's origin; other origins cannot send POST, PUT, PATCH or DELETE
 * @param cookieSecure      Secure flag on the CSRF cookie: true everywhere except plain-http local runs
 * @param services          the services behind {@code /api/{service}/**}; each gets its own token
 * @param requestsPerMinute per client address
 * @param sessionCacheTtl   how long a session check is reused (a sign-out elsewhere counts after this)
 */
@ConfigurationProperties("nextrole.gateway")
public record GatewayProperties(
        String accountUrl,
        String internalApiKey,
        String appOrigin,
        @DefaultValue("true") boolean cookieSecure,
        @DefaultValue({"account", "ai", "coach", "career"}) List<String> services,
        @DefaultValue("600") int requestsPerMinute,
        @DefaultValue("30s") Duration sessionCacheTtl) {

    public GatewayProperties {
        if (accountUrl == null || accountUrl.isBlank()) {
            throw new IllegalStateException("nextrole.gateway.account-url must be set");
        }
        if (internalApiKey == null || internalApiKey.length() < 32) {
            throw new IllegalStateException("INTERNAL_API_KEY must be set, 32 characters at least (node scripts/make-env.mjs)");
        }
        if (appOrigin == null || appOrigin.isBlank()) {
            throw new IllegalStateException("APP_BASE_URL must be set");
        }
        services = List.copyOf(services);
    }
}
