package tn.nextrole.account.oauth;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Sign-in with Google, GitHub and Microsoft. The user creates the OAuth apps and puts the client ids
 * and secrets in {@code .env}; a provider without both stays hidden. The URLs are the providers'
 * own, overridable for the tests only.
 *
 * @param publicBaseUrl where the browser comes back: the callback is {@code <publicBaseUrl>/api/account/oauth/<provider>/callback}
 */
@ConfigurationProperties("nextrole.account.oauth")
public record OAuthProperties(
        @DefaultValue("http://localhost:3400") String publicBaseUrl,
        @DefaultValue Provider google,
        @DefaultValue Provider github,
        @DefaultValue Provider microsoft) {

    /** @param userUrl the OpenID userinfo endpoint (GitHub: /user); emailsUrl: GitHub's /user/emails */
    public record Provider(String clientId, String clientSecret, String authorizeUrl, String tokenUrl, String userUrl,
                           String emailsUrl) {

        public boolean enabled() {
            return clientId != null && !clientId.isBlank() && clientSecret != null && !clientSecret.isBlank();
        }
    }

    public OAuthProperties {
        publicBaseUrl = publicBaseUrl == null || publicBaseUrl.isBlank() ? "http://localhost:3400" : publicBaseUrl.strip().replaceAll("/+$", "");
        google = withDefaults(google, "https://accounts.google.com/o/oauth2/v2/auth", "https://oauth2.googleapis.com/token",
                "https://openidconnect.googleapis.com/v1/userinfo", null);
        github = withDefaults(github, "https://github.com/login/oauth/authorize", "https://github.com/login/oauth/access_token",
                "https://api.github.com/user", "https://api.github.com/user/emails");
        microsoft = withDefaults(microsoft, "https://login.microsoftonline.com/common/oauth2/v2.0/authorize",
                "https://login.microsoftonline.com/common/oauth2/v2.0/token", "https://graph.microsoft.com/oidc/userinfo", null);
    }

    /** The enabled providers, in display order. */
    public Map<String, Provider> enabled() {
        Map<String, Provider> out = new LinkedHashMap<>();
        if (google.enabled()) {
            out.put("google", google);
        }
        if (microsoft.enabled()) {
            out.put("microsoft", microsoft);
        }
        if (github.enabled()) {
            out.put("github", github);
        }
        return out;
    }

    private static Provider withDefaults(Provider p, String authorize, String token, String user, String emails) {
        Provider in = p == null ? new Provider(null, null, null, null, null, null) : p;
        return new Provider(in.clientId() == null ? null : in.clientId().strip(),
                in.clientSecret() == null ? null : in.clientSecret().strip(),
                or(in.authorizeUrl(), authorize), or(in.tokenUrl(), token), or(in.userUrl(), user), or(in.emailsUrl(), emails));
    }

    private static String or(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.strip();
    }
}
