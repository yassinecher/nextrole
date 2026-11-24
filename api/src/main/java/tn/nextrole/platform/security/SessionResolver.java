package tn.nextrole.platform.security;

import java.util.Optional;

/** Turns the raw session cookie into a user. Implemented by the accounts module. */
public interface SessionResolver {

    Optional<AuthenticatedUser> resolve(String rawToken);
}
