package tn.nextrole.account.notify;

import java.time.Duration;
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
import org.springframework.web.util.HtmlUtils;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ServiceClients;

/**
 * Sends the pending e-mails and SMS in the background, a few at a time. A failure is tried again later (1, 4, 9, 16
 * minutes), then marked failed; the notification stays in the app whatever happens. With the {@code log} provider,
 * nothing leaves: one line without address or text, and the delivery is « skipped ».
 */
@Component
public class Dispatcher {

    record Due(UUID id, String channel, int attempts, String kind, String title, String body, String link, String email,
               String phone, String language) {
    }

    static final int MAX_ATTEMPTS = 5;
    private static final Logger log = LoggerFactory.getLogger(Dispatcher.class);

    private final JdbcClient jdbc;
    private final Rls rls;
    private final TransactionTemplate tx;
    private final NotifyProperties properties;
    private final RestClient brevo;

    Dispatcher(JdbcClient jdbc, Rls rls, PlatformTransactionManager transactions, NotifyProperties properties) {
        this.jdbc = jdbc;
        this.rls = rls;
        this.tx = new TransactionTemplate(transactions);
        this.properties = properties;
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
                            select d.id, d.channel, d.attempts, n.kind, n.title, n.body, n.link, u.email, p.phone,
                                   coalesce(p.language, u.locale) as language
                            from notify.deliveries d
                            join notify.notifications n on n.id = d.notification_id
                            join accounts.users u on u.id = n.user_id
                            left join notify.preferences p on p.user_id = n.user_id
                            where d.status = 'pending' and d.next_at <= now()
                            order by d.next_at limit 10
                            for update of d skip locked""")
                    .query((rs, n) -> new Due(rs.getObject("id", UUID.class), rs.getString("channel"), rs.getInt("attempts"),
                            rs.getString("kind"), rs.getString("title"), rs.getString("body"), rs.getString("link"),
                            rs.getString("email"), rs.getString("phone"), rs.getString("language"))).list();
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
        try {
            if ("email".equals(d.channel())) {
                email(d);
            } else {
                sms(d);
            }
            finish(d.id(), "sent", provider, null, d.attempts() + 1);
        } catch (RuntimeException e) {
            int attempts = d.attempts() + 1;
            String error = e.getClass().getSimpleName();
            if (e instanceof org.springframework.web.client.RestClientResponseException r) {
                error = "http_" + r.getStatusCode().value();
            }
            if (attempts >= MAX_ATTEMPTS) {
                finish(d.id(), "failed", provider, error, attempts);
            } else {
                jdbc.sql("update notify.deliveries set attempts = ?, error = ?, provider = ?, next_at = now() + make_interval(mins => ?) where id = ?")
                        .params(attempts, error, provider, attempts * attempts, d.id()).update();
            }
            log.warn("Notification {} by {} failed ({}), attempt {}", d.id(), d.channel(), error, attempts);
        }
    }

    private void finish(UUID id, String status, String provider, String error, int attempts) {
        jdbc.sql("update notify.deliveries set status = ?, provider = ?, error = ?, attempts = ?, done_at = now() where id = ?")
                .params(status, provider, error, Math.min(attempts, 10), id).update();
    }

    private void email(Due d) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sender", Map.of("name", properties.emailFromName(), "email", properties.emailFrom()));
        body.put("to", List.of(Map.of("email", d.email())));
        body.put("subject", d.title());
        body.put("htmlContent", html(d));
        body.put("textContent", d.body() + (d.link() == null ? "" : "\n\n" + properties.publicBaseUrl() + d.link()));
        brevo.post().uri("/smtp/email").header("api-key", properties.brevoApiKey()).contentType(MediaType.APPLICATION_JSON)
                .body(body).retrieve().toBodilessEntity();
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

    /** A plain e-mail; right to left for Arabic, the link isolated so it stays readable. */
    String html(Due d) {
        boolean rtl = "ar".equals(d.language());
        String dir = rtl ? "rtl" : "ltr";
        String link = d.link() == null ? "" : """
                <p><a href="%s" dir="ltr" style="color:#14532d">%s</a></p>""".formatted(
                HtmlUtils.htmlEscape(properties.publicBaseUrl() + d.link()), rtl ? "فتح nextrole" : "Ouvrir nextrole");
        return """
                <!doctype html><html lang="%s" dir="%s"><body style="font-family:Arial,'Noto Naskh Arabic',sans-serif;font-size:15px;line-height:1.6;color:#111">
                <h2 style="font-size:18px">%s</h2><p dir="auto">%s</p>%s
                <p style="color:#666;font-size:12px">nextrole</p></body></html>""".formatted(
                d.language() == null ? "fr" : d.language(), dir, HtmlUtils.htmlEscape(d.title()), HtmlUtils.htmlEscape(d.body()), link);
    }
}
