package tn.nextrole.account.mail;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * « Connecter Gmail »: the Google OAuth client of the sign-in (GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET) asks for one
 * more scope, {@code gmail.send}. Without the client or without {@code MAIL_TOKEN_KEY}, the feature stays hidden.
 * The URLs are Google's own, overridable for the tests only.
 *
 * @param tokenKey   MAIL_TOKEN_KEY: 32 bytes in base64; seals the refresh tokens
 * @param dailyLimit mails a person can send through their Gmail in one day (Tunis time), all purposes together
 */
@ConfigurationProperties("nextrole.account.gmail")
public record GmailProperties(
        String tokenKey,
        @DefaultValue("https://oauth2.googleapis.com/token") String tokenUrl,
        @DefaultValue("https://oauth2.googleapis.com/revoke") String revokeUrl,
        @DefaultValue("https://gmail.googleapis.com") String apiUrl,
        @DefaultValue("20") int dailyLimit) {

    public GmailProperties {
        tokenUrl = strip(tokenUrl);
        revokeUrl = strip(revokeUrl);
        apiUrl = strip(apiUrl);
        dailyLimit = dailyLimit < 1 ? 20 : Math.min(dailyLimit, 100);
    }

    public boolean keyed() {
        return tokenKey != null && !tokenKey.isBlank();
    }

    private static String strip(String url) {
        return url == null ? null : url.strip().replaceAll("/+$", "");
    }
}
