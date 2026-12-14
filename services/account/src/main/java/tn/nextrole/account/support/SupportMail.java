package tn.nextrole.account.support;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.account.notify.MailPage;
import tn.nextrole.account.notify.Mailer;
import tn.nextrole.account.notify.NotifyProperties;
import tn.nextrole.platform.db.Rls;

/**
 * The e-mails of the support requests, sent in the background. What people write goes to the team's mailbox, sorted by the
 * first word of its subject ([Bug], [Partenariat]…); the team's answer to a visitor goes to the visitor. A person with an
 * account gets a notification instead (Notifier).
 *
 * <p>Nothing is ever sent to a visitor before a person of the team answers: the contact form cannot be used to write to
 * somebody else.
 */
@Component
public class SupportMail {

    private record Due(UUID id, int tries, boolean answer, String text, UUID request, String topic, String subject, String email,
                       String name, String role, String question) {
    }

    private static final int MAX_TRIES = 5;
    /** Subjects for the « contact » mailbox; the others are help. */
    private static final Set<String> CONTACT = Set.of("coaching", "partnership");
    private static final Map<String, String> TAG = Map.of("bug", "Bug", "coaching", "Coachs", "partnership", "Partenariat");
    private static final Map<String, String> ROLE = Map.of("candidate", "candidat", "coach", "coach", "admin", "admin");
    private static final Logger log = LoggerFactory.getLogger(SupportMail.class);

    private final JdbcClient jdbc;
    private final Rls rls;
    private final TransactionTemplate tx;
    private final Mailer mailer;
    private final NotifyProperties properties;

    SupportMail(JdbcClient jdbc, Rls rls, PlatformTransactionManager transactions, Mailer mailer, NotifyProperties properties) {
        this.jdbc = jdbc;
        this.rls = rls;
        this.tx = new TransactionTemplate(transactions);
        this.mailer = mailer;
        this.properties = properties;
    }

    /** « pending » when a message of this kind leaves by e-mail, null when it does not. */
    String state(boolean answer) {
        return mailer.active() && (answer || properties.supportEmail() != null) ? "pending" : null;
    }

    private String mailbox(String topic) {
        return CONTACT.contains(topic) ? properties.contactEmail() : properties.supportEmail();
    }

    @Scheduled(initialDelayString = "${nextrole.notify.first-run-ms:15000}", fixedDelay = 15_000)
    void tick() {
        try {
            round();
        } catch (RuntimeException e) {
            log.warn("Support e-mails: {}", e.toString());
        }
    }

    /** One batch, in one transaction: the rows stay locked while they are sent, so two pods never send twice. */
    public int round() {
        Integer done = rls.asSystem(() -> tx.execute(status -> {
            List<Due> due = jdbc.sql("""
                            select m.id, m.mail_tries, m.author = 'admin' as answer, m.text, r.id as request, r.topic, r.subject,
                                   coalesce(u.email, r.email) as email, u.display_name, u.role,
                                   (select q.text from support.messages q where q.request_id = r.id and q.author = 'user'
                                        and q.created_at <= m.created_at order by q.created_at desc limit 1) as question
                            from support.messages m
                            join support.requests r on r.id = m.request_id
                            left join accounts.users u on u.id = r.user_id
                            where m.mail = 'pending' and m.mail_next_at <= now()
                            order by m.mail_next_at limit 10
                            for update of m skip locked""")
                    .query((rs, n) -> new Due(rs.getObject("id", UUID.class), rs.getInt("mail_tries"), rs.getBoolean("answer"),
                            rs.getString("text"), rs.getObject("request", UUID.class), rs.getString("topic"), rs.getString("subject"),
                            rs.getString("email"), rs.getString("display_name"), rs.getString("role"), rs.getString("question"))).list();
            due.forEach(this::deliver);
            return due.size();
        }));
        return done == null ? 0 : done;
    }

    private void deliver(Due d) {
        try {
            if (d.answer()) {
                mailer.send(Mailer.Kind.ANSWER, toVisitor(d));
            } else {
                mailer.send(Mailer.Kind.SUPPORT, toTeam(d));
            }
            finish(d, "sent", null);
        } catch (Mailer.NotSent e) {
            if ("daily_limit".equals(e.code())) {
                jdbc.sql("update support.messages set mail_error = 'daily_limit', mail_next_at = ? where id = ?")
                        .params(LocalDate.now(Mailer.TUNIS).plusDays(1).atTime(Mailer.MORNING).atZone(Mailer.TUNIS).toOffsetDateTime(), d.id())
                        .update();
            } else if ("address".equals(e.code()) || d.tries() + 1 >= MAX_TRIES) {
                finish(d, "failed", e.code());
            } else {
                int tries = d.tries() + 1;
                jdbc.sql("""
                                update support.messages set mail_error = ?, mail_tries = ?, mail_next_at = now() + make_interval(mins => ?)
                                where id = ?""")
                        .params(e.code(), tries, tries * tries, d.id()).update();
            }
        }
    }

    private void finish(Due d, String state, String error) {
        jdbc.sql("update support.messages set mail = ?, mail_error = ?, mail_tries = ? where id = ?")
                .params(state, error, Math.min(d.tries() + 1, 10), d.id()).update();
    }

    private Mailer.Message toTeam(Due d) {
        String who = d.name() == null ? "Visiteur sans compte" : d.name() + " (" + ROLE.getOrDefault(d.role(), d.role()) + ")";
        boolean reply = mailer.deliverable(d.email());
        MailPage page = MailPage.of("fr", properties.publicBaseUrl(), d.subject())
                .line("De : " + who + "\n" + d.email())
                .quote(d.text())
                .button("Répondre dans nextrole", "/admin/support?demande=" + d.request());
        if ("coaching".equals(d.topic())) {
            page.note("Les candidatures de coach se lisent dans Administration, page Coachs.");
        }
        if (reply) {
            page.note("Répondre à cet e-mail marche aussi : la réponse part alors de votre boîte, et nextrole ne la garde pas.");
        }
        return new Mailer.Message(mailbox(d.topic()), "[" + TAG.getOrDefault(d.topic(), "Aide") + "] " + d.subject(), page,
                reply ? d.email() : null);
    }

    private Mailer.Message toVisitor(Due d) {
        MailPage page = MailPage.of("fr", properties.publicBaseUrl(), "Notre réponse").line(d.text());
        if (d.question() != null) {
            page.note("Votre message :").quote(d.question());
        }
        String mailbox = mailbox(d.topic());
        if (mailbox != null) {
            page.note("Une autre question ? Répondez à cet e-mail.");
        }
        return new Mailer.Message(d.email(), "nextrole : " + d.subject(), page, mailbox);
    }
}
