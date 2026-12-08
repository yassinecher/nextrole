package tn.nextrole.account.user;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tn.nextrole.account.audit.AuditLog;
import tn.nextrole.account.notify.Notifier;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tn.nextrole.platform.security.Role;

/**
 * coach approved or suspended a coach (S57): the account gets the coach role, or goes back to
 * candidate. An admin keeps their role. The next request already carries the new role: the gateway
 * reads it from the session at each exchange.
 */
@Component
class CoachRoleEvents implements EventHandler {

    private final UserRepository users;
    private final AuditLog audit;
    private final Notifier notifier;

    CoachRoleEvents(UserRepository users, AuditLog audit, Notifier notifier) {
        this.users = users;
        this.audit = audit;
        this.notifier = notifier;
    }

    @Override
    public String type() {
        return Event.Types.COACH_STATUS_CHANGED;
    }

    @Override
    public void handle(Event event) {
        UUID userId = UUID.fromString(event.payload().get("userId").asString());
        String status = event.payload().get("status").asString();
        users.findById(userId).ifPresent(user -> {
            Role role = user.role();
            String next = switch (status) {
                case "approved" -> role == Role.CANDIDATE ? "coach" : null;
                case "suspended", "rejected" -> role == Role.COACH ? "candidate" : null;
                default -> null;
            };
            if (next == null) {
                return;
            }
            users.updateRoleAndStatus(userId, next, null);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("role", next);
            details.put("previousRole", role.dbName());
            details.put("reason", "coach_" + status);
            audit.record("account.user_updated", "user", userId, details);
            if ("coach".equals(next)) {
                notifier.notify(userId, "coach_approved", Map.of(), "/pro");
            }
        });
    }
}
