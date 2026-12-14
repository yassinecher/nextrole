package tn.nextrole.account.notify;

import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tn.nextrole.account.AccountProperties;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ServiceClients;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends the pending e-mails and SMS in the background, a few at a time. A failure is tried again later (1, 4, 9, 16
 * minutes), then marked failed; the notification stays in the app whatever happens. With the {@code log} provider,
 * nothing leaves: one line without address or text, and the delivery is « skipped ». An address nobody has confirmed gets
 * no e-mail, and a daily limit that is reached only moves the e-mails to the next morning.
 */
@Component
public class Dispatcher {

    record Due(UUID id, String channel, int attempts, String title, String body, String link, String details, String email,
               boolean confirmed, String phone, String language) {
    }

    static final int MAX_ATTEMPTS = 5;
    private static final Map<String, String> OPEN = Map.of("fr", "Ouvrir nextrole", "ar", "فتح nextrole", "en", "Open nextrole");
    private static final Logger log = LoggerFactory.getLogger(Dispatcher.class);

    private final JdbcClient jdbc;
    private final Rls rls;
    private final TransactionTemplate tx;
    private final NotifyProperties properties;
    private final AccountProperties account;
    private final Mailer mailer;
    private final JsonMapper json;
    /** For the SMS. */
    private final RestClient brevo;

    Dispatcher(JdbcClient jdbc, Rls rls, PlatformTransactionManager transactions, NotifyProperties properties,
               AccountProperties account, Mailer mailer, JsonMapper json) {
        this.jdbc = jdbc;
        this.rls = rls;
        this.tx = new TransactionTemplate(transactions);
        this.properties = properties;
        this.account = account;
        this.mailer = mailer;
        this.json = json;
        this.brevo = ServiceClients.create(properties.brevoBaseUrl(), Duration.ofSeconds(15));
    }

    @Scheduled(initialDelayString = "${nextrole.notify.first-run-ms:15000}", fixedDelay = 20_000)
    void tick() {
        try {
            int sent;
            int rounds = 0;
            do {
                sent = round();
            } while (sent > 0 && ++rounds < 5);
        } catch (RuntimeException e) {
            log.warn("Notification deliveries: {}", e.toString());
        }
    }

    /** One batch, in one transaction: the rows stay locked while they are sent, so two pods never send twice. */
    public int round() {
        Integer done = rls.asSystem(() -> tx.execute(status -> {
            List<Due> due = jdbc.sql("""
                            select d.id, d.channel, d.attempts, n.title, n.body, n.link, n.details::text as details, u.email,
                                   u.email_verified_at is not null as confirmed, p.phone, coalesce(p.language, u.locale) as language
                            from notify.deliveries d
                            join notify.notifications n on n.id = d.notification_id
                            join accounts.users u on u.id = n.user_id
                            left join notify.preferences p on p.user_id = n.user_id
                            where d.status = 'pending' and d.next_at <= now()
                            order by d.next_at limit 10
                            for update of d skip locked""")
                    .query((rs, n) -> new Due(rs.getObject("id", UUID.class), rs.getString("channel"), rs.getInt("attempts"),
                            rs.getString("title"), rs.getString("body"), rs.getString("link"), rs.getString("details"), rs.getString("email"),
                            rs.getBoolean("confirmed"), rs.getString("phone"), rs.getString("language"))).list();
            for (Due d : due) {
                deliver(d);
            }
            return due.size();
        }));
        return done == null ? 0 : done;
    }

    private void deliver(Due d) {
        String provider = properties.effective(d.channel());
        if (!"brevo".equals(provider) || ("sms".equals(d.channel()) && d.phone() == null)) {
            log.info("Notification {} by {}: provider {}, not sent", d.id(), d.channel(), provider);
            finish(d.id(), "skipped", provider, "off".equals(provider) ? "provider_off" : "log_only", d.attempts());
            return;
        }
        boolean email = "email".equals(d.channel());
        if (email && account.verifyEmail() && !d.confirmed()) {
            finish(d.id(), "skipped", provider, "not_confirmed", d.attempts());
            return;
        }
        try {
            if (email) {
                mailer.send(Mailer.Kind.NOTIFICATION, new Mailer.Message(d.email(), d.title(), page(d), properties.supportEmail()));
            } else {
                sms(d);
            }
            finish(d.id(), "sent", provider, null, d.attempts() + 1);
        } catch (Mailer.NotSent e) {
            switch (e.code()) {
                case "address" -> finish(d.id(), "skipped", provider, "address", d.attempts());
                case "daily_limit" -> jdbc.sql("update notify.deliveries set error = 'daily_limit', provider = ?, next_at = ? where id = ?")
                        .params(provider, LocalDate.now(Mailer.TUNIS).plusDays(1).atTime(Mailer.MORNING).atZone(Mailer.TUNIS).toOffsetDateTime(),
                                d.id()).update();
                default -> again(d, provider, e.code());
            }
        } catch (RestClientResponseException e) {
            again(d, provider, "http_" + e.getStatusCode().value());
        } catch (RuntimeException e) {
            again(d, provider, e.getClass().getSimpleName());
        }
    }

    private void again(Due d, String provider, String error) {
        int attempts = d.attempts() + 1;
        if (attempts >= MAX_ATTEMPTS) {
            finish(d.id(), "failed", provider, error, attempts);
        } else {
            jdbc.sql("update notify.deliveries set attempts = ?, error = ?, provider = ?, next_at = now() + make_interval(mins => ?) where id = ?")
                    .params(attempts, error, provider, attempts * attempts, d.id()).update();
        }
        log.warn("Notification {} by {} failed ({}), attempt {}", d.id(), d.channel(), error, attempts);
    }

    private void finish(UUID id, String status, String provider, String error, int attempts) {
        jdbc.sql("update notify.deliveries set status = ?, provider = ?, error = ?, attempts = ?, done_at = now() where id = ?")
                .params(status, provider, error, Math.min(attempts, 10), id).update();
    }

    private MailPage page(Due d) {
        MailPage page = MailPage.of(d.language(), properties.publicBaseUrl(), d.title()).line(d.body());
        if (d.details() != null) {
            ApplicationsReport.fill(page, d.language(), json.readTree(d.details()));
        }
        if (d.link() != null) {
            page.button(OPEN.getOrDefault(d.language(), OPEN.get("fr")), d.link());
        }
        return page.withChoices();
    }

    private void sms(Due d) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sender", properties.smsSender());
        body.put("recipient", d.phone().replace("+", ""));
        body.put("content", d.title() + " : " + d.body());
        body.put("type", "transactional");
        brevo.post().uri("/transactionalSMS/sms").header("api-key", properties.brevoApiKey()).contentType(MediaType.APPLICATION_JSON)
                .body(body).retrieve().toBodilessEntity();
    }
}
