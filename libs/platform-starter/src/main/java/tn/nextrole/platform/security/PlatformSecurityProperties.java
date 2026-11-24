package tn.nextrole.platform.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param audience this service's name; a token made for another service is refused
 * @param issuer   who signs the internal tokens
 * @param jwksUri  where {@code account} publishes its public keys (not needed by account itself)
 */
@ConfigurationProperties("nextrole.security")
public record PlatformSecurityProperties(
        String audience,
        @DefaultValue(PlatformJwt.ISSUER) String issuer,
        String jwksUri) {
}
