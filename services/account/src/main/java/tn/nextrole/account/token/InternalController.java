package tn.nextrole.account.token;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.account.AccountProperties;
import tn.nextrole.account.mail.GmailService;
import tn.nextrole.account.session.SessionService;
import tn.nextrole.account.user.UserRepository;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;

/**
 * Calls from inside the cluster only: the gateway never routes {@code /internal}, and the
 * NetworkPolicies let only the gateway reach the exchange.
 */
@RestController
@RequestMapping("/internal")
class InternalController {

    static final String KEY_HEADER = "X-Internal-Key";

    /**
     * What a token made for a service also opens: coach asks ai for questions and reads, with the
     * candidate's consent, their profile in career; career asks ai to write. Nothing else calls a
     * service with the user's token.
     */
    static final Map<String, List<String>> AUDIENCES = Map.of(
            "account", List.of("account"),
            "ai", List.of("ai"),
            "coach", List.of("coach", "ai", "career"),
            "career", List.of("career", "ai"));

    record ExchangeRequest(@NotBlank @Size(max = 64) String token, @NotBlank @Size(max = 32) String audience) {
    }

    record ExchangeResponse(String token, long expiresIn, UUID userId, String role) {
    }

    private final SessionService sessions;
    private final TokenService tokens;
    private final AccountProperties properties;
    private final byte[] internalKey;
    private final UserRepository users;
    private final Rls rls;
    private final GmailService gmail;

    InternalController(SessionService sessions, TokenService tokens, AccountProperties properties, UserRepository users,
                       Rls rls, GmailService gmail) {
        this.sessions = sessions;
        this.tokens = tokens;
        this.properties = properties;
        this.users = users;
        this.rls = rls;
        this.gmail = gmail;
        this.internalKey = properties.internalApiKey().getBytes(StandardCharsets.UTF_8);
    }

    /** The gateway trades a session cookie for a 5-minute token made for one service. */
    @PostMapping("/sessions/exchange")
    ExchangeResponse exchange(@RequestHeader(name = KEY_HEADER, required = false) String key,
                              @Valid @RequestBody ExchangeRequest body) {
        requireKey(key);
        if (!properties.audiences().contains(body.audience())) {
            throw ApiException.badRequest("unknown_audience", "Service inconnu.");
        }
        SessionService.SessionUser user = sessions.resolve(body.token())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "invalid_session", "Connectez-vous pour continuer."));
        TokenService.Issued issued = tokens.issue(user.userId(), user.role(),
                AUDIENCES.getOrDefault(body.audience(), List.of(body.audience())));
        return new ExchangeResponse(issued.token(), issued.expiresIn(), user.userId(), user.role().dbName());
    }

    record BackgroundRequest(@NotNull UUID userId, @NotBlank @Size(max = 32) String purpose) {
    }

    record BackgroundToken(String token, long expiresIn, String role) {
    }

    /**
     * career's « Candidatures automatiques », which the person turned on: a 5-minute token made for ai only, so that the
     * letter is written in their name and counted in their allowance. Given only while their Gmail is connected and
     * working: that connection is the switch of the whole automation.
     */
    @PostMapping("/tokens/background")
    BackgroundToken background(@RequestHeader(name = KEY_HEADER, required = false) String key,
                               @Valid @RequestBody BackgroundRequest body) {
        requireKey(key);
        if (!"auto_apply".equals(body.purpose())) {
            throw ApiException.badRequest("unknown_purpose", "Usage inconnu.");
        }
        UserRepository.UserRow user = rls.asSystem(() -> users.findById(body.userId()))
                .filter(u -> "active".equals(u.status()))
                .orElseThrow(ApiException::notFound);
        if (!gmail.working(user.id())) {
            throw ApiException.conflict("gmail_not_connected", "Gmail n’est pas connecté.");
        }
        TokenService.Issued issued = tokens.issue(user.id(), user.role(), List.of("ai"));
        return new BackgroundToken(issued.token(), issued.expiresIn(), user.role().dbName());
    }

    record NamesRequest(@NotEmpty @Size(max = 500) List<UUID> ids) {
    }

    /** Display names for coach and career (a coach's clients, a candidate's coach). Never an e-mail. */
    @PostMapping("/users/names")
    Map<UUID, String> names(@RequestHeader(name = KEY_HEADER, required = false) String key,
                            @Valid @RequestBody NamesRequest body) {
        requireKey(key);
        Map<UUID, String> names = new LinkedHashMap<>();
        rls.asSystem(() -> users.displayNames(body.ids())).forEach(names::put);
        return names;
    }

    private void requireKey(String key) {
        if (key == null || !MessageDigest.isEqual(internalKey, key.getBytes(StandardCharsets.UTF_8))) {
            throw ApiException.forbidden();
        }
    }

    /** Public keys that check the internal tokens. */
    @GetMapping("/jwks")
    Map<String, Object> jwks() {
        return tokens.jwks();
    }
}
