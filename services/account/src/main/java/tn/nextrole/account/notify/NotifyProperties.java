package tn.nextrole.account.notify;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Notifications by e-mail and SMS. Nothing is paid by default: {@code log} only writes a line (no address, no
 * text) and keeps the notification in the app. Brevo is used only when the user puts its key in {@code .env}.
 *
 * @param emailProvider off | log | brevo
 * @param smsProvider   off | log | brevo (Brevo SMS uses paid credits: ask the user before turning it on)
 * @param brevoApiKey   header {@code api-key}; never logged, never sent to the browser
 * @param emailFrom     the sender address, a domain checked in Brevo
 * @param smsSender     the SMS sender name (11 characters at most)
 * @param publicBaseUrl links in e-mails
 * @param supportEmail  the mailbox for help and bugs, shown on the help pages; empty: the contact form only
 * @param contactEmail  the mailbox for coaches, partnerships and the rest; empty: the support one
 * @param dailyLimit    e-mails a day for nextrole itself (Brevo's free plan: 300, sent by everyone together)
 * @param realAddressesOnly never send to names that receive nothing ({@code .test}, {@code .example}…); off in the tests
 */
@ConfigurationProperties("nextrole.notify")
public record NotifyProperties(
        @DefaultValue("log") String emailProvider,
        @DefaultValue("off") String smsProvider,
        String brevoApiKey,
        @DefaultValue("https://api.brevo.com/v3") String brevoBaseUrl,
        String emailFrom,
        @DefaultValue("nextrole") String emailFromName,
        @DefaultValue("nextrole") String smsSender,
        @DefaultValue("http://localhost:3400") String publicBaseUrl,
        String supportEmail,
        String contactEmail,
        @DefaultValue("300") int dailyLimit,
        @DefaultValue("true") boolean realAddressesOnly) {

    public NotifyProperties {
        emailProvider = clean(emailProvider, "log");
        smsProvider = clean(smsProvider, "off");
        publicBaseUrl = publicBaseUrl == null || publicBaseUrl.isBlank() ? "http://localhost:3400" : publicBaseUrl.strip().replaceAll("/+$", "");
        supportEmail = supportEmail == null || supportEmail.isBlank() ? null : supportEmail.strip();
        contactEmail = contactEmail == null || contactEmail.isBlank() ? supportEmail : contactEmail.strip();
        dailyLimit = Math.max(1, dailyLimit);
    }

    private static String clean(String value, String fallback) {
        String v = value == null ? "" : value.strip().toLowerCase(java.util.Locale.ROOT);
        return switch (v) {
            case "off", "log", "brevo" -> v;
            default -> fallback;
        };
    }

    /** What really runs for a channel: brevo falls back to log while its key or sender is missing. */
    public String effective(String channel) {
        String chosen = "sms".equals(channel) ? smsProvider : emailProvider;
        if ("brevo".equals(chosen) && problem(channel) != null) {
            return "log";
        }
        return chosen;
    }

    /** Null when the chosen provider can send; otherwise why not (never a key). */
    public String problem(String channel) {
        String chosen = "sms".equals(channel) ? smsProvider : emailProvider;
        if (!"brevo".equals(chosen)) {
            return null;
        }
        if (brevoApiKey == null || brevoApiKey.isBlank()) {
            return "BREVO_API_KEY manque dans .env";
        }
        if ("email".equals(channel) && (emailFrom == null || emailFrom.isBlank())) {
            return "NOTIFY_EMAIL_FROM manque dans .env";
        }
        return null;
    }
}
