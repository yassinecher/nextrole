package tn.nextrole.platform.events;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tn.nextrole.platform.security.Actor;
import tn.nextrole.platform.security.ActorContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes an event in the current transaction: it leaves only if the data it talks about is saved,
 * and it is not lost when RabbitMQ is down ({@link OutboxRelay} publishes it later).
 */
public class Outbox {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public Outbox(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public UUID add(String type, Object payload) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into platform.outbox (id, type, payload) values (?, ?, cast(? as jsonb))")
                .params(id, type, json.writeValueAsString(payload))
                .update();
        return id;
    }

    /**
     * A line for the journal of account (S21), from another service. Never put a secret, a name, an
     * e-mail or the content of an answer in {@code details}.
     */
    public UUID audit(String action, String targetType, Object targetId, Map<String, ?> details) {
        Actor actor = ActorContext.current();
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("actorId", actor.userId());
        entry.put("actorRole", actor.role());
        entry.put("action", action);
        entry.put("targetType", targetType);
        entry.put("targetId", targetId == null ? null : targetId.toString());
        entry.put("details", details == null ? Map.of() : details);
        return add(Event.Types.AUDIT_ENTRY, entry);
    }
}
