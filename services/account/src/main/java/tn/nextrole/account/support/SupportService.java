package tn.nextrole.account.support;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tn.nextrole.account.audit.AuditLog;
import tn.nextrole.account.notify.Notifier;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;

/**
 * Support: a request with its messages. A signed-in user follows it in « Aide » and can write again; an admin answers,
 * and the user gets a notification. A visitor without an account leaves an e-mail and gets the answer there. Every request
 * also reaches the team: a notification to the admins, and an e-mail in the team's mailbox ({@link SupportMail}).
 * All reads and writes run as the system, after the owner (or the admin role) is checked here.
 */
@Service
public class SupportService {

    /** @param mail for the admin only: pending, sent or failed; null when this message does not leave by e-mail */
    public record Message(UUID id, String author, String text, OffsetDateTime createdAt, String mail) {
    }

    public record Request(UUID id, String topic, String subject, String status, OffsetDateTime createdAt, OffsetDateTime updatedAt,
                          int messages, String lastAuthor) {
    }

    public record Thread(Request request, List<Message> messages, String email, String name, boolean guest) {
    }

    private static final String REQUEST = """
            select r.id, r.topic, r.subject, r.status, r.created_at, r.updated_at,
                   (select count(*) from support.messages m where m.request_id = r.id) as n,
                   (select m.author from support.messages m where m.request_id = r.id order by m.created_at desc limit 1) as last_author
            from support.requests r""";

    private final JdbcClient jdbc;
    private final Rls rls;
    private final Notifier notifier;
    private final SupportMail mail;
    private final AuditLog audit;

    SupportService(JdbcClient jdbc, Rls rls, Notifier notifier, SupportMail mail, AuditLog audit) {
        this.jdbc = jdbc;
        this.rls = rls;
        this.notifier = notifier;
        this.mail = mail;
        this.audit = audit;
    }

    public UUID open(UUID userId, String email, String topic, String subject, String text) {
        UUID id = rls.asSystem(() -> {
            UUID created = jdbc.sql("insert into support.requests (user_id, email, topic, subject) values (?, ?, ?, ?) returning id")
                    .params(userId, userId == null ? email : null, topic, subject.strip()).query(UUID.class).single();
            message(created, "user", userId, text, mail.state(false));
            return created;
        });
        if (userId != null) {
            notifier.notify(userId, "support_received", Map.of("subject", subject.strip()), "/aide/demandes/" + id);
        }
        tellAdmins(id, subject.strip());
        return id;
    }

    /** Somebody applied to become a coach: a request like the others, so the team hears of it and can answer the person. */
    public void coachApplied(UUID userId) {
        boolean known = rls.asSystem(() -> jdbc.sql("select exists (select from accounts.users where id = ?)").param(userId)
                .query(Boolean.class).single());
        if (known) {
            open(userId, null, "coaching", "Candidature de coach", "Candidature envoyée depuis la page « Devenir coach ».");
        }
    }

    /** A visitor's request is kept 12 months after its last message, as the page Confidentialité says; a user's, with the account. */
    @Scheduled(cron = "0 23 3 * * *", zone = "Africa/Tunis")
    public int purge() {
        return rls.asSystem(() -> jdbc.sql("""
                delete from support.requests where user_id is null and updated_at < now() - interval '12 months'""").update());
    }

    private void message(UUID request, String author, UUID authorId, String text, String mailState) {
        jdbc.sql("insert into support.messages (request_id, author, author_id, text, mail) values (?, ?, ?, ?, ?)")
                .params(request, author, authorId, text.strip(), mailState).update();
    }

    private void tellAdmins(UUID request, String subject) {
        notifier.notifyAdmins("support_new", Map.of("subject", subject), "/admin/support?demande=" + request);
    }

    public List<Request> mine(UUID userId) {
        return rls.asSystem(() -> jdbc.sql(REQUEST + " where r.user_id = ? order by r.updated_at desc limit 50")
                .param(userId).query(SupportService::request).list());
    }

    public Thread thread(UUID userId, UUID id) {
        return rls.asSystem(() -> {
            Request r = find(" where r.id = ? and r.user_id = ?", id, userId).orElseThrow(ApiException::notFound);
            return new Thread(r, messages(id, false), null, null, false);
        });
    }

