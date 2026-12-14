package tn.nextrole.account.user;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tn.nextrole.account.AccountProperties;
import tn.nextrole.account.notify.MailPage;
import tn.nextrole.account.notify.Mailer;
import tn.nextrole.account.notify.NotifyProperties;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.RateLimiter;

/**
 * Six-digit codes by e-mail: to prove that an address is the person's own, or to choose a new password. A code opens once,
 * within 10 minutes and 5 tries; the database keeps a salted hash of it. One a minute at most, 5 an hour and 10 a day for an
 * account: that keeps guessing hopeless and a mailbox quiet.
 */
@Component
class EmailCodes {

    enum Purpose {
        VERIFY_EMAIL, RESET_PASSWORD;

        String db() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private record Text(String subject, String title, String line, List<String> notes) {
    }

    private record Stored(byte[] salt, byte[] hash) {
    }

    private static final int MAX_TRIES = 5;
    private static final Logger log = LoggerFactory.getLogger(EmailCodes.class);

    private static final Map<Purpose, Map<String, Text>> TEXTS = Map.of(
            Purpose.VERIFY_EMAIL, Map.of(
                    "fr", new Text("{code} : votre code nextrole", "Confirmez votre e-mail", "Tapez ce code dans nextrole pour ouvrir votre compte.",
                            List.of("Le code marche une seule fois, pendant 10 minutes.",
                                    "Vous n’avez rien demandé ? Ignorez cet e-mail : sans ce code, le compte reste fermé.")),
                    "ar", new Text("{code} : رمز nextrole", "أكّد بريدك الإلكتروني", "اكتب هذا الرمز في nextrole لفتح حسابك.",
                            List.of("يعمل الرمز مرة واحدة خلال 10 دقائق.", "لم تطلب شيئا؟ تجاهل هذه الرسالة: بدون الرمز يبقى الحساب مغلقا.")),
                    "en", new Text("{code}: your nextrole code", "Confirm your e-mail", "Type this code in nextrole to open your account.",
                            List.of("The code works once, for 10 minutes.", "You asked for nothing? Ignore this e-mail: without the code, the account stays closed."))),
            Purpose.RESET_PASSWORD, Map.of(
                    "fr", new Text("{code} : votre code nextrole", "Choisissez un nouveau mot de passe",
                            "Tapez ce code dans nextrole, puis votre nouveau mot de passe.",
                            List.of("Le code marche une seule fois, pendant 10 minutes. Ne le donnez à personne.",
                                    "Vous n’avez rien demandé ? Ignorez cet e-mail : votre mot de passe ne change pas.")),
                    "ar", new Text("{code} : رمز nextrole", "اختر كلمة مرور جديدة", "اكتب هذا الرمز في nextrole ثم كلمة المرور الجديدة.",
                            List.of("يعمل الرمز مرة واحدة خلال 10 دقائق. لا تعطه لأحد.", "لم تطلب شيئا؟ تجاهل هذه الرسالة: كلمة مرورك لا تتغير.")),
                    "en", new Text("{code}: your nextrole code", "Choose a new password", "Type this code in nextrole, then your new password.",
                            List.of("The code works once, for 10 minutes. Give it to nobody.", "You asked for nothing? Ignore this e-mail: your password does not change."))));

    private final JdbcClient jdbc;
    private final Rls rls;
    private final Mailer mailer;
    private final RateLimiter limiter;
    private final AccountProperties account;
    private final NotifyProperties notify;
    private final SecureRandom random = new SecureRandom();

    EmailCodes(JdbcClient jdbc, Rls rls, Mailer mailer, RateLimiter limiter, AccountProperties account, NotifyProperties notify) {
        this.jdbc = jdbc;
        this.rls = rls;
        this.mailer = mailer;
        this.limiter = limiter;
        this.account = account;
        this.notify = notify;
    }

    /** Whether a new account must prove its address: only where e-mails really leave. */
    boolean verify() {
        return account.verifyEmail() && mailer.active();
    }

