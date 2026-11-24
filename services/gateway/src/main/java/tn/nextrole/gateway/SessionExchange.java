package tn.nextrole.gateway;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Trades a session cookie for an internal token made for one service, at account. Answers are
 * kept 30 seconds (10 for an unknown session), keyed by the cookie's SHA-256, never the cookie.
 */
public class SessionExchange {

    /** account did not answer, or answered something unexpected: the gateway answers 503. */
    public static class AccountUnavailable extends RuntimeException {
        AccountUnavailable(String message) {
            super(message);
        }
    }

    record ExchangeResponse(String token, long expiresIn, UUID userId, String role) {
    }

    private record Entry(String token, long validUntil) {
    }

    private static final long UNKNOWN_SESSION_TTL_MS = 10_000;
    private static final long TOKEN_MARGIN_MS = 60_000;
    private static final int MAX_ENTRIES = 100_000;

    private final RestClient account;
    private final GatewayProperties properties;
    private final ConcurrentHashMap<String, Entry> cache = new ConcurrentHashMap<>();

    public SessionExchange(RestClient account, GatewayProperties properties) {
        this.account = account;
        this.properties = properties;
    }

    /** The token for {@code audience}, or empty when the session is unknown, expired or disabled. */
    public Optional<String> bearer(String session, String audience) {
        String key = hash(session) + "|" + audience;
        long now = System.currentTimeMillis();
        Entry cached = cache.get(key);
        if (cached != null && cached.validUntil() > now) {
            return Optional.ofNullable(cached.token());
        }
        Entry fresh = fetch(session, audience, now);
        if (cache.size() >= MAX_ENTRIES) {
            cache.entrySet().removeIf(e -> e.getValue().validUntil() <= now);
            if (cache.size() >= MAX_ENTRIES) {
                cache.clear();
            }
        }
        cache.put(key, fresh);
        return Optional.ofNullable(fresh.token());
    }

    /** After a sign-out, so this replica does not reuse the old answer. */
    public void evict(String session) {
        String prefix = hash(session) + "|";
        cache.keySet().removeIf(k -> k.startsWith(prefix));
    }

    private Entry fetch(String session, String audience, long now) {
        try {
            return account.post()
                    .uri("/internal/sessions/exchange")
                    .header("X-Internal-Key", properties.internalApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("token", session, "audience", audience))
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == 200) {
                            ExchangeResponse body = response.bodyTo(ExchangeResponse.class);
                            if (body == null || body.token() == null) {
                                throw new AccountUnavailable("account answered 200 without a token");
                            }
                            long keep = Math.min(properties.sessionCacheTtl().toMillis(),
                                    Math.max(0, body.expiresIn() * 1000 - TOKEN_MARGIN_MS));
                            return new Entry(body.token(), now + keep);
                        }
                        if (status == 401) {
                            return new Entry(null, now + UNKNOWN_SESSION_TTL_MS);
                        }
                        throw new AccountUnavailable("account answered " + status);
                    });
        } catch (RestClientException e) {
            throw new AccountUnavailable(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static String hash(String session) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(session.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
