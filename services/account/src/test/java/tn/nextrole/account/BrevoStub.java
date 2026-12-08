package tn.nextrole.account;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Plays Brevo's e-mail and SMS endpoints on a free local port; keeps what it received. */
final class BrevoStub {

    static final String API_KEY = "brevo-test-key";
    final List<String> emails = new CopyOnWriteArrayList<>();
    final List<String> sms = new CopyOnWriteArrayList<>();
    /** The next calls answer this status (200 when 0). */
    volatile int failWith;
    private final HttpServer server;

    BrevoStub() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/v3/smtp/email", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            boolean keyed = API_KEY.equals(ex.getRequestHeaders().getFirst("api-key"));
            int status = !keyed ? 401 : failWith != 0 ? failWith : 201;
            if (status == 201) {
                emails.add(body);
            }
            ex.sendResponseHeaders(status, -1);
            ex.close();
        });
        server.createContext("/v3/transactionalSMS/sms", ex -> {
            sms.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            ex.sendResponseHeaders(201, -1);
            ex.close();
        });
        server.start();
    }

    String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort() + "/v3";
    }
}
