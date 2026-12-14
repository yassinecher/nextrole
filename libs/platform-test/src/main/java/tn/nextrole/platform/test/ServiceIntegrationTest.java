package tn.nextrole.platform.test;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tn.nextrole.platform.security.PlatformJwt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base of the services' integration tests: a throwaway Postgres 17 per service on {@code <service>_test},
 * reached as the NOBYPASSRLS application role like in the cluster; internal tokens signed by a test
 * key; HTTP helpers. Migrations refuse any database whose name does not end with {@code _test}.
 * <p>A service's test base calls {@link #database} from its {@code @DynamicPropertySource} and imports
 * {@link Support}.
 */
public abstract class ServiceIntegrationTest {

    public static final String INTERNAL_KEY = random() + random();
    public static final JsonMapper JSON = JsonMapper.builder().build();

    private static final KeyPair KEYS = ecKeyPair();
    private static final Map<String, PostgreSQLContainer> DATABASES = new ConcurrentHashMap<>();
    private static final Map<String, String[]> PASSWORDS = new ConcurrentHashMap<>();
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    /** Starts (once per JVM) the database of {@code service} and points the service at it. */
    public static void database(DynamicPropertyRegistry registry, String service) {
        PostgreSQLContainer postgres = DATABASES.computeIfAbsent(service, s -> {
            // Each test class with its own settings keeps its own pool of 10: the usual 100 connections run out (career, 2026-12-12)
            PostgreSQLContainer c = new PostgreSQLContainer("postgres:17-alpine").withDatabaseName(s + "_test")
                    .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=300");
            c.start();
            String owner = random();
            String app = random();
            try (Connection conn = DriverManager.getConnection(c.getJdbcUrl(), c.getUsername(), c.getPassword());
                 Statement st = conn.createStatement()) {
                st.execute("create role " + s + "_owner login password '" + owner + "'");
                st.execute("create role " + s + "_app login password '" + app + "' nobypassrls");
                st.execute("alter database " + s + "_test owner to " + s + "_owner");
            } catch (SQLException e) {
                throw new IllegalStateException("Could not prepare the test database", e);
            }
            PASSWORDS.put(s, new String[] {owner, app});
            return c;
        });
        String[] passwords = PASSWORDS.get(service);
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", () -> service + "_app");
        registry.add("spring.datasource.password", () -> passwords[1]);
        registry.add("spring.flyway.user", () -> service + "_owner");
        registry.add("spring.flyway.password", () -> passwords[0]);
        registry.add("nextrole.events.enabled", () -> "false");
        registry.add("nextrole.internal-api-key", () -> INTERNAL_KEY);
    }

    /** An internal token like account makes, for these audiences. */
    public static String token(UUID user, String role, String... audiences) {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(PlatformJwt.ISSUER)
                .subject(user.toString())
                .audience(List.of(audiences))
                .claim(PlatformJwt.ROLE_CLAIM, role)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .jwtID(UUID.randomUUID().toString())
                .build();
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).type(JOSEObjectType.JWT).build(), claims);
            jwt.sign(new ECDSASigner((ECPrivateKey) KEYS.getPrivate()));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String bearer(UUID user, String role, String... audiences) {
        return "Bearer " + token(user, role, audiences);
    }

    /** Checks the test tokens like the services check account's, and refuses migrations off *_test. */
    @TestConfiguration
    public static class Support {

        @Bean
        JwtDecoder testJwtDecoder(@Value("${nextrole.security.audience}") String audience) {
            var key = new com.nimbusds.jose.jwk.ECKey.Builder(com.nimbusds.jose.jwk.Curve.P_256, (ECPublicKey) KEYS.getPublic()).build();
            var processor = new com.nimbusds.jwt.proc.DefaultJWTProcessor<com.nimbusds.jose.proc.SecurityContext>();
            processor.setJWSKeySelector(new com.nimbusds.jose.proc.JWSVerificationKeySelector<>(JWSAlgorithm.ES256,
                    new com.nimbusds.jose.jwk.source.ImmutableJWKSet<>(new com.nimbusds.jose.jwk.JWKSet(key))));
            processor.setJWTClaimsSetVerifier((claims, context) -> {
                // Spring Security's validators check the time, the issuer and the audience
            });
            NimbusJwtDecoder decoder = new NimbusJwtDecoder(processor);
            decoder.setJwtValidator(PlatformJwt.validator(PlatformJwt.ISSUER, audience));
            return decoder;
        }

        @Bean
        FlywayMigrationStrategy onlyTestDatabases() {
            return flyway -> {
                try (Connection c = flyway.getConfiguration().getDataSource().getConnection();
                     Statement s = c.createStatement();
                     ResultSet rs = s.executeQuery("select current_database()")) {
                    rs.next();
                    String name = rs.getString(1);
                    if (!name.endsWith("_test")) {
                        throw new IllegalStateException("Tests run only on a *_test database, not " + name);
                    }
                } catch (SQLException e) {
                    throw new IllegalStateException(e);
                }
                flyway.migrate();
            };
        }
    }

    @LocalServerPort
    protected int port;

    protected HttpResponse<String> get(String path, String auth) {
        return send(HttpRequest.newBuilder(uri(path)).GET(), auth);
    }

    protected HttpResponse<String> post(String path, Object body, String auth) {
        return send(HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body(body))), auth);
    }

    protected HttpResponse<String> put(String path, Object body, String auth) {
        return send(HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body(body))), auth);
    }

    protected HttpResponse<String> patch(String path, Object body, String auth) {
        return send(HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(body(body))), auth);
    }

    protected HttpResponse<String> delete(String path, String auth) {
        return send(HttpRequest.newBuilder(uri(path)).DELETE(), auth);
    }

    /** One file in a multipart form, as a browser sends it. */
    protected HttpResponse<String> upload(String path, String field, String filename, byte[] file, String auth) {
        String boundary = "nr" + random();
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field + "\"; filename=\"" + filename
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        body.writeBytes(file);
        body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return send(HttpRequest.newBuilder(uri(path)).header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())), auth);
    }

    /** The internal key header instead of a user token: {@code internal()} as the auth argument. */
    protected static String internal() {
        return "internal";
    }

    public static JsonNode read(HttpResponse<String> response) {
        return JSON.readTree(response.body());
    }

    public static String random() {
        byte[] raw = new byte[24];
        new SecureRandom().nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    private static String body(Object body) {
        if (body == null) {
            return "{}";
        }
        return body instanceof String s ? s : JSON.writeValueAsString(body);
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static HttpResponse<String> send(HttpRequest.Builder request, String auth) {
        if ("internal".equals(auth)) {
            request.header("X-Internal-Key", INTERNAL_KEY);
        } else if (auth != null) {
            request.header("Authorization", auth);
        }
        try {
            return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static KeyPair ecKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
