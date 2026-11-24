package tn.nextrole.platform.security;

import java.util.UUID;

/**
 * Who a database connection works for: set as {@code app.user_id} and {@code app.role} on every
 * connection, where the row-level security policies read it.
 */
public record Actor(UUID userId, String role) {

    /** Background work (jobs, event listeners, seeding) and a service's own checks. */
    public static final Actor SYSTEM = new Actor(null, "system");
    public static final Actor ANONYMOUS = new Actor(null, "anon");

    public static Actor of(UUID userId, Role role) {
        return new Actor(userId, role.dbName());
    }
}
