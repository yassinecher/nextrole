package tn.nextrole.account.audit;

import jakarta.servlet.http.HttpServletRequest;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.security.Actor;
import tn.nextrole.platform.security.ActorContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Append-only journal of what people and the system did (sign-ups, sign-ins, role changes,
 * payments, and the {@code audit.entry} events of the other services). The application role may
 * insert and read rows, never change or delete them. Never put a secret, a password, an e-mail or
 * the content of an answer in {@code details}.
 */
@Component
public class AuditLog {

    /** One line of the journal page (S21). The e-mail of the actor is shown to the admin only. */
    public record Entry(long id, OffsetDateTime at, UUID actorId, String actorRole, String actorEmail, String action,
                        String targetType, String targetId, JsonNode details, String ip) {
    }

    /** The journal's filter: action codes, {@code %} as a wildcard. */
    public static final Map<String, List<String>> KINDS = Map.of(
            "auth", List.of("account.login", "account.logout", "account.registered", "account.password_changed"),
            "denied", List.of("account.login_failed"),
            "accounts", List.of("account.user%", "account.deleted", "account.password_changed"),
            "ai", List.of("ai.%"),
            "coach", List.of("coach.%"),
            "career", List.of("career.%"),
            "payments", List.of("billing.%"));

    private static final Logger log = LoggerFactory.getLogger(AuditLog.class);
    private static final Pattern ACTION = Pattern.compile("[a-z][a-z0-9_.]{0,79}");
    private static final Pattern IP = Pattern.compile("[0-9a-fA-F:.]{2,45}");
    private static final List<String> ROLES = List.of("candidate", "coach", "admin", "system", "anon");

    private final JdbcClient jdbc;
    private final JsonMapper json;

    AuditLog(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** A line for the current actor, with the address of the current request when there is one. */
    public void record(String action, String targetType, Object targetId, Map<String, ?> details) {
        Actor actor = ActorContext.current();
        insert(actor.userId(), actor.role(), action, targetType, targetId == null ? null : targetId.toString(),
                details == null ? Map.of() : details, null, clientIp().orElse(null));
    }

    public void record(String action, String targetType, Object targetId) {
        record(action, targetType, targetId, Map.of());
    }

    /** An {@code audit.entry} event from another service (Outbox.audit). A bad entry goes to the dead letters. */
    public void record(Event event) {
        JsonNode p = event.payload();
        String action = text(p, "action");
        String role = text(p, "actorRole");
        if (action == null || !ACTION.matcher(action).matches() || role == null || !ROLES.contains(role)) {
            throw new IllegalArgumentException("Unreadable audit entry " + event.id());
        }
        String actorId = text(p, "actorId");
        JsonNode details = p.get("details");
        insert(actorId == null ? null : UUID.fromString(actorId), role, action, text(p, "targetType"),
                text(p, "targetId"), details == null || !details.isObject() ? Map.of() : details, event.occurredAt(), null);
    }

    /** Most recent first; {@code before} is the id of the last line already shown. */
    public List<Entry> page(String kind, Long before, int limit) {
        List<String> patterns = kind == null ? null : KINDS.get(kind);
        String array = patterns == null ? null : "{" + String.join(",", patterns) + "}";
        return jdbc.sql("""
                        select e.id, e.at, e.actor_id, e.actor_role, u.email, e.action, e.target_type, e.target_id,
                               e.details::text as details, host(e.ip) as ip
                        from audit.events e
                        left join accounts.users u on u.id = e.actor_id
                        where (cast(? as text[]) is null or e.action like any (cast(? as text[])))
                          and (cast(? as bigint) is null or e.id < ?)
                        order by e.id desc
                        limit ?""")
                .params(array, array, before, before, limit)
                .query((rs, n) -> new Entry(rs.getLong("id"), rs.getObject("at", OffsetDateTime.class),
                        rs.getObject("actor_id", UUID.class), rs.getString("actor_role"), rs.getString("email"),
                        rs.getString("action"), rs.getString("target_type"), rs.getString("target_id"),
                        json.readTree(rs.getString("details")), rs.getString("ip")))
                .list();
    }

    private void insert(UUID actorId, String actorRole, String action, String targetType, String targetId,
                        Object details, OffsetDateTime at, String ip) {
        try {
            jdbc.sql("""
                            insert into audit.events (at, actor_id, actor_role, action, target_type, target_id, details, ip)
                            values (coalesce(cast(? as timestamptz), now()), ?, ?, ?, ?, ?, cast(? as jsonb),
                                    cast(? as inet))""")
                    .params(at, actorId, actorRole, action, cut(targetType, 40), cut(targetId, 80),
                            json.writeValueAsString(details), ip)
                    .update();
        } catch (RuntimeException e) {
            log.error("Could not write the audit event {}", action, e);
            throw e;
        }
    }

    /** Tomcat already took the client address from the gateway's X-Forwarded-For. */
    private static Optional<String> clientIp() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return Optional.empty();
        }
        HttpServletRequest request = attributes.getRequest();
        String address = request.getRemoteAddr();
        return address != null && IP.matcher(address).matches() ? Optional.of(address) : Optional.empty();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }

    private static String cut(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
