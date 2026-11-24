package tn.nextrole.account.token;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import tn.nextrole.account.AccountProperties;
import tn.nextrole.platform.security.PlatformJwt;
import tn.nextrole.platform.security.Role;

/** Signs the internal tokens (ES256) and publishes the public key (JWKS). */
@Component
public class TokenService {

    public record Issued(String token, long expiresIn) {
    }

    private final ECKey key;
    private final ECDSASigner signer;
    private final JWKSet publicKeys;
    private final Duration ttl;

    TokenService(AccountProperties properties) {
        try {
            KeyFactory factory = KeyFactory.getInstance("EC");
            ECPublicKey publicKey = (ECPublicKey) factory.generatePublic(
                    new X509EncodedKeySpec(Base64.getDecoder().decode(properties.jwtPublicKey().trim())));
            ECPrivateKey privateKey = (ECPrivateKey) factory.generatePrivate(
                    new PKCS8EncodedKeySpec(Base64.getDecoder().decode(properties.jwtPrivateKey().trim())));
            if (!Curve.P_256.equals(Curve.forECParameterSpec(publicKey.getParams()))) {
                throw new IllegalStateException("JWT_PUBLIC_KEY must be an EC P-256 key");
            }
            this.key = new ECKey.Builder(Curve.P_256, publicKey)
                    .privateKey(privateKey)
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.ES256)
                    .keyIDFromThumbprint()
                    .build();
            this.signer = new ECDSASigner(key);
            requireMatchingPair();
        } catch (GeneralSecurityException | IllegalArgumentException | JOSEException | ClassCastException e) {
            throw new IllegalStateException("JWT_PRIVATE_KEY and JWT_PUBLIC_KEY are not an EC P-256 key pair"
                    + " (node scripts/make-env.mjs)", e);
        }
        this.publicKeys = new JWKSet(key.toPublicJWK());
        this.ttl = properties.tokenTtl();
    }

    /** {@code audiences}: the service the token is made for first, then the services it may call for the user. */
    public Issued issue(UUID userId, Role role, List<String> audiences) {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(PlatformJwt.ISSUER)
                .subject(userId.toString())
                .audience(audiences)
                .claim(PlatformJwt.ROLE_CLAIM, role.dbName())
                .issueTime(Date.from(now))
                .notBeforeTime(Date.from(now))
                .expirationTime(Date.from(now.plus(ttl)))
                .jwtID(UUID.randomUUID().toString())
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256)
                .type(JOSEObjectType.JWT)
                .keyID(key.getKeyID())
                .build(), claims);
        try {
            jwt.sign(signer);
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not sign an internal token", e);
        }
        return new Issued(jwt.serialize(), ttl.toSeconds());
    }

    /** Public keys only: the private part never leaves this service. */
    public Map<String, Object> jwks() {
        return publicKeys.toJSONObject(true);
    }

    /** Account checks the tokens made for it with its own public key, without calling itself. */
    public JwtDecoder decoder(String audience) {
        DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
        processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.ES256, new ImmutableJWKSet<>(publicKeys)));
        processor.setJWTClaimsSetVerifier((claims, context) -> {
            // Spring Security's validators below check the time, the issuer and the audience.
        });
        NimbusJwtDecoder decoder = new NimbusJwtDecoder(processor);
        decoder.setJwtValidator(PlatformJwt.validator(PlatformJwt.ISSUER, audience));
        return decoder;
    }

    private void requireMatchingPair() throws JOSEException {
        JWSObject probe = new JWSObject(new JWSHeader(JWSAlgorithm.ES256), new Payload("key-check"));
        probe.sign(signer);
        if (!probe.verify(new ECDSAVerifier(key.toECPublicKey()))) {
            throw new IllegalStateException("JWT_PRIVATE_KEY does not match JWT_PUBLIC_KEY");
        }
    }
}
