package tn.nextrole.account.notify;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;

/**
 * §7: writes the notifications and the user's choices. A notification is always kept in the app; an e-mail or an SMS
 * is a delivery row that {@link Dispatcher} sends in the background, so a slow provider never slows a request.
 */
@Service
public class Notifier {

    public record Item(UUID id, String kind, String title, String body, String link, OffsetDateTime createdAt, OffsetDateTime readAt) {
    }

    public record Inbox(List<Item> items, long unread) {
    }

    public record Prefs(boolean email, boolean sms, String phone, String language, List<String> muted) {
    }

    static final Pattern LINK = Pattern.compile("^/[A-Za-z0-9/_?=&%.-]{0,200}$");
    private static final Logger log = LoggerFactory.getLogger(Notifier.class);
    private static final String ITEM = "id, kind, title, body, link, created_at, read_at";

    private final JdbcClient jdbc;
    private final Rls rls;
    private final NotifyProperties properties;
    private final Mailer mailer;

    Notifier(JdbcClient jdbc, Rls rls, NotifyProperties properties, Mailer mailer) {
        this.jdbc = jdbc;
        this.rls = rls;
        this.properties = properties;
        this.mailer = mailer;
    }

    /**
     * Writes a notification for a user, as the system (events, support answers). An unknown kind, a deleted user or a
     * kind the user turned off writes nothing. Returns the id, or null.
     */
    public UUID notify(UUID userId, String kind, Map<String, String> params, String link) {
        return notify(userId, kind, params, link, null);
    }

    /** @param details the rows of a report, for its e-mail only; null for every other kind */
    UUID notify(UUID userId, String kind, Map<String, String> params, String link, JsonNode details) {
        if (!Texts.KINDS.contains(kind)) {
            log.warn("Unknown notification kind {}", kind);
            return null;
        }
        String safeLink = link != null && LINK.matcher(link).matches() ? link : null;
        return rls.asSystem(() -> {
            List<Prefs> found = jdbc.sql("""
                            select coalesce(p.email, true), coalesce(p.sms, false), p.phone, coalesce(p.language, u.locale),
                                   coalesce(array_to_string(p.muted, ','), '')
                            from accounts.users u left join notify.preferences p on p.user_id = u.id
                            where u.id = ? and u.status = 'active'""")
                    .param(userId).query((rs, n) -> new Prefs(rs.getBoolean(1), rs.getBoolean(2), rs.getString(3), rs.getString(4),
                            split(rs.getString(5)))).list();
            if (found.isEmpty()) {
                return null;
            }
            Prefs p = found.getFirst();
            if (Texts.MUTABLE.contains(kind) && p.muted().contains(kind)) {
                return null;
            }
            Texts.Text text = Texts.of(kind, p.language(), params == null ? Map.of() : params);
            String rows = details != null && details.isArray() && !details.isEmpty() ? details.toString() : null;
            UUID id = jdbc.sql("insert into notify.notifications (user_id, kind, title, body, link, details) values (?, ?, ?, ?, ?, cast(? as jsonb)) returning id")
                    .params(userId, kind, text.title(), text.body(), safeLink, rows == null || rows.length() > 50_000 ? null : rows).query(UUID.class).single();
            if (p.email() && !"off".equals(properties.emailProvider()) && !"test".equals(kind) && !Texts.APP_ONLY.contains(kind)) {
                delivery(id, "email");
            }
            if (p.sms() && p.phone() != null && Texts.SMS_KINDS.contains(kind) && !"off".equals(properties.smsProvider())) {
                delivery(id, "sms");
            }
            return id;
        });
    }

    /** The same notification to every admin. */
    public void notifyAdmins(String kind, Map<String, String> params, String link) {
        rls.asSystem(() -> jdbc.sql("select id from accounts.users where role = 'admin' and status = 'active'").query(UUID.class).list())
                .forEach(admin -> notify(admin, kind, params, link));
    }

    /** The admin's test: in the app, and by e-mail and SMS when the admin turned them on. */
    public UUID test(UUID userId) {
        UUID id = notify(userId, "test", Map.of(), "/notifications");
        if (id != null) {
            rls.asSystem(() -> {
                Prefs p = jdbc.sql("select email, sms, phone from notify.preferences where user_id = ?").param(userId)
                        .query((rs, n) -> new Prefs(rs.getBoolean(1), rs.getBoolean(2), rs.getString(3), null, List.of()))
                        .optional().orElse(new Prefs(true, false, null, null, List.of()));
                if (p.email() && !"off".equals(properties.emailProvider())) {
                    delivery(id, "email");
                }
                if (p.sms() && p.phone() != null && !"off".equals(properties.smsProvider())) {
                    delivery(id, "sms");
                }
            });
        }
        return id;
    }

    private void delivery(UUID notificationId, String channel) {
        jdbc.sql("insert into notify.deliveries (notification_id, channel) values (?, ?)").params(notificationId, channel).update();
    }

    // ------------------------------------------------------------------ the user's own (row-level security: their rows)

    public Inbox inbox(UUID me) {
        List<Item> items = jdbc.sql("select " + ITEM + " from notify.notifications where user_id = ? order by created_at desc limit 50")
                .param(me).query(Notifier::item).list();
        return new Inbox(items, unread(me));
    }

