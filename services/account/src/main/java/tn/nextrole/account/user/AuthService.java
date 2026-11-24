package tn.nextrole.account.user;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.account.audit.AuditLog;
import tn.nextrole.account.session.SessionService;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.security.Actor;
import tn.nextrole.platform.security.Role;
import tn.nextrole.platform.web.ApiException;

/** Sign-up and sign-in. Both open a session and return its raw token for the cookie. */
@Service
public class AuthService {

    public record Opened(String sessionToken, UserView user) {
    }

    private final UserRepository users;
    private final SessionService sessions;
    private final PasswordEncoder encoder;
    private final AuditLog audit;
    private final Rls rls;
    private final TransactionTemplate refusals;
    /** Checked when the e-mail is unknown, so both answers take the same time. */
    private final String dummyHash;

    AuthService(UserRepository users, SessionService sessions, PasswordEncoder encoder, AuditLog audit, Rls rls,
                PlatformTransactionManager transactions) {
        this.users = users;
        this.sessions = sessions;
        this.encoder = encoder;
        this.audit = audit;
        this.rls = rls;
        this.refusals = new TransactionTemplate(transactions);
        this.refusals.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.dummyHash = encoder.encode("not-a-password-" + UUID.randomUUID());
    }

    public static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    @Transactional
    public Opened register(String email, String password, String displayName) {
        String normalized = normalizeEmail(email);
        String hash = encoder.encode(password);
        UUID id;
        try {
            id = rls.asSystem(() -> users.insert(normalized, hash, displayName.strip(), Role.CANDIDATE));
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("email_taken", "Un compte existe déjà avec cet e-mail.");
        }
        rls.as(Actor.of(id, Role.CANDIDATE), () -> audit.record("account.registered", "user", id));
        return open(id);
    }

    @Transactional
    public Opened login(String email, String password) {
        Optional<UserRepository.Credentials> found = rls.asSystem(() -> users.findCredentials(normalizeEmail(email)));
        if (found.isEmpty()) {
            encoder.matches(password, dummyHash);
            refused(null, "unknown_email");
            throw invalidCredentials();
        }
        UserRepository.Credentials credentials = found.get();
        if (!encoder.matches(password, credentials.passwordHash())) {
            refused(credentials.id(), "wrong_password");
            throw invalidCredentials();
        }
        if (!"active".equals(credentials.status())) {
            refused(credentials.id(), "disabled");
            throw new ApiException(HttpStatus.FORBIDDEN, "account_disabled", "Ce compte est désactivé.");
        }
        rls.as(Actor.of(credentials.id(), credentials.role()),
                () -> audit.record("account.login", "user", credentials.id()));
        return open(credentials.id());
    }

    /** S16: the current password first; every session closes, a new one opens for this browser. */
    @Transactional
    public Opened changePassword(UUID userId, String current, String next) {
        UserRepository.UserRow row = rls.asSystem(() -> users.findById(userId)).orElseThrow(ApiException::notFound);
        UserRepository.Credentials credentials = rls.asSystem(() -> users.findCredentials(row.email())).orElseThrow(ApiException::notFound);
        if (!row.hasPassword()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "no_password", "Ce compte se connecte avec Google, GitHub ou Microsoft : il n’a pas de mot de passe.");
        }
        if (!encoder.matches(current, credentials.passwordHash())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "wrong_password", "Le mot de passe actuel n’est pas le bon.");
        }
        String hash = encoder.encode(next);
        rls.asSystem(() -> users.updatePassword(userId, hash));
        sessions.deleteAllFor(userId);
        rls.as(Actor.of(userId, credentials.role()), () -> audit.record("account.password_changed", "user", userId));
        return open(userId);
    }

    /** The account of this e-mail, if any (the system reads it: nobody is signed in yet). */
    public Optional<UUID> findIdByEmail(String email) {
        return rls.asSystem(() -> users.findCredentials(normalizeEmail(email))).map(UserRepository.Credentials::id);
    }

    /** A candidate account made with Google, GitHub or Microsoft: nobody knows its password hash. */
    @Transactional
    public UUID registerExternal(String email, String displayName, String provider) {
        String unusable = encoder.encode("external-" + UUID.randomUUID() + UUID.randomUUID());
        UUID id = rls.asSystem(() -> users.insertExternal(normalizeEmail(email), unusable, displayName.strip(), Role.CANDIDATE));
        rls.as(Actor.of(id, Role.CANDIDATE), () -> audit.record("account.registered", "user", id));
        return id;
    }

    /** A sign-in with an outside account: the same checks and journal as with a password. */
    @Transactional
    public Opened openExternal(UUID userId, String provider) {
        UserRepository.UserRow row = rls.asSystem(() -> users.findById(userId)).orElseThrow(ApiException::notFound);
        if (!"active".equals(row.status())) {
            refused(userId, "disabled");
            throw new ApiException(HttpStatus.FORBIDDEN, "account_disabled", "Ce compte est désactivé.");
        }
        rls.as(Actor.of(userId, row.role()), () -> audit.record("account.login", "user", userId));
        return open(userId);
    }

    private Opened open(UUID userId) {
        String token = sessions.create(userId);
        rls.asSystem(() -> users.touchLogin(userId));
        UserView user = rls.asSystem(() -> users.findById(userId)).map(UserView::of).orElseThrow();
        return new Opened(token, user);
    }

    /**
     * A refused sign-in goes to the journal (S21, « Connexions refusées »), in its own transaction so
     * the refusal does not roll it back. Never the e-mail that was typed.
     */
    private void refused(UUID userId, String reason) {
        refusals.executeWithoutResult(status -> rls.asSystem(
                () -> audit.record("account.login_failed", userId == null ? null : "user", userId, Map.of("reason", reason))));
    }

    private static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "invalid_credentials", "E-mail ou mot de passe incorrect.");
    }
}
