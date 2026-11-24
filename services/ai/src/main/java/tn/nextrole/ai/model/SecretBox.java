package tn.nextrole.ai.model;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Seals the providers' API keys with AES-256-GCM. The provider id is the associated data: a sealed
 * key copied onto another provider does not open. The key itself is never logged nor sent back.
 */
public final class SecretBox {

    private static final int IV = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public SecretBox(String base64Key) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("KEY_ENCRYPTION_KEY must be 32 bytes in base64", e);
        }
        if (raw.length != 32) {
            throw new IllegalStateException("KEY_ENCRYPTION_KEY must be 32 bytes in base64");
        }
        this.key = new SecretKeySpec(raw, "AES");
        Arrays.fill(raw, (byte) 0);
    }

    public byte[] seal(String secret, UUID owner) {
        try {
            byte[] iv = new byte[IV];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(owner.toString().getBytes(StandardCharsets.US_ASCII));
            byte[] sealed = cipher.doFinal(secret.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(IV + sealed.length).put(iv).put(sealed).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not seal a key", e);
        }
    }

    public String open(byte[] sealed, UUID owner) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, sealed, 0, IV));
            cipher.updateAAD(owner.toString().getBytes(StandardCharsets.US_ASCII));
            return new String(cipher.doFinal(sealed, IV, sealed.length - IV), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | RuntimeException e) {
            throw new IllegalStateException("A sealed key does not open (KEY_ENCRYPTION_KEY changed?)", e);
        }
    }

    /** « nvapi-••••3f9a »: the start before the first dash, and the last 4 characters. */
    public static String hint(String secret) {
        String end = secret.length() > 8 ? secret.substring(secret.length() - 4) : "";
        int dash = secret.indexOf('-');
        String start = dash > 0 && dash <= 6 ? secret.substring(0, dash + 1) : "";
        return start + "••••" + end;
    }
}
