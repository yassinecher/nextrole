package tn.nextrole.account.user;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.account.audit.AuditLog;
import tn.nextrole.account.notify.Mailer;
import tn.nextrole.account.session.SessionService;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.security.Actor;
import tn.nextrole.platform.security.Role;
import tn.nextrole.platform.web.ApiException;

/**
 * Sign-up and sign-in. Both open a session and return its raw token for the cookie.
 *
 * <p>Where e-mails leave, a new account first proves its address: the password AND the code sent there open it. Asking for
 * both at once matters: somebody who signs up with another person's address never gets in, whoever types the code. When no
 * e-mail can leave (provider down, daily limit), people are not kept out; the address just stays unconfirmed.
 */
@Service
public class AuthService {

    /** @param sessionToken null: no session yet, a code just left to the address and opens the account */
    public record Opened(String sessionToken, UserView user) {

        boolean waitsForCode() {
            return sessionToken == null;
        }
    }

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository users;
    private final SessionService sessions;
    private final PasswordEncoder encoder;
    private final EmailCodes codes;
    private final Mailer mailer;
    private final AuditLog audit;
    private final Rls rls;
    private final TransactionTemplate tx;
    private final TransactionTemplate refusals;
    /** Checked when the e-mail is unknown, so both answers take the same time. */
    private final String dummyHash;

    AuthService(UserRepository users, SessionService sessions, PasswordEncoder encoder, EmailCodes codes, Mailer mailer,
                AuditLog audit, Rls rls, PlatformTransactionManager transactions) {
        this.users = users;
        this.sessions = sessions;
        this.encoder = encoder;
        this.codes = codes;
        this.mailer = mailer;
        this.audit = audit;
        this.rls = rls;
        this.tx = new TransactionTemplate(transactions);
        this.refusals = new TransactionTemplate(transactions);
        this.refusals.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.dummyHash = encoder.encode("not-a-password-" + UUID.randomUUID());
    }

    public static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    public Opened register(String email, String password, String displayName) {
        String normalized = normalizeEmail(email);
        String name = displayName.strip();
        boolean verify = codes.verify();
        if (verify && !mailer.deliverable(normalized)) {
            throw ApiException.badRequest("bad_email", "Cette adresse ne peut pas recevoir d’e-mail. Vérifiez-la.");
        }
        String hash = encoder.encode(password);
        // An earlier sign-up that nobody confirmed does not block the address.
        Optional<UUID> again = verify ? rls.asSystem(() -> users.startAgain(normalized, hash, name)) : Optional.empty();
        UUID id;
        try {
            id = again.orElseGet(() -> tx.execute(status -> {
                UUID created = rls.asSystem(() -> users.insert(normalized, hash, name, Role.CANDIDATE, !verify));
                rls.as(Actor.of(created, Role.CANDIDATE), () -> audit.record("account.registered", "user", created));
                return created;
            }));
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("email_taken", "Un compte existe déjà avec cet e-mail.");
        }
        if (verify) {
            UserRepository.UserRow row = row(id);
            if (codeSent(row)) {
                return new Opened(null, UserView.of(row));
            }
        }
        return tx.execute(status -> open(id));
    }

    /** @param code the one sent to the address, while it is not confirmed; null the first time */
    public Opened login(String email, String password, String code) {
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
        boolean proven = false;
        if (!credentials.confirmed() && codes.verify()) {
            if (code != null) {
                if (!codes.use(credentials.id(), EmailCodes.Purpose.VERIFY_EMAIL, code)) {
                    refused(credentials.id(), "wrong_code");
                    throw wrongCode();
                }
                proven = true;
            } else if (codeSent(row(credentials.id()))) {
                throw new ApiException(HttpStatus.FORBIDDEN, "email_not_verified", "Tapez le code envoyé à votre adresse e-mail.");
            }
        }
        boolean confirm = proven;
        return tx.execute(status -> {
            if (confirm) {
                rls.asSystem(() -> users.confirmEmail(credentials.id()));
            }
            rls.as(Actor.of(credentials.id(), credentials.role()),
                    () -> audit.record("account.login", "user", credentials.id()));
            return open(credentials.id());
        });
    }