    public long unread(UUID me) {
        return jdbc.sql("select count(*) from notify.notifications where user_id = ? and read_at is null").param(me)
                .query(Long.class).single();
    }

    public void read(UUID me, UUID id) {
        if (jdbc.sql("update notify.notifications set read_at = coalesce(read_at, now()) where id = ? and user_id = ?")
                .params(id, me).update() == 0) {
            throw ApiException.notFound();
        }
    }

    public int readAll(UUID me) {
        return jdbc.sql("update notify.notifications set read_at = now() where user_id = ? and read_at is null").param(me).update();
    }

    public void delete(UUID me, UUID id) {
        if (jdbc.sql("delete from notify.notifications where id = ? and user_id = ?").params(id, me).update() == 0) {
            throw ApiException.notFound();
        }
    }

    public Prefs prefs(UUID me) {
        return jdbc.sql("""
                        select coalesce(p.email, true), coalesce(p.sms, false), p.phone, coalesce(p.language, u.locale),
                               coalesce(array_to_string(p.muted, ','), '')
                        from accounts.users u left join notify.preferences p on p.user_id = u.id where u.id = ?""")
                .param(me).query((rs, n) -> new Prefs(rs.getBoolean(1), rs.getBoolean(2), rs.getString(3), rs.getString(4),
                        split(rs.getString(5)))).optional().orElseThrow(ApiException::notFound);
    }

    public Prefs save(UUID me, Prefs p) {
        String phone = p.phone() == null || p.phone().isBlank() ? null : p.phone().replaceAll("[\\s.-]", "");
        if (phone != null && phone.startsWith("00")) {
            phone = "+" + phone.substring(2);
        }
        if (phone != null && !phone.matches("^\\+[1-9][0-9]{7,14}$")) {
            throw ApiException.badRequest("bad_phone", "Numéro au format international, par exemple +216 20 123 456.");
        }
        if (p.sms() && phone == null) {
            throw ApiException.badRequest("phone_needed", "Ajoutez un numéro pour recevoir des SMS.");
        }
        List<String> muted = p.muted() == null ? List.of() : p.muted().stream().filter(Texts.MUTABLE::contains).distinct().toList();
        jdbc.sql("""
                        insert into notify.preferences (user_id, email, sms, phone, language, muted, updated_at)
                        values (?, ?, ?, ?, ?, string_to_array(?, ','), now())
                        on conflict (user_id) do update set email = excluded.email, sms = excluded.sms, phone = excluded.phone,
                            language = excluded.language, muted = excluded.muted, updated_at = now()""")
                .params(me, p.email(), p.sms(), phone, p.language(), String.join(",", muted)).update();
        return prefs(me);
    }

    // ------------------------------------------------------------------ admin

    /** Providers and the last deliveries, with no address and no text. */
    public Map<String, Object> status() {
        return rls.asSystem(() -> {
            Map<String, Object> out = new LinkedHashMap<>();
            for (String channel : List.of("email", "sms")) {
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("chosen", "sms".equals(channel) ? properties.smsProvider() : properties.emailProvider());
                c.put("effective", properties.effective(channel));
                c.put("problem", properties.problem(channel));
                out.put(channel, c);
            }
            Map<String, Long> counts = new LinkedHashMap<>();
            jdbc.sql("select channel || '.' || status, count(*) from notify.deliveries where created_at > now() - interval '7 days' group by 1")
                    .query((rs, n) -> counts.put(rs.getString(1), rs.getLong(2))).list();
            out.put("last7Days", counts);
            out.put("notifications7Days", jdbc.sql("select count(*) from notify.notifications where created_at > now() - interval '7 days'")
                    .query(Long.class).single());
            List<Map<String, Object>> last = new ArrayList<>();
            jdbc.sql("""
                    select d.channel, d.status, d.provider, d.error, d.attempts, d.created_at, d.done_at, n.kind
                    from notify.deliveries d join notify.notifications n on n.id = d.notification_id
                    order by d.created_at desc limit 20""").query((rs, n) -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("channel", rs.getString(1));
                row.put("status", rs.getString(2));
                row.put("provider", rs.getString(3));
                row.put("error", rs.getString(4));
                row.put("attempts", rs.getInt(5));
                row.put("createdAt", rs.getObject(6, OffsetDateTime.class));
                row.put("doneAt", rs.getObject(7, OffsetDateTime.class));
                row.put("kind", rs.getString(8));
                return last.add(row);
            }).list();
            out.put("last", last);
            out.put("supportEmail", properties.supportEmail());
            out.put("contactEmail", properties.contactEmail());
            // What nextrole sent today, all kinds together, against the provider's daily limit.
            out.put("sentToday", mailer.sentToday());
            out.put("dailyLimit", properties.dailyLimit());
            return out;
        });
    }

    private static Item item(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new Item(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("title"), rs.getString("body"),
                rs.getString("link"), rs.getObject("created_at", OffsetDateTime.class), rs.getObject("read_at", OffsetDateTime.class));
    }

    private static List<String> split(String s) {
        return s == null || s.isBlank() ? List.of() : Arrays.asList(s.split(","));
    }
}
