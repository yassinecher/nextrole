package tn.nextrole.account.audit;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.account.support.SupportService;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;

/** Admin: the journal (S21), 50 lines a page, most recent first. Runs as the admin (RLS). */
@RestController
@RequestMapping("/api/account/admin/audit")
class AuditController {

    static final int PAGE = 50;

    /** {@code next}: pass it as {@code before} for the older lines; null when there are none. */
    record PageView(List<AuditLog.Entry> items, Long next) {
    }

    private final AuditLog audit;

    AuditController(AuditLog audit) {
        this.audit = audit;
    }

    @GetMapping
    PageView list(@RequestParam(defaultValue = "all") String kind, @RequestParam(required = false) Long before) {
        if (!"all".equals(kind) && !AuditLog.KINDS.containsKey(kind)) {
            throw ApiException.badRequest("unknown_kind", "Filtre inconnu.");
        }
        List<AuditLog.Entry> items = audit.page("all".equals(kind) ? null : kind, before, PAGE);
        return new PageView(items, items.size() == PAGE ? items.getLast().id() : null);
    }

    /** The other services' journal lines arrive as {@code audit.entry} events. */
    @Component
    static class AuditEntries implements EventHandler {

        private final AuditLog audit;
        private final SupportService support;

        AuditEntries(AuditLog audit, SupportService support) {
            this.audit = audit;
            this.support = support;
        }

        @Override
        public String type() {
            return Event.Types.AUDIT_ENTRY;
        }

        @Override
        public void handle(Event event) {
            audit.record(event);
            JsonNode entry = event.payload();
            if ("coach.applied".equals(entry.path("action").asString("")) && entry.hasNonNull("actorId")) {
                support.coachApplied(UUID.fromString(entry.get("actorId").asString()));
            }
        }
    }
}
