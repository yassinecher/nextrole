package tn.nextrole.platform.security;

import java.util.UUID;

/** The signed-in user, as the session cookie resolved it. */
public record AuthenticatedUser(UUID id, Role role, String displayName, String email, String locale) {
}
