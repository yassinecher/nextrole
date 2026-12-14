package tn.nextrole.account.mail;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tn.nextrole.account.notify.Notifier;
import tn.nextrole.account.oauth.OAuthProperties;
import tn.nextrole.account.user.UserRepository;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * « Connecter Gmail » and sending through it. The person signs in at Google and allows one scope, {@code gmail.send}:
 * nextrole can send from their address and can read nothing in their mailbox. The refresh token is sealed; the
 * access token lives in memory for its hour. Every mail counts in {@code mail.sends} (daily limit and history).
 *
 * <p>The flow reuses the sign-in's Google callback (already registered at Google): the short {@code nr_oauth}
 * cookie says {@code gmail.<state>.<verifier>}, and the state carries the person's id, so that the Gmail goes to
 * the account that asked for it and to no other.
 */
@Service
public class GmailService {

    public static final String SCOPE = "https://www.googleapis.com/auth/gmail.send";
    public static final String COOKIE_PREFIX = "gmail.";
    public static final Set<String> PURPOSES = Set.of("application", "follow_up", "test");

    public record Status(boolean available, boolean connected, String email, OffsetDateTime connectedAt, boolean broken,
                         int sentToday, int dailyLimit) {
    }

    public record Start(String cookieValue, String redirect) {
    }

    /** @param attachment at most one PDF of 3 MB */
    public record Mail(String purpose, String to, String subject, String text, List<Mime.Attachment> attachments) {
    }

    /** A refusal of the connection, as a stable code for the page the browser comes back to. */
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

    record Link(String email, byte[] refreshToken, OffsetDateTime connectedAt, OffsetDateTime brokenAt) {
    }

    private record Access(String token, Instant expires) {
    }

    static final String RECONNECT = "Google a fermé l’accès à votre Gmail. Reconnectez-le pour envoyer de nouveau.";
    private static final String UNAVAILABLE = "Gmail ne répond pas pour le moment. Réessayez dans quelques minutes.";
    private static final int MAX_ATTACHMENT = 3 * 1024 * 1024;
    static final int MAX_ATTACHMENTS = 3;
    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Logger log = LoggerFactory.getLogger(GmailService.class);

    private final OAuthProperties oauth;
    private final GmailProperties properties;
    private final SecretBox box;
    private final JdbcClient jdbc;
    private final Rls rls;
    private final UserRepository users;
    private final Notifier notifier;
    private final JsonMapper json;
    private final RestClient http;
    private final Map<UUID, Access> access = new ConcurrentHashMap<>();

