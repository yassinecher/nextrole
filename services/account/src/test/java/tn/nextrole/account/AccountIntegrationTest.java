package tn.nextrole.account;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs account against a throwaway Postgres 17 (Testcontainers) on the database {@code account_test},
 * connected as a NOBYPASSRLS role like in the cluster, so every row-level security policy applies.
 * Nothing here can reach a real database: the migration refuses any database not named *_test.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // A new account opens at once here; the codes have their own class (EmailCodeFlowTest), which turns them on.
        properties = "nextrole.account.verify-email=false")
@Import(AccountIntegrationTest.TestDatabaseGuard.class)
abstract class AccountIntegrationTest {

    static final String ADMIN_EMAIL = "admin@nextrole.test";
    static final String ADMIN_PASSWORD = random();
    static final String INTERNAL_KEY = random() + random();
    /** Konnect sandbox and coach, played by a local stub. */
    static final KonnectStub KONNECT = new KonnectStub(INTERNAL_KEY);
    /** Google, GitHub and Microsoft, played by a local stub. */
    static final OAuthStub OAUTH = new OAuthStub();
    /** Brevo (e-mail and SMS), played by a local stub. */
    static final BrevoStub BREVO = new BrevoStub();
    /** Google's token endpoint and Gmail, for « Connecter Gmail », played by a local stub. */
    static final GmailStub GMAIL = new GmailStub();

    private static final String OWNER_PASSWORD = random();
    private static final String APP_PASSWORD = random();
    private static final String MAIL_TOKEN_KEY = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
    private static final KeyPair KEYS = ecKeyPair();
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("account_test");

    static {
        POSTGRES.start();
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement()) {
            s.execute("create role account_owner login password '" + OWNER_PASSWORD + "'");
            s.execute("create role account_app login password '" + APP_PASSWORD + "' nobypassrls");
            s.execute("alter database account_test owner to account_owner");
        } catch (SQLException e) {
            throw new IllegalStateException("Could not prepare the test database", e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "account_app");
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.user", () -> "account_owner");
        registry.add("spring.flyway.password", () -> OWNER_PASSWORD);
        registry.add("nextrole.account.internal-api-key", () -> INTERNAL_KEY);
        registry.add("nextrole.account.jwt-private-key", () -> Base64.getEncoder().encodeToString(KEYS.getPrivate().getEncoded()));
        registry.add("nextrole.account.jwt-public-key", () -> Base64.getEncoder().encodeToString(KEYS.getPublic().getEncoded()));
        registry.add("nextrole.account.open-registration", () -> "true");
        registry.add("nextrole.account.cookie-secure", () -> "false");
        registry.add("nextrole.account.seed.enabled", () -> "true");
        registry.add("nextrole.account.seed.admin-email", () -> ADMIN_EMAIL);
        registry.add("nextrole.account.seed.admin-password", () -> ADMIN_PASSWORD);
        // No RabbitMQ in these tests: the events wait in platform.outbox.
        registry.add("nextrole.events.enabled", () -> "false");
        registry.add("nextrole.payments.konnect-base-url", () -> KONNECT.baseUrl() + "/api/v2");
        registry.add("nextrole.payments.konnect-api-key", () -> KonnectStub.API_KEY);
        registry.add("nextrole.payments.konnect-wallet-id", () -> KonnectStub.WALLET);
        registry.add("nextrole.payments.coach-url", KONNECT::baseUrl);
        // The tests ask Konnect themselves: no sweep in the middle.
        registry.add("nextrole.payments.sweep-delay", () -> "1h");
        registry.add("nextrole.account.oauth.public-base-url", () -> "http://app.nextrole.test");
        registry.add("nextrole.notify.email-provider", () -> "brevo");
        registry.add("nextrole.notify.sms-provider", () -> "brevo");
        registry.add("nextrole.notify.brevo-api-key", () -> BrevoStub.API_KEY);
        registry.add("nextrole.notify.brevo-base-url", BREVO::baseUrl);
        registry.add("nextrole.notify.email-from", () -> "notifications@nextrole.test");
        registry.add("nextrole.notify.support-email", () -> "aide@nextrole.test");
        registry.add("nextrole.notify.contact-email", () -> "contact@nextrole.test");
        // The stub takes any address.
        registry.add("nextrole.notify.real-addresses-only", () -> "false");
        registry.add("nextrole.account.gmail.token-key", () -> MAIL_TOKEN_KEY);
        registry.add("nextrole.account.gmail.token-url", () -> GMAIL.baseUrl() + "/token");
        registry.add("nextrole.account.gmail.revoke-url", () -> GMAIL.baseUrl() + "/revoke");
        registry.add("nextrole.account.gmail.api-url", GMAIL::baseUrl);
        registry.add("nextrole.account.gmail.daily-limit", () -> "4");
        // The tests send the deliveries themselves (Dispatcher.round), never the timer.
        registry.add("nextrole.notify.first-run-ms", () -> "86400000");
        for (String p : List.of("google", "github", "microsoft")) {
            String at = "nextrole.account.oauth." + p + ".";
            registry.add(at + "client-id", () -> p + "-client");
            registry.add(at + "client-secret", () -> p + "-secret");
            registry.add(at + "authorize-url", () -> OAUTH.baseUrl() + "/authorize/" + p);
            registry.add(at + "token-url", () -> OAUTH.baseUrl() + "/token");
            registry.add(at + "user-url", () -> OAUTH.baseUrl() + "/user");
            registry.add(at + "emails-url", () -> OAUTH.baseUrl() + "/emails");
        }
    }

