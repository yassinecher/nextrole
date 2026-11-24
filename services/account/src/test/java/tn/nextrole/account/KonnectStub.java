package tn.nextrole.account;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Stands in for the Konnect sandbox (init-payment, payment details) and for coach's
 * {@code /internal/bookings/{id}}, on a free local port. Nothing leaves the machine.
 */
final class KonnectStub {

    static final String API_KEY = "test-konnect-key";
    static final String WALLET = "test-wallet";

    /** What account asked for, by payment reference. */
    final Map<String, JsonNode> initBodies = new ConcurrentHashMap<>();
    /** Konnect's side of each payment: status, amount, orderId. */
    final Map<String, ObjectNode> payments = new ConcurrentHashMap<>();
    /** coach's bookings, by id, as {@code /internal/bookings/{id}} answers them. */
    final Map<String, ObjectNode> bookings = new ConcurrentHashMap<>();
    final AtomicInteger detailCalls = new AtomicInteger();

    private final JsonMapper json = JsonMapper.builder().build();
    private final AtomicInteger counter = new AtomicInteger();
    private final HttpServer server;
    private final String internalKey;

    KonnectStub(String internalKey) {
        this.internalKey = internalKey;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/api/v2/payments", this::konnect);
        server.createContext("/internal/bookings/", this::booking);
        server.start();
    }

    String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    void complete(String ref) {
        payments.get(ref).put("status", "completed");
    }

    private void konnect(HttpExchange ex) throws IOException {
        if (!API_KEY.equals(ex.getRequestHeaders().getFirst("x-api-key"))) {
            send(ex, 401, "{\"errors\":[{\"message\":\"Unauthorized\"}]}");
            return;
        }
        String path = ex.getRequestURI().getPath();
        if ("POST".equals(ex.getRequestMethod()) && path.equals("/api/v2/payments/init-payment")) {
            JsonNode body = json.readTree(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String ref = "ref" + counter.incrementAndGet();
            initBodies.put(ref, body);
            ObjectNode payment = json.createObjectNode();
            payment.put("id", ref);
            payment.put("status", "pending");
            payment.put("amount", body.get("amount").asLong());
            payment.put("token", body.get("token").asString());
            payment.put("orderId", body.get("orderId").asString());
            payments.put(ref, payment);
            send(ex, 200, "{\"payUrl\":\"" + baseUrl() + "/pay/" + ref + "\",\"paymentRef\":\"" + ref + "\"}");
            return;
        }
        if ("GET".equals(ex.getRequestMethod()) && path.startsWith("/api/v2/payments/")) {
            detailCalls.incrementAndGet();
            ObjectNode payment = payments.get(path.substring("/api/v2/payments/".length()));
            if (payment == null) {
                send(ex, 404, "{\"errors\":[{\"message\":\"Not found\"}]}");
                return;
            }
            send(ex, 200, "{\"payment\":" + json.writeValueAsString(payment) + "}");
            return;
        }
        send(ex, 404, "{}");
    }

    private void booking(HttpExchange ex) throws IOException {
        if (!internalKey.equals(ex.getRequestHeaders().getFirst("X-Internal-Key"))) {
            send(ex, 403, "{}");
            return;
        }
        ObjectNode b = bookings.get(ex.getRequestURI().getPath().substring("/internal/bookings/".length()));
        if (b == null) {
            send(ex, 404, "{\"code\":\"not_found\"}");
        } else {
            send(ex, 200, json.writeValueAsString(b));
        }
    }

    private static void send(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
