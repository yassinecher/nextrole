package tn.nextrole.account;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Plays Google, GitHub and Microsoft on a free local port: the token endpoint gives the code back
 * as the access token, and the profile endpoints answer what the test put for that code.
 */
final class OAuthStub {

    /** The profile (OpenID userinfo, or GitHub's /user) per code. */
    final Map<String, String> users = new ConcurrentHashMap<>();
    /** GitHub's /user/emails per code. */
    final Map<String, String> emails = new ConcurrentHashMap<>();
    /** The token request form, per code. */
    final Map<String, Map<String, String>> tokenForms = new ConcurrentHashMap<>();

    private final HttpServer server;

    OAuthStub() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/token", this::token);
        server.createContext("/user", ex -> profile(ex, users));
        server.createContext("/emails", ex -> profile(ex, emails));
        server.start();
    }

    String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    private void token(HttpExchange ex) throws IOException {
        Map<String, String> form = new LinkedHashMap<>();
        for (String pair : new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).split("&")) {
            String[] kv = pair.split("=", 2);
            form.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8), kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
        }
        String code = form.getOrDefault("code", "");
        tokenForms.put(code, form);
        if (!users.containsKey(code)) {
            send(ex, 400, "{\"error\":\"invalid_grant\"}");
            return;
        }
        send(ex, 200, "{\"access_token\":\"" + code + "\",\"token_type\":\"bearer\"}");
    }

    private void profile(HttpExchange ex, Map<String, String> answers) throws IOException {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        String body = auth == null ? null : answers.get(auth.replaceFirst("^Bearer ", ""));
        if (body == null) {
            send(ex, 401, "{}");
            return;
        }
        send(ex, 200, body);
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
