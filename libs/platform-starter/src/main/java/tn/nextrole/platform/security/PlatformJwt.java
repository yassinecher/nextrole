package tn.nextrole.platform.security;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * The internal token the gateway gets from {@code account} for one service: ES256, 5 minutes,
 * {@code sub} = user id, {@code aud} = the one service it is for, {@code role} = candidate, coach
 * or admin. It never reaches the browser.
 */
public final class PlatformJwt {

    public static final String ISSUER = "nextrole-account";
    public static final String ROLE_CLAIM = "role";

    private PlatformJwt() {
    }

    public static OAuth2TokenValidator<Jwt> validator(String issuer, String audience) {
        if (audience == null || audience.isBlank()) {
            throw new IllegalStateException("nextrole.security.audience must name this service");
        }
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<List<String>>(JwtClaimNames.AUD, aud -> aud != null && aud.contains(audience)),
                new JwtClaimValidator<String>(JwtClaimNames.SUB, sub -> parseUuid(sub).isPresent()),
                new JwtClaimValidator<String>(ROLE_CLAIM, role -> Role.parse(role).isPresent()));
    }

    /** Spring Security's view of the token: the role becomes {@code ROLE_CANDIDATE}, and so on. */
    public static JwtAuthenticationToken authentication(Jwt jwt) {
        Role role = Role.parse(jwt.getClaimAsString(ROLE_CLAIM)).orElseThrow();
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_" + role.name())),
                jwt.getSubject());
    }

    public static Actor actor(Jwt jwt) {
        return Actor.of(UUID.fromString(jwt.getSubject()), Role.parse(jwt.getClaimAsString(ROLE_CLAIM)).orElseThrow());
    }

    private static Optional<UUID> parseUuid(String value) {
        try {
            return value == null ? Optional.empty() : Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
