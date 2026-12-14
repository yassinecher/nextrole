package tn.nextrole.account.user;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.account.audit.AuditLog;
import tn.nextrole.account.session.SessionCookies;
import tn.nextrole.account.session.SessionService;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.Outbox;
import tn.nextrole.platform.security.Role;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;

/**
 * A candidate or a coach closes their own account (lot B). The account, its sessions and its outside
 * sign-ins go now; the event {@code account.user_deleted} empties career, coach and ai. Paid orders
 * stay for the books, without the person. An admin account is closed by another admin, not here.
 */
@RestController
class CloseAccountController {

    /** The word typed to confirm, by every account; the password too when the account has one. */
    static final String WORD = "FERMER";

    record CloseBody(
            @NotBlank(message = "Champ obligatoire.") @Size(max = 20, message = "20 caractères au plus.") String confirm,
            @Size(max = 128, message = "128 caractères au plus.") String password) {
    }

    @Service
    static class Closer {

        private final UserRepository users;
        private final SessionService sessions;
        private final PasswordEncoder encoder;
        private final AuditLog audit;
        private final Outbox outbox;
        private final Rls rls;
        private final tn.nextrole.account.analytics.Analytics analytics;

        Closer(UserRepository users, SessionService sessions, PasswordEncoder encoder, AuditLog audit, Outbox outbox,
               Rls rls, tn.nextrole.account.analytics.Analytics analytics) {
            this.analytics = analytics;
            this.users = users;
            this.sessions = sessions;
            this.encoder = encoder;
            this.audit = audit;
            this.outbox = outbox;
            this.rls = rls;
        }

        @Transactional
        void close(UUID me, CloseBody body) {
            UserRepository.UserRow row = rls.asSystem(() -> users.findById(me)).orElseThrow(ApiException::notFound);
            if (row.role() == Role.ADMIN) {
                throw ApiException.conflict("admin_account", "Un compte admin se ferme par un autre admin.");
            }
            if (!WORD.equals(body.confirm().strip().toUpperCase(Locale.ROOT))) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "wrong_word", "Tapez le mot " + WORD + " pour confirmer.");
            }
            if (row.hasPassword()) {
                String hash = rls.asSystem(() -> users.findCredentials(row.email()))
                        .map(UserRepository.Credentials::passwordHash).orElseThrow(ApiException::notFound);
                if (body.password() == null || body.password().isEmpty() || !encoder.matches(body.password(), hash)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "wrong_password", "Le mot de passe n’est pas le bon.");
                }
            }
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("by", "self");
            details.put("role", row.role().dbName());
            List<String> providers = rls.asSystem(() -> users.deleteIdentities(me));
            if (!providers.isEmpty()) {
                details.put("signIns", providers);
            }
            details.put("sessions", sessions.deleteAllFor(me));
            audit.record("account.deleted", "user", me, details);
            if (!rls.asSystem(() -> users.delete(me))) {
                throw ApiException.notFound();
            }
            // A deleted account leaves no visit behind (§8 C).
            analytics.forget(me);
            outbox.add(Event.Types.USER_DELETED, Map.of("userId", me));
        }
    }

    private final Closer closer;
    private final SessionCookies cookies;
    private final RateLimiter limiter;
    private final tn.nextrole.account.mail.GmailService gmail;

    CloseAccountController(Closer closer, SessionCookies cookies, RateLimiter limiter, tn.nextrole.account.mail.GmailService gmail) {
        this.closer = closer;
        this.cookies = cookies;
        this.limiter = limiter;
        this.gmail = gmail;
    }

    /** 204 and the cookie cleared: this browser is signed out, and every other one too. */
    @PostMapping("/api/account/me/close")
    ResponseEntity<Void> close(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CloseBody body) {
        UUID me = UUID.fromString(jwt.getSubject());
        limiter.check("close:" + me, 5, Duration.ofMinutes(15));
        // The Gmail link goes with the account (cascade); its access is withdrawn at Google once the account is gone.
        var gmailToken = gmail.refreshTokenOf(me);
        closer.close(me, body);
        gmailToken.ifPresent(gmail::revokeQuietly);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.cleared()).build();
    }
}
