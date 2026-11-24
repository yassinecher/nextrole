package tn.nextrole.platform.audit;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** S21 · Admin : journal. Admin only (row-level security and the /api/admin rule). */
@RestController
@RequestMapping("/api/admin/audit")
class AuditController {

    record Event(long id, OffsetDateTime at, UUID actorId, String actorName, String actorRole, String action,
                 String targetType, String targetId, Map<String, Object> details) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    AuditController(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @GetMapping
    @SuppressWarnings("unchecked")
    List<Event> list(@RequestParam(defaultValue = "100") int limit, @RequestParam(required = false) Long before) {
        int n = Math.max(1, Math.min(limit, 500));
        return jdbc.sql("""
                        select e.id, e.at, e.actor_id, u.display_name, e.actor_role, e.action, e.target_type, e.target_id,
                               e.details::text as details
                        from audit.events e left join accounts.users u on u.id = e.actor_id
                        where (cast(? as bigint) is null or e.id < ?)
                        order by e.id desc limit ?""")
                .params(before, before, n)
                .query((rs, i) -> new Event(rs.getLong("id"), rs.getObject("at", OffsetDateTime.class),
                        rs.getObject("actor_id", UUID.class), rs.getString("display_name"), rs.getString("actor_role"),
                        rs.getString("action"), rs.getString("target_type"), rs.getString("target_id"),
                        json.readValue(rs.getString("details"), Map.class)))
                .list();
    }
}