    /**
     * Sends a code to choose a new password, in the background: the answer comes as fast, and says the same, whether the
     * account exists or not.
     */
    public void forgot(String email) {
        if (!mailer.active()) {
            throw ApiException.unavailable("mail_off", "Les e-mails sont arrêtés pour le moment. Écrivez-nous depuis la page Aide.");
        }
        String normalized = normalizeEmail(email);
        Thread.startVirtualThread(() -> {
            try {
                rls.asSystem(() -> users.findCredentials(normalized)).filter(c -> "active".equals(c.status()))
                        .ifPresent(c -> codes.send(row(c.id()), EmailCodes.Purpose.RESET_PASSWORD));
            } catch (RuntimeException e) {
                log.warn("Password code not sent: {}", e instanceof Mailer.NotSent n ? n.code()
                        : e instanceof ApiException a ? a.code() : e.getClass().getSimpleName());
            }
        });
    }

    /** The code proves the address: it sets the password, closes every session and opens one here. */
    public Opened reset(String email, String code, String password) {
        Optional<UserRepository.Credentials> found = rls.asSystem(() -> users.findCredentials(normalizeEmail(email)));
        UUID id = found.map(UserRepository.Credentials::id).orElse(null);
        if (found.isEmpty() || !"active".equals(found.get().status()) || !codes.use(id, EmailCodes.Purpose.RESET_PASSWORD, code)) {
            refused(id, "wrong_code");
            throw wrongCode();
        }
        String hash = encoder.encode(password);
        return tx.execute(status -> {
            prove(id);
            rls.asSystem(() -> users.updatePassword(id, hash, true));
            sessions.deleteAllFor(id);
            rls.as(Actor.of(id, found.get().role()),
                    () -> audit.record("account.password_changed", "user", id, Map.of("how", "code")));
            return open(id);
        });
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
        rls.asSystem(() -> users.updatePassword(userId, hash, true));
        sessions.deleteAllFor(userId);
        rls.as(Actor.of(userId, credentials.role()), () -> audit.record("account.password_changed", "user", userId));
        return open(userId);
    }

    /** The account of this e-mail, if any (the system reads it: nobody is signed in yet). */
    public Optional<UUID> findIdByEmail(String email) {
        return rls.asSystem(() -> users.findCredentials(normalizeEmail(email))).map(UserRepository.Credentials::id);
    }

    /**
     * A candidate account made with Google, GitHub or Microsoft: nobody knows its password hash.
     *
     * @param confirmed the provider checked the address itself
     */
    @Transactional
    public UUID registerExternal(String email, String displayName, boolean confirmed) {
        String unusable = unusableHash();
        UUID id = rls.asSystem(() -> users.insertExternal(normalizeEmail(email), unusable, displayName.strip(), Role.CANDIDATE, confirmed));
        rls.as(Actor.of(id, Role.CANDIDATE), () -> audit.record("account.registered", "user", id));
        return id;
    }

    /**
     * Google or GitHub says that this address belongs to the person signing in. When the account never proved it, somebody
     * else may have made it: its password and its open sessions stop working before the sign-in is linked.
     */
    @Transactional
    public void claim(UUID userId) {
        if (prove(userId)) {
            String unusable = unusableHash();
            rls.asSystem(() -> users.updatePassword(userId, unusable, false));
            sessions.deleteAllFor(userId);
        }
    }

    /** Confirms the address; the first time, every other way in that was added before goes (outside sign-ins, Gmail). */
    private boolean prove(UUID userId) {
        return rls.asSystem(() -> {
            boolean first = users.confirmEmail(userId);
            if (first) {
                users.deleteIdentities(userId);
                users.deleteGmail(userId);
            }
            return first;
        });
    }

    private String unusableHash() {
        return encoder.encode("external-" + UUID.randomUUID() + UUID.randomUUID());
    }

    private UserRepository.UserRow row(UUID id) {
        return rls.asSystem(() -> users.findById(id)).orElseThrow(ApiException::notFound);
    }

    /** False when no e-mail can leave now: the person is not kept out, and the address stays unconfirmed. */
    private boolean codeSent(UserRepository.UserRow user) {
        try {
            codes.send(user, EmailCodes.Purpose.VERIFY_EMAIL);
            return true;
        } catch (Mailer.NotSent e) {
            log.warn("Sign-in without a code, no e-mail can leave: {}", e.code());
            return false;
        }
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

    private static ApiException wrongCode() {
        return ApiException.badRequest("wrong_code", "Code incorrect ou expiré.");
    }

    private static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "invalid_credentials", "E-mail ou mot de passe incorrect.");
    }
}
