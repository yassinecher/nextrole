package tn.nextrole.platform.security;

import java.util.Locale;
import java.util.Optional;

public enum Role {
    CANDIDATE, COACH, ADMIN;

    /** The value stored in the database, carried in the internal JWT and set in {@code app.role}. */
    public String dbName() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Role fromDb(String value) {
        return valueOf(value.toUpperCase(Locale.ROOT));
    }

    /** Empty for anything that is not exactly one of the three roles. */
    public static Optional<Role> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        for (Role role : values()) {
            if (role.dbName().equals(value)) {
                return Optional.of(role);
            }
        }
        return Optional.empty();
    }
}