    /**
     * Sends a code; when one left less than a minute ago, that one still counts and nothing more leaves.
     *
     * @throws Mailer.NotSent when no e-mail can leave now; no code is kept then
     * @throws tn.nextrole.platform.web.ApiException 429 after too many codes
     */
    void send(UserRepository.UserRow user, Purpose purpose) {
        boolean justSent = rls.asSystem(() -> jdbc.sql("""
                        select exists (select from accounts.email_codes
                                       where user_id = ? and purpose = ? and sent_at > now() - interval '1 minute')""")
                .params(user.id(), purpose.db()).query(Boolean.class).single());
        if (justSent) {
            return;
        }
        limiter.check("code-hour:" + user.id(), 5, Duration.ofHours(1));
        limiter.check("code-day:" + user.id(), 10, Duration.ofDays(1));
        String code = "%06d".formatted(random.nextInt(1_000_000));
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        rls.asSystem(() -> jdbc.sql("""
                        insert into accounts.email_codes (user_id, purpose, salt, code_hash, expires_at)
                        values (?, ?, ?, ?, now() + interval '10 minutes')
                        on conflict (user_id, purpose) do update
                        set salt = excluded.salt, code_hash = excluded.code_hash, tries = 0, sent_at = now(), expires_at = excluded.expires_at""")
                .params(user.id(), purpose.db(), salt, hash(salt, code)).update());
        try {
            mailer.send(Mailer.Kind.CODE, message(user, purpose, code));
        } catch (Mailer.NotSent e) {
            rls.asSystem(() -> jdbc.sql("delete from accounts.email_codes where user_id = ? and purpose = ?")
                    .params(user.id(), purpose.db()).update());
            throw e;
        }
    }

    /** True once for the right code. Every call counts as a try, before the comparison: parallel guesses gain nothing. */
    boolean use(UUID userId, Purpose purpose, String code) {
        Optional<Stored> stored = rls.asSystem(() -> jdbc.sql("""
                        update accounts.email_codes set tries = tries + 1
                        where user_id = ? and purpose = ? and expires_at > now() and tries < ? returning salt, code_hash""")
                .params(userId, purpose.db(), MAX_TRIES).query((rs, n) -> new Stored(rs.getBytes(1), rs.getBytes(2))).optional());
        if (stored.isEmpty() || !MessageDigest.isEqual(stored.get().hash(), hash(stored.get().salt(), code))) {
            return false;
        }
        return rls.asSystem(() -> jdbc.sql("delete from accounts.email_codes where user_id = ? and purpose = ? and code_hash = ?")
                .params(userId, purpose.db(), stored.get().hash()).update()) == 1;
    }

    private Mailer.Message message(UserRepository.UserRow user, Purpose purpose, String code) {
        String language = rls.asSystem(() -> jdbc.sql("select language from notify.preferences where user_id = ?").param(user.id())
                .query(String.class).optional()).orElse(user.locale());
        Map<String, Text> byLanguage = TEXTS.get(purpose);
        Text t = byLanguage.getOrDefault(language, byLanguage.get("fr"));
        MailPage page = MailPage.of(language, notify.publicBaseUrl(), t.title()).line(t.line()).code(code);
        t.notes().forEach(page::note);
        return new Mailer.Message(user.email(), t.subject().replace("{code}", code), page, notify.supportEmail());
    }

    private static byte[] hash(byte[] salt, String code) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(salt);
            return sha.digest(code.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Old codes go; so do the accounts nobody confirmed nor opened in a week: the address may belong to somebody else. */
    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT7M")
    void purge() {
        rls.asSystem(() -> {
            jdbc.sql("delete from accounts.email_codes where expires_at < now() - interval '1 hour'").update();
            int accounts = jdbc.sql("""
                    delete from accounts.users where email_verified_at is null and last_login_at is null and role = 'candidate'
                        and created_at < now() - interval '7 days'""").update();
            if (accounts > 0) {
                log.info("Purged {} accounts that were never confirmed", accounts);
            }
        });
    }
}
