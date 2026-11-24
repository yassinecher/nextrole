package tn.nextrole.account.user;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.account.audit.AuditLog;
import tn.nextrole.account.session.SessionService;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.Outbox;
import tn.nextrole.platform.web.ApiException;

/**
 * Admin: find accounts, change a role, disable or enable an account (S20). Runs as the admin (RLS).
 * A change signs the account out: its next sign-in carries the new rights.
 */
@RestController
@RequestMapping("/api/account/admin/users")
class AdminUserController {

    record AdminUserView(UUID id, String email, String displayName, String role, String status,
                         OffsetDateTime createdAt, OffsetDateTime lastLoginAt) {

        static AdminUserView of(UserRepository.UserRow row) {
            return new AdminUserView(row.id(), row.email(), row.displayName(), row.role().dbName(), row.status(),
                    row.createdAt(), row.lastLoginAt());
        }
    }

    /** {@code total} counts the accounts found; {@code byRole} counts every account. */
    record PageView(List<AdminUserView> items, int page, int size, long total, Map<String, Long> byRole) {
    }

    record UpdateUser(
            @Pattern(regexp = "candidate|coach|admin", message = "Rôle inconnu.") String role,
            @Pattern(regexp = "active|disabled", message = "Statut inconnu.") String status) {
    }

    @Service
    static class AdminUsers {

        private final UserRepository users;
        private final SessionService sessions;
        private final AuditLog audit;
        private final Outbox outbox;

        AdminUsers(UserRepository users, SessionService sessions, AuditLog audit, Outbox outbox) {
            this.users = users;
            this.sessions = sessions;
            this.audit = audit;
            this.outbox = outbox;
        }

        @Transactional
        UserRepository.UserRow update(UUID id, UpdateUser change) {
            UserRepository.UserRow before = users.findById(id).orElseThrow(ApiException::notFound);
            UserRepository.UserRow updated = users.updateRoleAndStatus(id, change.role(), change.status())
                    .orElseThrow(ApiException::notFound);
            Map<String, Object> details = new LinkedHashMap<>();
            if (change.role() != null && !change.role().equals(before.role().dbName())) {
                details.put("role", change.role());
                details.put("previousRole", before.role().dbName());
            }
            if (change.status() != null && !change.status().equals(before.status())) {
                details.put("status", change.status());
            }
            if (details.isEmpty()) {
                return updated;
            }
            sessions.deleteAllFor(id);
            if ("disabled".equals(details.get("status"))) {
                outbox.add(Event.Types.USER_DISABLED, Map.of("userId", id));
            }
            audit.record("account.user_updated", "user", id, details);
            return updated;
        }
    }

    private final UserRepository users;
    private final AdminUsers admin;

    AdminUserController(UserRepository users, AdminUsers admin) {
        this.users = users;
        this.admin = admin;
    }

    @GetMapping
    PageView list(@RequestParam(required = false) String q, @RequestParam(required = false) String role,
                  @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        String words = q == null || q.isBlank() ? null : q.strip();
        if (words != null && words.length() > 100) {
            throw ApiException.badRequest("query_too_long", "Recherche trop longue (100 caractères au plus).");
        }
        String safeRole = role == null || role.isBlank() || "all".equals(role) ? null : role;
        if (safeRole != null && !List.of("candidate", "coach", "admin").contains(safeRole)) {
            throw ApiException.badRequest("unknown_role", "Rôle inconnu.");
        }
        int safePage = Math.max(0, Math.min(page, 10_000));
        int safeSize = Math.max(1, Math.min(size, 100));
        List<AdminUserView> items = users.search(words, safeRole, safePage * safeSize, safeSize).stream()
                .map(AdminUserView::of).toList();
        return new PageView(items, safePage, safeSize, users.count(words, safeRole), users.countByRole());
    }

    @PatchMapping("/{id}")
    AdminUserView update(@PathVariable UUID id, @Valid @RequestBody UpdateUser body, @AuthenticationPrincipal Jwt jwt) {
        if (body.role() == null && body.status() == null) {
            throw ApiException.badRequest("nothing_to_change", "Rien à modifier.");
        }
        if (id.equals(UUID.fromString(jwt.getSubject()))) {
            throw ApiException.conflict("self_change", "Vous ne pouvez pas changer votre propre rôle ou statut.");
        }
        return AdminUserView.of(admin.update(id, body));
    }
}
