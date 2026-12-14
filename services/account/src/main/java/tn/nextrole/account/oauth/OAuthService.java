package tn.nextrole.account.oauth;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tn.nextrole.account.AccountProperties;
import tn.nextrole.account.user.AuthService;
import tn.nextrole.platform.db.Rls;
import tools.jackson.databind.JsonNode;

/**
 * The authorization code flow with PKCE, for Google, GitHub and Microsoft. The state and the PKCE
 * verifier live in a short cookie of this browser (bound to it: no login CSRF). The provider's
 * access token is used once, to read the profile, and never kept.
 *
 * <p>Linking an existing account by e-mail happens only when the provider says the e-mail is
 * verified (Google, GitHub). Microsoft accounts are never linked by e-mail: a work tenant can
 * write any address there.
 */
@Service
public class OAuthService {

    /** A browser-bound start: what goes in the cookie, and where the browser goes. */
    public record Start(String cookieValue, String redirect) {
    }

    /** What the provider says about the person. */
    record Profile(String subject, String email, boolean emailVerified, String name) {
    }

    public record Done(AuthService.Opened opened, boolean created) {
    }

    /** A refusal with a stable code, shown on the sign-in page. */
    public static class Refused extends RuntimeException {
        private final String code;

        Refused(String code) {
            super(code);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    public static final Map<String, String> LABELS = Map.of("google", "Google", "github", "GitHub", "microsoft", "Microsoft (Outlook)");
    private static final Map<String, String> SCOPES = Map.of(
            "google", "openid email profile",
            "microsoft", "openid email profile",
            "github", "read:user user:email");
    private static final Logger log = LoggerFactory.getLogger(OAuthService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final OAuthProperties properties;
    private final AccountProperties account;
    private final AuthService auth;
    private final JdbcClient jdbc;
    private final Rls rls;
    private final RestClient http;

    OAuthService(OAuthProperties properties, AccountProperties account, AuthService auth, JdbcClient jdbc, Rls rls) {
        this.properties = properties;
        this.account = account;
        this.auth = auth;
        this.jdbc = jdbc;
        this.rls = rls;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(Duration.ofSeconds(15));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    public Map<String, String> providers() {
        return properties.enabled().keySet().stream()
                .collect(Collectors.toMap(k -> k, LABELS::get, (a, b) -> a, LinkedHashMap::new));
    }

    public Start start(String provider) {
        OAuthProperties.Provider p = provider(provider);
        String state = random();
        String verifier = random();
        Map<String, String> query = new LinkedHashMap<>();
        query.put("response_type", "code");
        query.put("client_id", p.clientId());
        query.put("redirect_uri", callback(provider));
        query.put("scope", SCOPES.get(provider));
        query.put("state", state);
        query.put("code_challenge", challenge(verifier));
        query.put("code_challenge_method", "S256");
        if (!"github".equals(provider)) {
            query.put("prompt", "select_account");
        }
        String url = p.authorizeUrl() + (p.authorizeUrl().contains("?") ? "&" : "?") + form(query);
        return new Start(provider + "." + state + "." + verifier, url);
    }

    /** Checks the state against this browser's cookie, reads the profile, then signs in or creates the account. */
    @Transactional
    public Done finish(String provider, String code, String state, String cookie) {
        OAuthProperties.Provider p = provider(provider);
        String[] parts = cookie == null ? new String[0] : cookie.split("\\.");
        if (parts.length != 3 || !parts[0].equals(provider) || state == null
                || !MessageDigest.isEqual(parts[1].getBytes(StandardCharsets.US_ASCII), state.getBytes(StandardCharsets.US_ASCII))) {
            throw new Refused("oauth_state");
        }
        if (code == null || code.isBlank() || code.length() > 2048) {
            throw new Refused("oauth_cancelled");
        }
        String token = token(provider, p, code, parts[2]);
        Profile profile = profile(provider, p, token);
        return signIn(provider, profile);
    }

    private Done signIn(String provider, Profile profile) {
        Optional<UUID> linked = rls.asSystem(() -> jdbc.sql("select user_id from accounts.identities where provider = ? and subject = ?")
                .params(provider, profile.subject()).query(UUID.class).optional());
        if (linked.isPresent()) {
            rls.asSystem(() -> jdbc.sql("update accounts.identities set last_used_at = now(), email = ? where provider = ? and subject = ?")
                    .params(profile.email(), provider, profile.subject()).update());
            return new Done(auth.openExternal(linked.get(), provider), false);
        }
        String email = profile.email() == null ? null : AuthService.normalizeEmail(profile.email());
        if (email == null || email.length() > 254 || !email.contains("@")) {
            throw new Refused("oauth_no_email");
        }
        Optional<UUID> existing = auth.findIdByEmail(email);
        if (existing.isPresent()) {
            if (!profile.emailVerified() || "microsoft".equals(provider)) {
                throw new Refused("oauth_email_taken");
            }
            auth.claim(existing.get());
            link(provider, profile, existing.get(), email);
            return new Done(auth.openExternal(existing.get(), provider), false);
        }
        if (!account.openRegistration()) {
            throw new Refused("registration_closed");
        }
        UUID id;
        try {
            id = auth.registerExternal(email, displayName(profile, email), profile.emailVerified());
        } catch (DuplicateKeyException e) {
            throw new Refused("oauth_email_taken");
        }
        link(provider, profile, id, email);
        return new Done(auth.openExternal(id, provider), true);
    }

    private void link(String provider, Profile profile, UUID userId, String email) {
        rls.asSystem(() -> jdbc.sql("insert into accounts.identities (provider, subject, user_id, email) values (?, ?, ?, ?)")
                .params(provider, profile.subject(), userId, email).update());
    }

    private String token(String provider, OAuthProperties.Provider p, String code, String verifier) {
        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
        body.add("grant_type", "authorization_code");
        body.add("code", code);
        body.add("redirect_uri", callback(provider));
        body.add("client_id", p.clientId());
        body.add("client_secret", p.clientSecret());
        body.add("code_verifier", verifier);
        try {
            JsonNode answer = http.post().uri(URI.create(p.tokenUrl()))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            String token = answer == null ? "" : answer.path("access_token").asString("");
            if (token.isBlank()) {
                log.warn("OAuth {}: no access token ({})", provider, answer == null ? "empty" : answer.path("error").asString("?"));
                throw new Refused("oauth_failed");
            }
            return token;
        } catch (RestClientException e) {
            log.warn("OAuth {}: token call failed ({})", provider, e.getClass().getSimpleName());
            throw new Refused("oauth_failed");
        }
    }

    private Profile profile(String provider, OAuthProperties.Provider p, String token) {
        try {
            JsonNode user = get(p.userUrl(), token);
            if ("github".equals(provider)) {
                String subject = user.path("id").asString("");
                String name = user.path("name").asString(user.path("login").asString(""));
                String email = null;
                boolean verified = false;
                JsonNode emails = get(p.emailsUrl(), token);
                for (JsonNode e : emails) {
                    if (e.path("primary").asBoolean() && e.path("verified").asBoolean()) {
                        email = e.path("email").asString(null);
                        verified = true;
                    }
                }
                return checked(new Profile(subject, email, verified, name));
            }
            // OpenID userinfo (Google, Microsoft)
            boolean verified = "google".equals(provider) && user.path("email_verified").asBoolean(false);
            String email = user.path("email").asString(null);
            return checked(new Profile(user.path("sub").asString(""), email, verified, user.path("name").asString("")));
        } catch (RestClientException e) {
            log.warn("OAuth {}: profile call failed ({})", provider, e.getClass().getSimpleName());
            throw new Refused("oauth_failed");
        }
    }

    private JsonNode get(String url, String token) {
        JsonNode node = http.get().uri(URI.create(url))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(HttpHeaders.ACCEPT, "application/json")
                .header(HttpHeaders.USER_AGENT, "nextrole")
                .retrieve()
                .body(JsonNode.class);
        if (node == null) {
            throw new Refused("oauth_failed");
        }
        return node;
    }

    private static Profile checked(Profile p) {
        if (p.subject() == null || p.subject().isBlank() || p.subject().length() > 255) {
            throw new Refused("oauth_failed");
        }
        return p;
    }

    private static String displayName(Profile p, String email) {
        String name = p.name() == null ? "" : p.name().strip();
        if (name.isEmpty()) {
            name = email.substring(0, email.indexOf('@'));
        }
        return name.length() > 80 ? name.substring(0, 80) : name;
    }

    private OAuthProperties.Provider provider(String name) {
        OAuthProperties.Provider p = properties.enabled().get(name == null ? "" : name.toLowerCase(Locale.ROOT));
        if (p == null) {
            throw new Refused("oauth_unknown");
        }
        return p;
    }

    String callback(String provider) {
        return properties.publicBaseUrl() + "/api/account/oauth/" + provider + "/callback";
    }

    private static String random() {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    private static String challenge(String verifier) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String form(Map<String, String> values) {
        return values.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }
}
