package tn.nextrole.career.apply;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.platform.security.Actor;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.security.Role;

/**
 * Runs a piece of background work as the person it is for: their rows only (row-level security), and the AI called in their
 * name with a 5-minute token that account gives while their Gmail is connected.
 */
@Component
class AsPerson {

    private final AccountClient account;

    AsPerson(AccountClient account) {
        this.account = account;
    }

    <T> T run(UUID userId, Supplier<T> work) {
        AccountClient.BackgroundToken token = account.backgroundToken(userId);
        Instant now = Instant.now();
        Jwt jwt = Jwt.withTokenValue(token.token()).header("alg", "ES256").subject(userId.toString()).issuedAt(now)
                .expiresAt(now.plusSeconds(Math.max(30, token.expiresIn()))).build();
        SecurityContext before = SecurityContextHolder.getContext();
        SecurityContext mine = SecurityContextHolder.createEmptyContext();
        mine.setAuthentication(new JwtAuthenticationToken(jwt));
        SecurityContextHolder.setContext(mine);
        try {
            return ActorContext.callAs(Actor.of(userId, Role.fromDb(token.role())), work);
        } finally {
            SecurityContextHolder.setContext(before);
        }
    }
}
