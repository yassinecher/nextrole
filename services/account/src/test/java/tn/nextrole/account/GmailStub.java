package tn.nextrole.account;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Plays Google for « Connecter Gmail » on a free local port: the token endpoint (a code, then a refresh token), the
 * revocation and Gmail's {@code messages/send}. No test ever reaches Google.
 */
final class GmailStub {

    static final String SEND = "https://www.googleapis.com/auth/gmail.send";

    /** @param expiresIn of the first access token; 60 makes the service ask for a new one at the first mail */
    record Person(String email, boolean verified, String scope, boolean refresh, int expiresIn) {
        static Person of(String email) {
            return new Person(email, true, "openid email " + SEND, true, 3600);
        }
    }

    record Sent(String bearer, String message) {
        String header(String name) {
            return message.lines().takeWhile(l -> !l.isBlank()).filter(l -> l.startsWith(name + ": ")).findFirst()
                    .map(l -> l.substring(name.length() + 2)).orElse("");
        }

        /** The text of the first base64 part. */
        String text() {
            String part = message.substring(message.indexOf("Content-Transfer-Encoding: base64"));
            String encoded = part.substring(part.indexOf("\r\n\r\n") + 4);
            int end = encoded.indexOf("--nr_");
            return new String(Base64.getMimeDecoder().decode(end < 0 ? encoded : encoded.substring(0, end)), StandardCharsets.UTF_8);
        }
    }

    record Answer(int status, String body) {
    }

    /** Who signs in at Google, per code. */
    final Map<String, Person> codes = new ConcurrentHashMap<>();
    /** The form of the last token call, per code or refresh token. */
    final Map<String, Map<String, String>> forms = new ConcurrentHashMap<>();
    /** Refresh tokens Google no longer accepts. */
    final Set<String> closed = ConcurrentHashMap.newKeySet();
    final List<String> revoked = new CopyOnWriteArrayList<>();
    final List<Sent> sent = new CopyOnWriteArrayList<>();
    /** What Gmail answers to the next mails, in order; then 200. */
    final ConcurrentLinkedQueue<Answer> answers = new ConcurrentLinkedQueue<>();
    private final AtomicInteger count = new AtomicInteger();
    private final HttpServer server;

    GmailStub() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/token", this::token);
        server.createContext("/revoke", ex -> {
            revoked.add(form(ex).getOrDefault("token", ""));
            answer(ex, 200, "{}");
        });
        server.createContext("/gmail/v1/users/me/messages/send", this::send);
        server.start();
    }

    String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    private void token(HttpExchange ex) throws IOException {
        Map<String, String> form = form(ex);
        if ("refresh_token".equals(form.get("grant_type"))) {
            String refresh = form.getOrDefault("refresh_token", "");
            forms.put(refresh, form);
            if (closed.contains(refresh)) {
                answer(ex, 400, "{\"error\":\"invalid_grant\",\"error_description\":\"Token has been expired or revoked.\"}");
            } else {
                answer(ex, 200, "{\"access_token\":\"access-" + count.incrementAndGet() + "\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");
            }
            return;
        }
        String code = form.getOrDefault("code", "");
        forms.put(code, form);
        Person p = codes.get(code);
        if (p == null) {
            answer(ex, 400, "{\"error\":\"invalid_grant\"}");
            return;
        }
        String claims = "{\"iss\":\"https://accounts.google.com\",\"aud\":\"google-client\",\"sub\":\"1\",\"email\":\"" + p.email()
                + "\",\"email_verified\":" + p.verified() + "}";
        String id = encode("{\"alg\":\"none\"}") + "." + encode(claims) + ".x";
        answer(ex, 200, "{\"access_token\":\"access-" + code + "\",\"expires_in\":" + p.expiresIn() + ",\"token_type\":\"Bearer\",\"scope\":\""
                + p.scope() + "\",\"id_token\":\"" + id + "\"" + (p.refresh() ? ",\"refresh_token\":\"refresh-" + code + "\"" : "") + "}");
    }

    private void send(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Answer planned = answers.poll();
        if (planned != null && planned.status() != 200) {
            answer(ex, planned.status(), planned.body());
            return;
        }
        String raw = body.substring(body.indexOf("\"raw\":\"") + 7, body.lastIndexOf('"'));
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        sent.add(new Sent(auth == null ? "" : auth.replaceFirst("^Bearer ", ""),
                new String(Base64.getUrlDecoder().decode(raw), StandardCharsets.US_ASCII)));
        answer(ex, 200, "{\"id\":\"gmail-" + sent.size() + "\",\"threadId\":\"t\",\"labelIds\":[\"SENT\"]}");
    }

    private static String encode(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, String> form(HttpExchange ex) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        for (String pair : new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).split("&")) {
            String[] kv = pair.split("=", 2);
            out.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8), kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
        }
        return out;
    }

    private static void answer(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