    public Thread write(UUID userId, UUID id, String text) {
        String subject = rls.asSystem(() -> {
            Request r = find(" where r.id = ? and r.user_id = ?", id, userId).orElseThrow(ApiException::notFound);
            if (r.messages() >= 60) {
                throw ApiException.conflict("too_long", "Cette demande est longue : ouvrez-en une nouvelle.");
            }
            message(id, "user", userId, text, mail.state(false));
            jdbc.sql("update support.requests set status = 'open', updated_at = now() where id = ?").param(id).update();
            return r.subject();
        });
        tellAdmins(id, subject);
        return thread(userId, id);
    }

    public Thread close(UUID userId, UUID id) {
        rls.asSystem(() -> {
            if (jdbc.sql("update support.requests set status = 'closed', updated_at = now() where id = ? and user_id = ?")
                    .params(id, userId).update() == 0) {
                throw ApiException.notFound();
            }
        });
        return thread(userId, id);
    }

    // ------------------------------------------------------------------ admin

    public List<Request> all(String status) {
        return rls.asSystem(() -> "all".equals(status)
                ? jdbc.sql(REQUEST + " order by r.updated_at desc limit 200").query(SupportService::request).list()
                : jdbc.sql(REQUEST + " where r.status = ? order by r.updated_at desc limit 200").param(status)
                .query(SupportService::request).list());
    }

    public Map<String, Long> counts() {
        return rls.asSystem(() -> {
            Map<String, Long> out = new java.util.LinkedHashMap<>(Map.of("open", 0L, "answered", 0L, "closed", 0L));
            jdbc.sql("select status, count(*) from support.requests group by status")
                    .query((rs, n) -> out.put(rs.getString(1), rs.getLong(2))).list();
            return out;
        });
    }

    public Thread adminThread(UUID id) {
        return rls.asSystem(() -> {
            Request r = find(" where r.id = ?", id).orElseThrow(ApiException::notFound);
            return jdbc.sql("""
                            select coalesce(u.email, r.email), u.display_name, r.user_id is null
                            from support.requests r left join accounts.users u on u.id = r.user_id where r.id = ?""")
                    .param(id).query((rs, n) -> new Thread(r, messages(id, true), rs.getString(1), rs.getString(2), rs.getBoolean(3)))
                    .single();
        });
    }

    public Thread answer(UUID adminId, UUID id, String text) {
        UUID owner = rls.asSystem(() -> {
            find(" where r.id = ?", id).orElseThrow(ApiException::notFound);
            UUID user = jdbc.sql("select user_id from support.requests where id = ?").param(id).query(UUID.class).optional().orElse(null);
            message(id, "admin", adminId, text, user == null ? mail.state(true) : null);
            jdbc.sql("update support.requests set status = 'answered', updated_at = now() where id = ?").param(id).update();
            return user;
        });
        audit.record("support.answered", "support_request", id, Map.of("length", text.strip().length()));
        if (owner != null) {
            String subject = rls.asSystem(() -> jdbc.sql("select subject from support.requests where id = ?").param(id)
                    .query(String.class).single());
            notifier.notify(owner, "support_reply", Map.of("subject", subject), "/aide/demandes/" + id);
        }
        return adminThread(id);
    }

    public Thread setStatus(UUID id, String status) {
        rls.asSystem(() -> {
            if (jdbc.sql("update support.requests set status = ?, updated_at = now() where id = ?").params(status, id).update() == 0) {
                throw ApiException.notFound();
            }
        });
        return adminThread(id);
    }

    private Optional<Request> find(String where, Object... args) {
        return jdbc.sql(REQUEST + where).params(args).query(SupportService::request).optional();
    }

    private List<Message> messages(UUID id, boolean admin) {
        return jdbc.sql("select id, author, text, created_at, mail from support.messages where request_id = ? order by created_at")
                .param(id).query((rs, n) -> new Message(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getObject(4, OffsetDateTime.class), admin ? rs.getString(5) : null)).list();
    }

    private static Request request(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new Request(rs.getObject("id", UUID.class), rs.getString("topic"), rs.getString("subject"), rs.getString("status"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class), rs.getInt("n"),
                rs.getString("last_author"));
    }
}