    GmailService(OAuthProperties oauth, GmailProperties properties, JdbcClient jdbc, Rls rls, UserRepository users,
                 Notifier notifier, JsonMapper json) {
        this.oauth = oauth;
        this.properties = properties;
        this.box = properties.keyed() ? new SecretBox(properties.tokenKey()) : null;
        this.jdbc = jdbc;
        this.rls = rls;
        this.users = users;
        this.notifier = notifier;
        this.json = json;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(Duration.ofSeconds(25));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    /** Google's client is in .env and so is MAIL_TOKEN_KEY. */
    public boolean available() {
        return box != null && oauth.google().enabled();
    }

    public Status status(UUID userId) {
        int limit = properties.dailyLimit();
        if (!available()) {
            return new Status(false, false, null, null, false, 0, limit);
        }
        int today = sentToday(userId);
        return link(userId)
                .map(l -> new Status(true, true, l.email(), l.connectedAt(), l.brokenAt() != null, today, limit))
                .orElseGet(() -> new Status(true, false, null, null, false, today, limit));
    }

    /** Connected, and Google has not closed the access. */
    public boolean working(UUID userId) {
        return available() && link(userId).map(l -> l.brokenAt() == null).orElse(false);
    }

    // ---------------------------------------------------------------- connecting

    public Start start(UUID userId) {
        requireAvailable();
        String state = state(userId);
        String verifier = random(32);
        Map<String, String> query = new LinkedHashMap<>();
        query.put("response_type", "code");
        query.put("client_id", oauth.google().clientId());
        query.put("redirect_uri", callback());
        query.put("scope", "openid email " + SCOPE);
        query.put("state", state);
        query.put("code_challenge", challenge(verifier));
        query.put("code_challenge_method", "S256");
        // A refresh token every time, so that a new connection replaces the old one.
        query.put("access_type", "offline");
        query.put("prompt", "consent");
        String authorize = oauth.google().authorizeUrl();
        return new Start(COOKIE_PREFIX + state + "." + verifier, authorize + (authorize.contains("?") ? "&" : "?") + form(query));
    }

    /**
     * The browser is back from Google: the state matches this browser's cookie and the signed-in person, the scope
     * was really given (Google lets people untick it), then the refresh token is sealed and kept.
     *
     * @return the Gmail address
     */
    public String finish(UUID userId, String code, String state, String cookie) {
        if (!available()) {
            throw new Refused("gmail_unavailable");
        }
        String[] parts = cookie == null ? new String[0] : cookie.split("\\.");
        if (parts.length != 3 || !COOKIE_PREFIX.equals(parts[0] + ".") || state == null
                || !MessageDigest.isEqual(parts[1].getBytes(StandardCharsets.US_ASCII), state.getBytes(StandardCharsets.US_ASCII))) {
            throw new Refused("gmail_state");
        }
        if (userId == null) {
            throw new Refused("gmail_signed_out");
        }
        if (!userId.equals(owner(state))) {
            throw new Refused("gmail_state");
        }
        if (code == null || code.isBlank() || code.length() > 2048) {
            throw new Refused("gmail_cancelled");
        }
        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
        body.add("grant_type", "authorization_code");
        body.add("code", code);
        body.add("redirect_uri", callback());
        body.add("client_id", oauth.google().clientId());
        body.add("client_secret", oauth.google().clientSecret());
        body.add("code_verifier", parts[2]);
        JsonNode answer;
        try {
            answer = tokenCall(body);
        } catch (RestClientException e) {
            log.warn("Gmail connect: token call failed ({})", e.getClass().getSimpleName());
            throw new Refused("gmail_failed");
        }
        Set<String> scopes = Arrays.stream(answer.path("scope").asString("").split("\\s+")).collect(Collectors.toSet());
        if (!scopes.contains(SCOPE)) {
            throw new Refused("gmail_scope");
        }
        String refresh = answer.path("refresh_token").asString("");
        String email = emailOf(answer);
        if (refresh.isBlank() || email == null) {
            log.warn("Gmail connect: {}", refresh.isBlank() ? "no refresh token" : "no verified e-mail");
            throw new Refused("gmail_failed");
        }
        // An older token of the same Google account is not revoked: Google would close the new grant with it.
        byte[] sealed = box.seal(refresh, userId);
        rls.asSystem(() -> jdbc.sql("""
                        insert into mail.gmail_links (user_id, email, refresh_token) values (?, ?, ?)
                        on conflict (user_id) do update set email = excluded.email, refresh_token = excluded.refresh_token,
                            connected_at = now(), last_used_at = null, broken_at = null, broken_reason = null""")
                .params(userId, email, sealed).update());
        String token = answer.path("access_token").asString("");
        long expiresIn = answer.path("expires_in").asLong(0);
        if (!token.isBlank() && expiresIn > 120) {
            access.put(userId, new Access(token, Instant.now().plusSeconds(expiresIn - 60)));
        } else {
            access.remove(userId);
        }
        return email;
    }

    /** « Déconnecter » : the link is deleted here and the access withdrawn at Google. */
    public void disconnect(UUID userId) {
        Optional<String> refresh = link(userId).flatMap(l -> openQuietly(l, userId));
        rls.asSystem(() -> jdbc.sql("delete from mail.gmail_links where user_id = ?").param(userId).update());
        access.remove(userId);
        refresh.ifPresent(this::revokeQuietly);
    }

    /** For an account being closed: read before the rows go, revoked once the account is gone. */
    public Optional<String> refreshTokenOf(UUID userId) {
        return available() ? link(userId).flatMap(l -> openQuietly(l, userId)) : Optional.empty();
    }

    public void revokeQuietly(String token) {
        try {
            MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
            body.add("token", token);
            http.post().uri(URI.create(properties.revokeUrl())).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(body).retrieve().toBodilessEntity();
        } catch (RestClientException e) {
            log.info("Gmail token not revoked at Google ({})", e.getClass().getSimpleName());
        }
    }

    // ---------------------------------------------------------------- sending

    /** @return Gmail's id of the sent message */
    public String send(UUID userId, Mail mail) {
        requireAvailable();
        if (mail.purpose() == null || !PURPOSES.contains(mail.purpose())) {
            throw ApiException.badRequest("bad_purpose", "Type d’envoi inconnu.");
        }
        String to = mail.to() == null ? "" : mail.to().strip();
        if (!Mime.validAddress(to)) {
            throw ApiException.badRequest("bad_address", "L’adresse du destinataire n’est pas valide.");
        }
        String subject = Mime.oneLine(mail.subject());
        if (subject.isBlank() || subject.length() > 200) {
            throw ApiException.badRequest("bad_subject", "L’objet doit faire entre 1 et 200 caractères.");
        }
        String text = mail.text() == null ? "" : mail.text().strip();
        if (text.isBlank() || text.length() > 20000) {
            throw ApiException.badRequest("bad_text", "Le message est vide ou trop long.");
        }
        List<Mime.Attachment> files = mail.attachments() == null ? List.of() : mail.attachments();
        if (files.size() > MAX_ATTACHMENTS || files.stream().anyMatch(f -> f.bytes() == null || f.bytes().length == 0 || f.bytes().length > MAX_ATTACHMENT
                || !"application/pdf".equals(f.contentType()))) {
            throw ApiException.badRequest("bad_attachment", "Les pièces jointes doivent être des PDF de 3 Mo au plus.");
        }
        Link link = link(userId).orElseThrow(() -> ApiException.conflict("gmail_not_connected", "Connectez d’abord votre Gmail."));
        if (link.brokenAt() != null) {
            throw ApiException.conflict("gmail_reconnect", RECONNECT);
        }
        int limit = properties.dailyLimit();
        if (sentToday(userId) >= limit) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "gmail_daily_limit",
                    "Limite du jour atteinte : " + limit + " e-mails par jour depuis votre Gmail. La suite part demain.");
        }
        String name = rls.asSystem(() -> users.findById(userId)).map(UserRepository.UserRow::displayName).orElse("");
        byte[] raw;
        try {
            raw = Mime.build(name, link.email(), to, null, subject, text, files, ZonedDateTime.now(TUNIS));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("bad_message", "Ce message ne peut pas partir tel quel.");
        }
        try {
            String id = deliver(userId, link, raw, true);
            record(userId, mail.purpose(), to, subject, "sent", id, null);
            return id;
        } catch (ApiException e) {
            record(userId, mail.purpose(), to, subject, "failed", null, e.code());
            throw e;
        }
    }

    /** « Envoyer un test » : a short mail from the person's Gmail to the same address. */
    public String test(UUID userId) {
        Link link = link(userId).orElseThrow(() -> ApiException.conflict("gmail_not_connected", "Connectez d’abord votre Gmail."));
        return send(userId, new Mail("test", link.email(), "Test nextrole : votre Gmail est connecté",
                "Bonjour,\n\nCe message vient de nextrole : votre Gmail est bien connecté.\n"
                        + "nextrole peut envoyer vos candidatures depuis cette adresse, et ne lit rien dans votre boîte.\n\n"
                        + "Vous pouvez supprimer ce message.", List.of()));
    }

    private String deliver(UUID userId, Link link, byte[] raw, boolean retry) {
        String token = accessToken(userId, link);
        try {
            JsonNode answer = http.post().uri(URI.create(properties.apiUrl() + "/gmail/v1/users/me/messages/send"))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(Map.of("raw", Base64.getUrlEncoder().withoutPadding().encodeToString(raw)))
                    .retrieve()
                    .body(JsonNode.class);
            String id = answer == null ? "" : answer.path("id").asString("");
            if (id.isBlank()) {
                throw ApiException.unavailable("gmail_unavailable", UNAVAILABLE);
            }
            rls.asSystem(() -> jdbc.sql("update mail.gmail_links set last_used_at = now() where user_id = ?").param(userId).update());
            return id.length() > 100 ? id.substring(0, 100) : id;
        } catch (HttpClientErrorException e) {
            int status = e.getStatusCode().value();
            String reason = reasonOf(e);
            log.warn("Gmail send refused: {} {}", status, reason);
            if (status == 401 && retry) {
                access.remove(userId);
                return deliver(userId, link, raw, false);
            }
            if (status == 429 || reason.toLowerCase(java.util.Locale.ROOT).contains("limit")) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "gmail_google_limit",
                        "Gmail limite les envois de ce compte pour l’instant. Réessayez plus tard.");
            }
            if ("accessNotConfigured".equals(reason)) {
                // nextrole's own setup, not the person's link: reconnecting would change nothing.
                log.error("The Gmail API is not enabled in the Google Cloud project of GOOGLE_CLIENT_ID");
                throw ApiException.unavailable("gmail_not_open", "L’envoi par Gmail n’est pas encore ouvert sur nextrole. Rien n’est parti.");
            }
            if (status == 401 || status == 403) {
                breakLink(userId, status == 403 ? "permission" : "unauthorized");
                throw ApiException.conflict("gmail_reconnect", RECONNECT);
            }
            throw ApiException.badRequest("gmail_rejected", "Gmail a refusé ce message.");
        } catch (RestClientException e) {
            log.warn("Gmail send failed ({})", e.getClass().getSimpleName());
            throw ApiException.unavailable("gmail_unavailable", UNAVAILABLE);
        }
    }

    private String accessToken(UUID userId, Link link) {
        Access cached = access.get(userId);
        if (cached != null && cached.expires().isAfter(Instant.now())) {
            return cached.token();
        }
        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
        body.add("grant_type", "refresh_token");
        body.add("refresh_token", box.open(link.refreshToken(), userId));
        body.add("client_id", oauth.google().clientId());
        body.add("client_secret", oauth.google().clientSecret());
        try {
            JsonNode answer = tokenCall(body);
            String token = answer.path("access_token").asString("");
            if (token.isBlank()) {
                throw ApiException.unavailable("gmail_unavailable", UNAVAILABLE);
            }
            long expiresIn = answer.path("expires_in").asLong(3600);
            access.put(userId, new Access(token, Instant.now().plusSeconds(Math.max(60, expiresIn - 60))));
            return token;
        } catch (HttpClientErrorException e) {
            String error = errorOf(e);
            log.info("Gmail refresh refused: {} {}", e.getStatusCode().value(), error);
            if ("invalid_grant".equals(error)) {
                // The person removed the access, or the 7 days of an app still in test are over.
                breakLink(userId, "invalid_grant");
                throw ApiException.conflict("gmail_reconnect", RECONNECT);
            }
            // invalid_client and the like: nextrole's own setup, not the person's link.
            throw ApiException.unavailable("gmail_unavailable", UNAVAILABLE);
        } catch (RestClientException e) {
            log.warn("Gmail refresh failed ({})", e.getClass().getSimpleName());
            throw ApiException.unavailable("gmail_unavailable", UNAVAILABLE);
        }
    }

    private void breakLink(UUID userId, String reason) {
        access.remove(userId);
        int changed = rls.asSystem(() -> jdbc.sql(
                        "update mail.gmail_links set broken_at = now(), broken_reason = ? where user_id = ? and broken_at is null")
                .params(reason, userId).update());
        if (changed == 1) {
            notifier.notify(userId, "gmail_reconnect", Map.of(), "/app/candidatures/auto");
        }
    }

    private void record(UUID userId, String purpose, String to, String subject, String status, String id, String error) {
        try {
            rls.asSystem(() -> jdbc.sql("""
                            insert into mail.sends (user_id, purpose, to_address, subject, status, provider_id, error)
                            values (?, ?, ?, ?, ?, ?, ?)""")
                    .params(userId, purpose, to, subject.length() > 300 ? subject.substring(0, 300) : subject, status, id,
                            error == null ? null : error.length() > 120 ? error.substring(0, 120) : error)
                    .update());
        } catch (RuntimeException e) {
            log.warn("Gmail send not recorded ({})", e.getClass().getSimpleName());
        }
    }

    int sentToday(UUID userId) {
        OffsetDateTime since = LocalDate.now(TUNIS).atStartOfDay(TUNIS).toOffsetDateTime();
        return rls.asSystem(() -> jdbc.sql("select count(*) from mail.sends where user_id = ? and status = 'sent' and at >= ?")
                .params(userId, since).query(Integer.class).single());
    }

    // ---------------------------------------------------------------- helpers

    private Optional<Link> link(UUID userId) {
        return rls.asSystem(() -> jdbc.sql("select email, refresh_token, connected_at, broken_at from mail.gmail_links where user_id = ?")
                .param(userId)
                .query((rs, n) -> new Link(rs.getString(1), rs.getBytes(2), rs.getObject(3, OffsetDateTime.class),
                        rs.getObject(4, OffsetDateTime.class)))
                .optional());
    }

    private Optional<String> openQuietly(Link link, UUID userId) {
        try {
            return Optional.of(box.open(link.refreshToken(), userId));
        } catch (IllegalStateException e) {
            log.warn("A Gmail token does not open: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private JsonNode tokenCall(MultiValueMap<String, String> body) {
        JsonNode answer = http.post().uri(URI.create(properties.tokenUrl()))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .accept(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class);
        if (answer == null) {
            throw new RestClientException("empty token answer");
        }
        return answer;
    }

    /**
     * The verified address, from the ID token the token endpoint gave on this TLS call (OpenID Connect allows trusting it
     * without its signature here), checked for our client and for Google.
     */
    private String emailOf(JsonNode answer) {
        String idToken = answer.path("id_token").asString("");
        String[] parts = idToken.split("\\.");
        if (parts.length < 2) {
            return null;
        }
        try {
            JsonNode claims = json.readTree(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
            String issuer = claims.path("iss").asString("");
            boolean ourClient = oauth.google().clientId().equals(claims.path("aud").asString(""));
            boolean google = issuer.equals("https://accounts.google.com") || issuer.equals("accounts.google.com");
            String email = claims.path("email").asString("").strip().toLowerCase(java.util.Locale.ROOT);
            if (!ourClient || !google || !claims.path("email_verified").asBoolean(false) || !Mime.validAddress(email)) {
                return null;
            }
            return email;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String reasonOf(HttpClientErrorException e) {
        try {
            JsonNode body = json.readTree(e.getResponseBodyAsString());
            JsonNode first = body.path("error").path("errors").path(0);
            String reason = first.path("reason").asString("");
            return reason.isBlank() ? body.path("error").path("status").asString("") : reason;
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private String errorOf(HttpClientErrorException e) {
        try {
            return json.readTree(e.getResponseBodyAsString()).path("error").asString("");
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private void requireAvailable() {
        if (!available()) {
            throw ApiException.unavailable("gmail_unavailable", "La connexion Gmail n’est pas encore ouverte sur nextrole.");
        }
    }

    private String callback() {
        return oauth.publicBaseUrl() + "/api/account/oauth/google/callback";
    }

    /** 16 bytes of the person's id, then 16 random bytes: 43 characters. */
    private static String state(UUID userId) {
        byte[] random = new byte[16];
        RANDOM.nextBytes(random);
        ByteBuffer b = ByteBuffer.allocate(32).putLong(userId.getMostSignificantBits()).putLong(userId.getLeastSignificantBits()).put(random);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b.array());
    }

    private static UUID owner(String state) {
        try {
            byte[] raw = Base64.getUrlDecoder().decode(state);
            if (raw.length != 32) {
                return null;
            }
            ByteBuffer b = ByteBuffer.wrap(raw);
            return new UUID(b.getLong(), b.getLong());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String random(int bytes) {
        byte[] raw = new byte[bytes];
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
