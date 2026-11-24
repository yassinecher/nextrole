package tn.nextrole.platform.audit;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tn.nextrole.platform.security.Actor;
import tn.nextrole.platform.security.ActorContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * Append-only journal of what people and the system did (sign-ups, role changes, AI settings,
 * payments). The application role may insert and read rows, never change or delete them.
 * Never put a secret, a password or the content of a recording in {@code details}.
 */
@Component
public class AuditLog {

    private static final Logger log = LoggerFactory.getLogger(AuditLog.class);

    private final JdbcClient jdbc;
    private final JsonMapper json;

    AuditLog(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void record(String action, String targetType, Object targetId, Map<String, ?> details) {
        Actor actor = ActorContext.current();
        try {
            jdbc.sql("""
                    insert into audit.events (actor_id, actor_role, action, target_type, target_id, details)
                    values (?, ?, ?, ?, ?, cast(? as jsonb))""")
                    .params(actor.userId(), actor.role(), action, targetType,
                            targetId == null ? null : targetId.toString(),
                            json.writeValueAsString(details == null ? Map.of() : details))
                    .update();
        } catch (RuntimeException e) {
            log.error("Could not write the audit event {}", action, e);
            throw e;
        }
    }

    public void record(String action, String targetType, Object targetId) {
        record(action, targetType, targetId, Map.of());
    }
}
