package tn.nextrole.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The gateway in front of a stand-in for account and the other services (a tiny HTTP server that
 * answers the session exchange and echoes the headers it received).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayEdgeTest {

    static final String KEY = "internal-key-internal-key-internal-key";
    static final String ORIGIN = "http://localhost:3400";
    static final String SESSION = "s".repeat(43);
    static final String UNKNOWN_SESSION = "u".repeat(43);
    static final String FAILING_SESSION = "f".repeat(43);
    static final String CSRF = "c".repeat(43);

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final Map<String, Map<String, String>> SEEN = new ConcurrentHashMap<>();
    static final HttpServer STUB = startStub();
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String stub = "http://127.0.0.1:" + STUB.getAddress().getPort();
        registry.add("nextrole.gateway.account-url", () -> stub);
        registry.add("nextrole.gateway.internal-api-key", () -> KEY);
        registry.add("nextrole.gateway.app-origin", () -> ORIGIN);
        registry.add("nextrole.gateway.cookie-secure", () -> "false");
        String routes = "spring.cloud.gateway.server.webmvc.routes";
        registry.add(routes + "[0].id", () -> "account");
        registry.add(routes + "[0].uri", () -> stub);
        registry.add(routes + "[0].predicates[0]", () -> "Path=/api/account/**");
        registry.add(routes + "[1].id", () -> "coach");
        registry.add(routes + "[1].uri", () -> stub);
        registry.add(routes + "[1].predicates[0]", () -> "Path=/api/coach/**");
        // Nothing listens on port 9: the service is down.
        registry.add(routes + "[2].id", () -> "career");
        registry.add(routes + "[2].uri", () -> "http://127.0.0.1:9");
        registry.add(routes + "[2].predicates[0]", () -> "Path=/api/career/**");
    }

    @AfterAll
    static void stopStub() {
        STUB.stop(0);
    }

    @LocalServerPort
    int port;

    @Test
    void theCsrfCookieIsReadableByThePage() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri("/api/csrf")).GET());

        assertThat(response.statusCode()).isEqualTo(204);
        String cookie = response.headers().firstValue("Set-Cookie").orElseThrow();
        assertThat(cookie).startsWith("XSRF-TOKEN=").contains("SameSite=Lax").doesNotContain("HttpOnly");
    }

    @Test
    void writesNeedTheCsrfTokenAndTheAppOrigin() throws Exception {
        String login = "/api/account/auth/login";
        assertThat(send(post(login)).statusCode()).isEqualTo(403);
        assertThat(send(post(login).header("Cookie", "XSRF-TOKEN=" + CSRF)
                .header("X-XSRF-TOKEN", "d".repeat(43))).statusCode()).isEqualTo(403);
        assertThat(send(post(login).header("Cookie", "XSRF-TOKEN=" + CSRF).header("X-XSRF-TOKEN", CSRF)
                .header("Origin", "https://evil.example")).statusCode()).isEqualTo(403);
        HttpResponse<String> refused = send(post(login));
        assertThat(JSON.readTree(refused.body()).get("error").asString()).isEqualTo("csrf");

        HttpResponse<String> accepted = send(post(login).header("Cookie", "XSRF-TOKEN=" + CSRF)
                .header("X-XSRF-TOKEN", CSRF).header("Origin", ORIGIN));
        assertThat(accepted.statusCode()).isEqualTo(200);
    }

    @Test
    void accountGetsItsTokenAndOnlyItsOwnCookie() throws Exception {
        HttpResponse<String> response = send(post("/api/account/auth/logout")
                .header("Cookie", "nr_session=" + SESSION + "; XSRF-TOKEN=" + CSRF + "; tracker=1")
                .header("X-XSRF-TOKEN", CSRF)
                .header("Authorization", "Bearer forged")
                .header("X-Internal-Key", "forged")
                // Tomcat keeps only the last address a trusted proxy added (Traefik in the cluster).
                .header("X-Forwarded-For", "6.6.6.6, 7.7.7.7"));

        assertThat(response.statusCode()).isEqualTo(200);
        Map<String, String> seen = SEEN.get("/api/account/auth/logout");
        assertThat(seen.get("cookie")).isEqualTo("nr_session=" + SESSION);
        assertThat(seen.get("authorization")).isEqualTo("Bearer token-for-account");
        assertThat(seen).doesNotContainKeys("x-internal-key", "x-xsrf-token");
        assertThat(seen.get("x-forwarded-for")).isEqualTo("7.7.7.7");
        assertThat(seen.get("x-request-id")).isNotBlank();
    }

    @Test
    void otherServicesGetATokenAndNoCookie() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri("/api/coach/sessions"))
                .header("Cookie", "nr_session=" + SESSION + "; XSRF-TOKEN=" + CSRF)
                .header("X-Request-Id", "req-12345678").GET());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("X-Request-Id")).hasValue("req-12345678");
        Map<String, String> seen = SEEN.get("/api/coach/sessions");
        assertThat(seen.get("authorization")).isEqualTo("Bearer token-for-coach");
        assertThat(seen).doesNotContainKey("cookie");
        assertThat(seen.get("x-request-id")).isEqualTo("req-12345678");
    }

    @Test
    void anUnknownSessionIsForwardedWithoutToken() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri("/api/coach/public"))
                .header("Cookie", "nr_session=" + UNKNOWN_SESSION)
                .header("Authorization", "Bearer forged").GET());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(SEEN.get("/api/coach/public")).doesNotContainKey("authorization");
    }

    @Test
    void accountOrAServiceDownGives503() throws Exception {
        HttpResponse<String> accountDown = send(HttpRequest.newBuilder(uri("/api/coach/sessions"))
                .header("Cookie", "nr_session=" + FAILING_SESSION).GET());
        assertThat(accountDown.statusCode()).isEqualTo(503);
        assertThat(JSON.readTree(accountDown.body()).get("error").asString()).isEqualTo("unavailable");

        HttpResponse<String> serviceDown = send(HttpRequest.newBuilder(uri("/api/career/offers")).GET());
        assertThat(serviceDown.statusCode()).isEqualTo(503);
        assertThat(JSON.readTree(serviceDown.body()).get("error").asString()).isEqualTo("unavailable");
    }

    @Test
    void unknownPathsAndInternalRoutesAreNotServed() throws Exception {
        assertThat(send(HttpRequest.newBuilder(uri("/api/billing/x")).GET()).statusCode()).isEqualTo(404);
        assertThat(send(HttpRequest.newBuilder(uri("/internal/jwks")).GET()).statusCode()).isEqualTo(404);
    }

    private HttpRequest.Builder post(String path) {
        return HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}"));
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpServer startStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/internal/sessions/exchange", GatewayEdgeTest::exchange);
            server.createContext("/api/", exchange -> {
                Map<String, String> headers = new HashMap<>();
                exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(), String.join(",", values)));
                SEEN.put(exchange.getRequestURI().getPath(), headers);
                exchange.getRequestBody().readAllBytes();
                reply(exchange, 200, "{\"ok\":true}");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void exchange(HttpExchange exchange) throws IOException {
        if (!KEY.equals(exchange.getRequestHeaders().getFirst("X-Internal-Key"))) {
            reply(exchange, 403, "{\"error\":\"forbidden\"}");
            return;
        }
        JsonNode body = JSON.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        String token = body.get("token").asString();
        String audience = body.get("audience").asString();
        if (SESSION.equals(token)) {
            reply(exchange, 200, JSON.writeValueAsString(Map.of("token", "token-for-" + audience, "expiresIn", 300,
                    "userId", "7f1d3c1e-0000-4000-8000-000000000001", "role", "candidate")));
        } else if (FAILING_SESSION.equals(token)) {
            reply(exchange, 500, "{\"error\":\"internal\"}");
        } else {
            reply(exchange, 401, "{\"error\":\"invalid_session\"}");
        }
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().put("Content-Type", List.of("application/json"));
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