    /** Migrations, and therefore the whole test, stop unless the database name ends with _test. */
    @TestConfiguration
    static class TestDatabaseGuard {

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

    static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @LocalServerPort
    int port;

    HttpResponse<String> post(String path, String json, String... headers) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json == null ? "" : json));
        return send(request, headers);
    }

    HttpResponse<String> put(String path, String json, String... headers) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json));
        return send(request, headers);
    }

    HttpResponse<String> patch(String path, String json, String... headers) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(json));
        return send(request, headers);
    }

    HttpResponse<String> delete(String path, String... headers) {
        return send(HttpRequest.newBuilder(uri(path)).DELETE(), headers);
    }

    HttpResponse<String> get(String path, String... headers) {
        return send(HttpRequest.newBuilder(uri(path)).GET(), headers);
    }

    /** Opens a session the way the browser does and returns the raw cookie value. */
    String login(String email, String password) {
        HttpResponse<String> response = post("/api/account/auth/login", json("email", email, "password", password));
        if (response.statusCode() != 200) {
            throw new AssertionError("login answered " + response.statusCode() + ": " + response.body());
        }
        return sessionCookie(response).orElseThrow();
    }

    String register(String email, String password) {
        HttpResponse<String> response = post("/api/account/auth/register",
                json("email", email, "password", password, "displayName", "Test"));
        if (response.statusCode() != 201) {
            throw new AssertionError("register answered " + response.statusCode() + ": " + response.body());
        }
        return sessionCookie(response).orElseThrow();
    }

    /**
     * The same, from another client address (X-Forwarded-For, trusted from a private network as behind the gateway):
     * sign-ups are limited per address, and the test classes share one server.
     */
    String registerFrom(String address, String email, String password) {
        HttpResponse<String> response = post("/api/account/auth/register",
                json("email", email, "password", password, "displayName", "Test"), "X-Forwarded-For", address);
        if (response.statusCode() != 201) {
            throw new AssertionError("register answered " + response.statusCode() + ": " + response.body());
        }
        return sessionCookie(response).orElseThrow();
    }

    HttpResponse<String> exchange(String session, String audience, String key) {
        return post("/internal/sessions/exchange", json("token", session, "audience", audience), "X-Internal-Key", key);
    }

    /** What the gateway does: the session cookie for a token made for one service. */
    String tokenFor(String session, String audience) {
        HttpResponse<String> response = exchange(session, audience, INTERNAL_KEY);
        if (response.statusCode() != 200) {
            throw new AssertionError("exchange answered " + response.statusCode() + ": " + response.body());
        }
        return read(response).get("token").asString();
    }

    static Optional<String> sessionCookie(HttpResponse<String> response) {
        return setCookie(response, "nr_session").map(c -> c.substring("nr_session=".length(), c.indexOf(';')));
    }

    static Optional<String> setCookie(HttpResponse<String> response, String name) {
        List<String> cookies = response.headers().allValues("Set-Cookie");
        return cookies.stream().filter(c -> c.startsWith(name + "=")).findFirst();
    }

    static JsonNode read(HttpResponse<String> response) {
        return JSON.readTree(response.body());
    }

    /** The claims of a token, without checking it (account checks them in the tests that matter). */
    static JsonNode claims(String jwt) {
        String payload = jwt.split("\\.")[1];
        return JSON.readTree(new String(Base64.getUrlDecoder().decode(payload), StandardCharsets.UTF_8));
    }

    static String json(String... keyValues) {
        var node = JSON.createObjectNode();
        for (int i = 0; i < keyValues.length; i += 2) {
            node.put(keyValues[i], keyValues[i + 1]);
        }
        return JSON.writeValueAsString(node);
    }

    static String random() {
        byte[] raw = new byte[24];
        new SecureRandom().nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static HttpResponse<String> send(HttpRequest.Builder request, String... headers) {
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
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
