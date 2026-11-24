package tn.nextrole.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/** What every service other than account does: check a token with the keys account publishes. */
class PlatformJwtTest {

    static ECKey key;
    static HttpServer jwks;
    static JwtDecoder decoder;

    @BeforeAll
    static void start() throws Exception {
        key = new ECKeyGenerator(Curve.P_256).keyIDFromThumbprint(true).generate();
        byte[] body = new JWKSet(key.toPublicJWK()).toString(true).getBytes(StandardCharsets.UTF_8);
        jwks = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwks.createContext("/internal/jwks", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        jwks.start();
        String uri = "http://127.0.0.1:" + jwks.getAddress().getPort() + "/internal/jwks";
        decoder = new PlatformSecurityAutoConfiguration().platformJwtDecoder(
                new PlatformSecurityProperties("coach", PlatformJwt.ISSUER, uri));
    }

    @AfterAll
    static void stop() {
        jwks.stop(0);
    }

    @Test
    void aTokenForThisServiceGivesItsUserAndRole() throws Exception {
        UUID user = UUID.randomUUID();
        Jwt jwt = decoder.decode(sign(key, "coach", user.toString(), "coach", 300));

        Actor actor = PlatformJwt.actor(jwt);
        assertThat(actor.userId()).isEqualTo(user);
        assertThat(actor.role()).isEqualTo("coach");
        assertThat(PlatformJwt.authentication(jwt).getAuthorities()).extracting(Object::toString).containsExactly("ROLE_COACH");
    }

    @Test
    void otherAudiencesRolesKeysAndOldTokensAreRefused() throws Exception {
        String user = UUID.randomUUID().toString();
        assertThatThrownBy(() -> decoder.decode(sign(key, "career", user, "coach", 300))).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoder.decode(sign(key, "coach", user, "owner", 300))).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoder.decode(sign(key, "coach", "not-a-uuid", "coach", 300))).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoder.decode(sign(key, "coach", user, "coach", -120))).isInstanceOf(JwtException.class);
        ECKey other = new ECKeyGenerator(Curve.P_256).keyID(key.getKeyID()).generate();
        assertThatThrownBy(() -> decoder.decode(sign(other, "coach", user, "coach", 300))).isInstanceOf(JwtException.class);
    }

    private static String sign(ECKey signingKey, String audience, String subject, String role, long ttlSeconds)
            throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(PlatformJwt.ISSUER)
                .audience(audience)
                .subject(subject)
                .claim(PlatformJwt.ROLE_CLAIM, role)
                .issueTime(Date.from(now.minusSeconds(Math.max(0, -ttlSeconds) + 10)))
                .expirationTime(Date.from(now.plusSeconds(ttlSeconds)))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).type(JOSEObjectType.JWT)
                .keyID(signingKey.getKeyID()).build(), claims);
        jwt.sign(new ECDSASigner(signingKey));
        return jwt.serialize();
    }
}
