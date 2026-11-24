package tn.nextrole.platform;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param appBaseUrl       where the web app is served (redirects after a payment)
 * @param cookieSecure     Secure flag on cookies: true everywhere except plain-http local dev
 * @param openRegistration anyone may create an account
 * @param storageDir       recordings and uploads, outside any web root
 * @param keyEncryptionKey AES-256-GCM key (base64, 32 bytes) for the AI provider keys
 */
@ConfigurationProperties("nextrole")
public record PlatformProperties(
        String appBaseUrl,
        boolean cookieSecure,
        boolean openRegistration,
        String storageDir,
        String keyEncryptionKey) {
}
