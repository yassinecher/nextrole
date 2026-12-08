package tn.nextrole.account.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tn.nextrole.account.AccountProperties;
import tn.nextrole.account.analytics.Analytics;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.security.Role;

/**
 * Browser sessions. The cookie holds 32 random bytes; the database keeps only their SHA-256, so a
 * copy of the database opens no session. Only the system actor reads or writes this table.
 */
@Service
public class SessionService {

    public record SessionUser(UUID userId, Role role) {
    }

    private static final Logger log = LoggerFactory.getLogger(SessionService.class);
    private static final Pattern WELL_FORMED = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final JdbcClient jdbc;
    private final Rls rls;
    private final AccountProperties properties;
    private final SecureRandom random = new SecureRandom();

    /** §8 C: an account used today counts once among the day's active accounts. */
    private final Analytics analytics;

    SessionService(JdbcClient jdbc, Rls rls, AccountProperties properties, Analytics analytics) {
        this.analytics = analytics;
        this.jdbc = jdbc;
        this.rls = rls;
        this.properties = properties;
    }

    public static boolean isWellFormed(String token) {
        return token != null && WELL_FORMED.matcher(token).matches();
    }

    /** Opens a session and returns the raw token for the cookie. */
    public String create(UUID userId) {
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        OffsetDateTime expires = OffsetDateTime.now(ZoneOffset.UTC).plus(properties.sessionTtl());
        rls.asSystem(() -> jdbc.sql("insert into accounts.sessions (token_hash, user_id, expires_at) values (?, ?, ?)")
                .params(hash(token), userId, expires)
                .update());
        return token;
    }

    /** The user of a live session whose account is active. */
    public Optional<SessionUser> resolve(String token) {
        if (!isWellFormed(token)) {
            return Optional.empty();
        }
        byte[] hash = hash(token);
        return rls.asSystem(() -> {
            Optional<SessionUser> user = jdbc.sql("""
                            select u.id, u.role
                            from accounts.sessions s
                            join accounts.users u on u.id = s.user_id
                            where s.token_hash = ? and s.expires_at > now() and u.status = 'active'""")
                    .param(hash)
                    .query((rs, n) -> new SessionUser(rs.getObject("id", UUID.class), Role.fromDb(rs.getString("role"))))
                    .optional();
            if (user.isPresent()) {
                jdbc.sql("""
                                update accounts.sessions set last_seen_at = now()
                                where token_hash = ? and last_seen_at < now() - interval '1 hour'""")
                        .param(hash)
                        .update();
            }
            return user;
        }).map(u -> {
            analytics.accountActive(u.userId());
            return u;
        });
    }

    public void delete(String token) {
        if (isWellFormed(token)) {
            rls.asSystem(() -> jdbc.sql("delete from accounts.sessions where token_hash = ?").param(hash(token)).update());
        }
    }

    public int deleteAllFor(UUID userId) {
        return rls.asSystem(() -> jdbc.sql("delete from accounts.sessions where user_id = ?").param(userId).update());
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT5M")
    void purgeExpired() {
        int purged = rls.asSystem(() -> jdbc.sql("delete from accounts.sessions where expires_at < now()").update());
        if (purged > 0) {
            log.info("Purged {} expired sessions", purged);
        }
    }

    static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
