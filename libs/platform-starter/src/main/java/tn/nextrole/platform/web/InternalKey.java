package tn.nextrole.platform.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * The key services share for {@code /internal/**} calls between them (never routed by the gateway).
 * Compared in constant time.
 */
public final class InternalKey {

    public static final String HEADER = "X-Internal-Key";

    private final byte[] key;

    public InternalKey(String key) {
        if (key == null || key.length() < 32) {
            throw new IllegalStateException("INTERNAL_API_KEY must be set, 32 characters at least (node scripts/make-env.mjs)");
        }
        this.key = key.getBytes(StandardCharsets.UTF_8);
    }

    public String value() {
        return new String(key, StandardCharsets.UTF_8);
    }

    public boolean matches(String presented) {
        return presented != null && MessageDigest.isEqual(key, presented.getBytes(StandardCharsets.UTF_8));
    }

    /** 403 unless the header carries the key. */
    public void require(String presented) {
        if (!matches(presented)) {
            throw ApiException.forbidden();
        }
    }
}
