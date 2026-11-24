package tn.nextrole.platform.security;

import java.util.Locale;

public enum Role {
    CANDIDATE, COACH, ADMIN;

    /** The value stored in the database and set in {@code app.role}. */
    public String dbName() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Role fromDb(String value) {
        return valueOf(value.toUpperCase(Locale.ROOT));
    }
}
