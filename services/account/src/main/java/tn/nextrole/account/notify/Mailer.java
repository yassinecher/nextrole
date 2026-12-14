package tn.nextrole.account.notify;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ServiceClients;

/**
 * Sends nextrole's own e-mails (codes, requests, answers, notifications), one at a time, from the single address of .env.
 * A person's applications never go this way: they leave from their own Gmail.
 *
 * <p>The provider has a daily limit. Notifications use two thirds of it at most, and the requests people send us a fifth:
 * a busy day, or somebody flooding the contact form, always leaves room for the codes. The log never holds an address or a
 * text.
 */
@Component
public class Mailer {

    /** CODE: to open an account or choose a password; ANSWER: to a visitor who wrote; SUPPORT: what people write, to the team. */
    public enum Kind {
        CODE, ANSWER, SUPPORT, NOTIFICATION;

        String db() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** @param replyTo where an answer to this e-mail goes; null: nowhere useful (the sender reads nothing) */
    public record Message(String to, String subject, MailPage page, String replyTo) {
    }

    /** The e-mail did not leave: off, address, daily_limit, ip_refused, http_4xx, http_5xx or unreachable. */
    public static class NotSent extends RuntimeException {

        private final String code;

        NotSent(String code) {
            super(code);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    public static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");
    /** When the e-mails that waited for a new day leave. */
    public static final LocalTime MORNING = LocalTime.of(7, 30);
    private static final Logger log = LoggerFactory.getLogger(Mailer.class);
    /** A dot in the domain, and none of the names that never receive anything (RFC 2606, RFC 6762). */
    private static final Pattern REAL = Pattern.compile("[^@\\s]{1,64}@(?!(?:[a-z0-9-]+\\.)*example\\.(?:com|net|org)$)(?:[a-z0-9-]+\\.)+"
            + "(?!(?:test|example|invalid|localhost|local)$)[a-z0-9-]{2,24}", Pattern.CASE_INSENSITIVE);

    private final NotifyProperties properties;
    private final JdbcClient jdbc;
    private final Rls rls;
    private final RestClient brevo;

    Mailer(NotifyProperties properties, JdbcClient jdbc, Rls rls) {
        this.properties = properties;
        this.jdbc = jdbc;
        this.rls = rls;
        this.brevo = ServiceClients.create(properties.brevoBaseUrl(), Duration.ofSeconds(12));
    }

    /** Whether e-mails really leave: a provider, its key and the sender are in .env. */
    public boolean active() {
        return "brevo".equals(properties.effective("email"));
    }

    /** False for an address that cannot receive anything, such as the test accounts'. */
    public boolean deliverable(String address) {
        return address != null && (!properties.realAddressesOnly() || REAL.matcher(address.strip()).matches());
    }

    public void send(Kind kind, Message m) {
        if (!active()) {
            throw new NotSent("off");
        }
        if (!deliverable(m.to())) {
            throw new NotSent("address");
        }
        Map<String, Integer> sent = sentToday();
        int limit = properties.dailyLimit();
        boolean full = sent.values().stream().mapToInt(Integer::intValue).sum() >= (kind == Kind.NOTIFICATION ? limit * 2 / 3 : limit)
                || kind == Kind.SUPPORT && sent.getOrDefault(kind.db(), 0) >= limit / 5;
        if (full) {
            throw new NotSent("daily_limit");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sender", Map.of("name", properties.emailFromName(), "email", properties.emailFrom()));
        body.put("to", List.of(Map.of("email", m.to().strip())));
        body.put("subject", m.subject());
        body.put("htmlContent", m.page().html());
        body.put("textContent", m.page().text());
        if (m.replyTo() != null) {
            body.put("replyTo", Map.of("email", m.replyTo()));
        }
        body.put("tags", List.of(kind.db()));
        try {
            brevo.post().uri("/smtp/email").header("api-key", properties.brevoApiKey()).contentType(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().toBodilessEntity();
        } catch (RestClientResponseException e) {
            // Brevo lets only the servers of its list use the key: the admin page says so, in plain words.
            boolean address = e.getStatusCode().value() == 401 && e.getResponseBodyAsString().contains("IP address");
            String code = address ? "ip_refused" : "http_" + e.getStatusCode().value();
            log.warn("E-mail ({}) refused by the provider: {}", kind.db(), code);
            throw new NotSent(code);
        } catch (RestClientException e) {
            log.warn("E-mail ({}) not sent: {}", kind.db(), e.getClass().getSimpleName());
            throw new NotSent("unreachable");
        }
        rls.asSystem(() -> jdbc.sql("""
                        insert into mail.app_sends (day, kind, sent) values (?, ?, 1)
                        on conflict (day, kind) do update set sent = mail.app_sends.sent + 1""")
                .params(LocalDate.now(TUNIS), kind.db()).update());
    }

    /** By kind; a kind that sent nothing is absent. */
    public Map<String, Integer> sentToday() {
        Map<String, Integer> out = new TreeMap<>();
        rls.asSystem(() -> jdbc.sql("select kind, sent from mail.app_sends where day = ?").param(LocalDate.now(TUNIS))
                .query((rs, n) -> out.put(rs.getString(1), rs.getInt(2))).list());
        return out;
    }
}
