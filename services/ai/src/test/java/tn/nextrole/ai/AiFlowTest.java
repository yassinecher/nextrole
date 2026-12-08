package tn.nextrole.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.ai.model.Scrubber;
import tn.nextrole.platform.test.ServiceIntegrationTest;
import tools.jackson.databind.JsonNode;

/**
 * The whole path of a call against a stub provider: a failing model hands over to the next, the
 * prompt leaves without e-mail or phone, usage is logged, the daily allowance holds, and only the
 * admin changes the configuration.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class AiFlowTest extends ServiceIntegrationTest {

    private static final List<String> PROMPTS = new CopyOnWriteArrayList<>();
    private static final List<String> KEYS = new CopyOnWriteArrayList<>();
    private static final List<String> VOICE = new CopyOnWriteArrayList<>();
    private static final List<String> SPEAK = new CopyOnWriteArrayList<>();
    private static final List<String> LIVE = new CopyOnWriteArrayList<>();
    private static final HttpServer STUB = stub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database(registry, "ai");
        registry.add("nextrole.ai.key-encryption-key", () -> java.util.Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("nextrole.ai.allow-local-http", () -> "true");
        registry.add("nextrole.ai.nvidia.api-key", () -> "");
        registry.add("nextrole.ai.whisper-url", () -> "http://localhost:" + STUB.getAddress().getPort());
        registry.add("nextrole.ai.gemini.key", () -> "gemini-test-key");
        registry.add("nextrole.ai.gemini.url", () -> "http://localhost:" + STUB.getAddress().getPort());
        registry.add("nextrole.ai.azure.key", () -> "azure-test-key");
        registry.add("nextrole.ai.azure.url", () -> "http://localhost:" + STUB.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        STUB.stop(0);
    }

    private final String admin = bearer(UUID.randomUUID(), "admin", "ai");

    @Test
    void chainFallsBackScrubsAndLogs() {
        String base = "http://localhost:" + STUB.getAddress().getPort();
        JsonNode provider = read(post("/api/ai/admin/providers",
                Map.of("name", "Stub", "baseUrl", base, "apiKey", "stub-key-123456789"), admin));
        assertThat(provider.get("keyHint").asString()).isEqualTo("stub-••••6789");
        assertThat(provider.toString()).doesNotContain("123456789");
        String providerId = provider.get("id").asString();
        String down = read(post("/api/ai/admin/models", Map.of("providerId", providerId, "model", "down-model"), admin)).get("id").asString();
        String good = read(post("/api/ai/admin/models", Map.of("providerId", providerId, "model", "good-model"), admin)).get("id").asString();
        assertThat(put("/api/ai/admin/chains/*", Map.of("modelIds", List.of(down, good)), admin).statusCode()).isEqualTo(200);

        UUID candidate = UUID.randomUUID();
        var answer = post("/internal/chat", Map.of(
                "task", "practice.questions",
                "json", true,
                "schema", Map.of("type", "object", "required", List.of("questions")),
                "redact", List.of("Sarra Mansour"),
                "messages", List.of(Map.of("role", "user",
                        "content", "Je suis Sarra Mansour, sarra@example.com, +216 22 123 456, chez Medina Soft de 2019 - 2023."))),
                bearer(candidate, "candidate", "coach", "ai"));
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        JsonNode result = read(answer);
        assertThat(result.get("model").asString()).isEqualTo("good-model");
        assertThat(result.get("data").get("questions").get(0).asString()).isEqualTo("Parlez-moi d’un projet.");

        String sent = PROMPTS.getLast();
        assertThat(sent).contains("\"json_schema\"", "\"required\":[\"questions\"]");
        assertThat(sent).contains("[e-mail]", "[téléphone]", "[nom]", "2019 - 2023", "Medina Soft")
                .doesNotContain("sarra@example.com", "22 123 456", "Mansour");
        assertThat(KEYS).allMatch("Bearer stub-key-123456789"::equals);

        JsonNode overview = read(get("/api/ai/admin/overview", admin));
        assertThat(overview.get("calls24h").asLong()).isGreaterThanOrEqualTo(2);
        assertThat(overview.get("errors24h").asLong()).isGreaterThanOrEqualTo(1);

        // The daily allowance: 1 call, already used
        assertThat(put("/api/ai/admin/settings", Map.of("dailyCallsPerUser", 1), admin).statusCode()).isEqualTo(200);
        var refused = post("/internal/chat", Map.of("task", "practice.questions",
                "messages", List.of(Map.of("role", "user", "content", "Encore"))), bearer(candidate, "candidate", "ai"));
        assertThat(refused.statusCode()).isEqualTo(429);
        assertThat(put("/api/ai/admin/settings", Map.of("dailyCallsPerUser", 200), admin).statusCode()).isEqualTo(200);

        // Work without a user: the internal key, or nothing at all
        assertThat(post("/internal/chat", Map.of("task", "offer.match",
                "messages", List.of(Map.of("role", "user", "content", "Bonjour"))), internal()).statusCode()).isEqualTo(200);
        assertThat(post("/internal/chat", Map.of("task", "offer.match",
                "messages", List.of(Map.of("role", "user", "content", "Bonjour"))), null).statusCode()).isEqualTo(403);
    }

    /** Somebody waits for the answer: the model that writes fastest goes first, unless the admin chose an order for the task. */
    @Test
    void quickestModelFirstWhenSomebodyWaits() {
        String base = "http://localhost:" + STUB.getAddress().getPort();
        String provider = read(post("/api/ai/admin/providers",
                Map.of("name", "Vitesse", "baseUrl", base, "apiKey", "stub-key-123456789"), admin)).get("id").asString();
        String slow = read(post("/api/ai/admin/models", Map.of("providerId", provider, "model", "slow-model"), admin)).get("id").asString();
        String quick = read(post("/api/ai/admin/models", Map.of("providerId", provider, "model", "quick-model"), admin)).get("id").asString();
        put("/api/ai/admin/chains/*", Map.of("modelIds", List.of(slow, quick)), admin);
        assertThat(model("cv.chat")).as("nothing measured yet: the admin's order").isEqualTo("slow-model");

        put("/api/ai/admin/chains/cv.offer", Map.of("modelIds", List.of(quick)), admin);
        for (int i = 0; i < 3; i++) {
            assertThat(model("cv.write")).isEqualTo("slow-model");
            assertThat(model("cv.offer")).isEqualTo("quick-model");
        }
        assertThat(model("cv.chat")).isEqualTo("quick-model");
        assertThat(model("letter.write")).isEqualTo("slow-model");
        put("/api/ai/admin/chains/cv.chat", Map.of("modelIds", List.of(slow, quick)), admin);
        assertThat(model("cv.chat")).isEqualTo("slow-model");
        put("/api/ai/admin/chains/cv.chat", Map.of("modelIds", List.of()), admin);
        put("/api/ai/admin/chains/cv.offer", Map.of("modelIds", List.of()), admin);
    }

    private String model(String task) {
        var answer = post("/internal/chat", Map.of("task", task, "messages", List.of(Map.of("role", "user", "content", "Bonjour"))), internal());
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        return read(answer).get("model").asString();
    }

    @Test
    void onlyTheAdminConfigures() {
        String candidate = bearer(UUID.randomUUID(), "candidate", "ai");
        assertThat(get("/api/ai/admin/overview", candidate).statusCode()).isEqualTo(403);
        assertThat(get("/api/ai/admin/overview", null).statusCode()).isEqualTo(401);
        assertThat(get("/api/ai/admin/overview", bearer(UUID.randomUUID(), "admin", "coach")).statusCode()).isEqualTo(401);
        assertThat(post("/api/ai/admin/providers", Map.of("name", "Plain", "baseUrl", "http://example.com", "apiKey", "k-123456789"),
                admin).statusCode()).isEqualTo(400);
    }

    @Test
    void scrubberKeepsDatesAndTakesContacts() {
        assertThat(Scrubber.scrub("Tél. 98 765 432 ou 0021698765432, www.site.tn, 2020-2024", List.of()))
                .isEqualTo("Tél. [téléphone] ou [téléphone], [lien] 2020-2024".replace("[lien] ", "[lien] "))
                .contains("2020-2024");
    }

    @Test
    void voiceBecomesText() {
        String user = bearer(UUID.randomUUID(), "candidate", "ai");
        var answer = upload("/api/ai/voice?lang=fr", "audio", "answer.webm", "OggS-sound".getBytes(StandardCharsets.UTF_8), user);
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        assertThat(read(answer).get("text").asString()).isEqualTo("Bonjour, je suis développeuse.");
        assertThat(VOICE.getLast()).isEqualTo("lang=fr 10");
        // A piece of a voice call: only inside an open call; the words before it help the transcription
        assertThat(upload("/api/ai/voice?lang=fr&live=true", "audio", "p.webm", "OggS".getBytes(StandardCharsets.UTF_8), user)
                .statusCode()).isEqualTo(429);
        assertThat(post("/api/ai/voice/sessions", Map.of("mode", "own"), user).statusCode()).isEqualTo(200);
        var piece = read(upload("/api/ai/voice?lang=fr&live=true&context=" + java.net.URLEncoder.encode("Spring Boot & Angular", StandardCharsets.UTF_8),
                "audio", "p.webm", "OggS".getBytes(StandardCharsets.UTF_8), user));
        assertThat(piece.get("spans").get(0).get(1).asDouble()).isEqualTo(3.9);
        assertThat(VOICE.getLast()).isEqualTo("lang=fr&live=1&context=Spring Boot & Angular 4");
        assertThat(upload("/api/ai/voice?lang=xx", "audio", "a.webm", "OggS".getBytes(StandardCharsets.UTF_8), user).statusCode()).isEqualTo(200);
        assertThat(VOICE.getLast()).startsWith("lang=auto");
        assertThat(read(upload("/api/ai/voice", "audio", "a.webm", "BAD".getBytes(StandardCharsets.UTF_8), user)).get("error").asString())
                .isEqualTo("unreadable_audio");
        assertThat(read(upload("/api/ai/voice", "audio", "a.webm", "DOWN".getBytes(StandardCharsets.UTF_8), user)).get("error").asString())
                .isEqualTo("voice_unavailable");
        assertThat(upload("/api/ai/voice", "audio", "a.webm", "OggS".getBytes(StandardCharsets.UTF_8), null).statusCode()).isEqualTo(401);
    }

    @Test
    void questionBecomesVoice() {
        String user = bearer(UUID.randomUUID(), "candidate", "ai");
        assertThat(read(get("/api/ai/speak", user)).get("voices").get("ar").asString()).isEqualTo("ar-TN-ReemNeural");
        var audio = post("/api/ai/speak", Map.of("text", "شنوّة الخدمة <اللي> تلوّج عليها؟ اكتب لي على ali@example.com", "lang", "ar"), user);
        assertThat(audio.statusCode()).as(audio.body()).isEqualTo(200);
        assertThat(audio.headers().firstValue("Content-Type").orElse("")).startsWith("audio/mpeg");
        String sent = SPEAK.getLast();
        assertThat(sent).contains("key=azure-test-key", "format=audio-24khz-48kbitrate-mono-mp3", "name='ar-TN-ReemNeural'", "<prosody rate='-20%'>", "&lt;اللي&gt;", "[e-mail]")
                .doesNotContain("ali@example.com");
        // The same question again: from the cache, Azure is not called
        int calls = SPEAK.size();
        assertThat(post("/api/ai/speak", Map.of("text", "شنوّة الخدمة <اللي> تلوّج عليها؟ اكتب لي على ali@example.com", "lang", "ar"), user).statusCode())
                .isEqualTo(200);
        assertThat(SPEAK).hasSize(calls);
        assertThat(post("/api/ai/speak", Map.of("text", "Bonjour", "lang", "xx"), user).statusCode()).isEqualTo(200);
        assertThat(SPEAK.getLast()).contains("fr-FR-DeniseNeural");
        assertThat(post("/api/ai/speak", Map.of("text", "Bonjour", "lang", "fr"), null).statusCode()).isEqualTo(401);
    }

    @Test
    void callGetsShortLivedDoors() {
        String user = bearer(UUID.randomUUID(), "candidate", "ai");
        assertThat(read(get("/api/ai/live", user)).get("enabled").asBoolean()).isTrue();
        // No door outside an open call (the plan's voice minutes)
        assertThat(post("/api/ai/live", Map.of("lang", "fr"), user).statusCode()).isEqualTo(429);
        assertThat(post("/api/ai/voice/sessions", Map.of("mode", "live"), user).statusCode()).isEqualTo(200);

        // The ear: text only, the names of the CV, the session's language (Arabic: Tunisian Arabic, for fusha and Derja)
        JsonNode ear = read(post("/api/ai/live", Map.of("lang", "fr", "words", List.of("Spring Boot", "ali@example.com")), user));
        assertThat(ear.get("url").asString()).startsWith("wss://generativelanguage.googleapis.com/").endsWith("?access_token=auth_tokens/t1");
        assertThat(LIVE.getLast()).contains("key=gemini-test-key", "gemini-3.5-transcribe-live", "\"Spring Boot\"", "fr-FR", "\"uses\":1", "\"disabled\":true")
                .doesNotContain("ali@example.com");
        post("/api/ai/live", Map.of("lang", "ar"), user);
        assertThat(LIVE.getLast()).contains("\"languageCodes\":[\"ar-TN\"]");

        // The voice: coach writes the instructions, they leave without the candidate's identity
        JsonNode voice = read(post("/internal/live", Map.of("lang", "en", "system", "You speak with Sarra Mansour, +216 22 123 456.",
                "redact", List.of("Sarra Mansour")), user));
        assertThat(voice.toString()).doesNotContain("gemini-test-key");
        assertThat(LIVE.getLast()).contains("gemini-4-live", "en-US", "[nom]").doesNotContain("Sarra", "22 123 456");
        assertThat(post("/api/ai/live", Map.of("lang", "fr"), null).statusCode()).isEqualTo(401);
        assertThat(post("/internal/live", Map.of("lang", "fr", "system", "x"), null).statusCode()).isEqualTo(401);
    }

    private static void pause() {
        try {
            Thread.sleep(150);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/chat/completions", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                KEYS.add(exchange.getRequestHeaders().getFirst("Authorization"));
                PROMPTS.add(body);
                boolean down = body.contains("\"down-model\"");
                if (body.contains("\"slow-model\"")) {
                    pause();
                }
                String reply = down ? "{\"error\":\"busy\"}" : """
                        {"choices":[{"message":{"content":"<think>hmm</think>Voici : ```json\\n{\\"questions\\":[\\"Parlez-moi d’un projet.\\"]}\\n```"}}],
                         "usage":{"prompt_tokens":40,"completion_tokens":12}}""";
                byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(down ? 503 : 200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.createContext("/transcribe", exchange -> {
                byte[] audio = exchange.getRequestBody().readAllBytes();
                VOICE.add(exchange.getRequestURI().getQuery() + " " + audio.length);
                String head = new String(audio, StandardCharsets.UTF_8);
                int status = head.startsWith("BAD") ? 400 : head.startsWith("DOWN") ? 503 : 200;
                byte[] bytes = (status == 200 ? "{\"text\":\"Bonjour, je suis développeuse.\",\"language\":\"fr\",\"seconds\":4.2,\"spans\":[[0.2,3.9]]}"
                        : "{\"error\":\"x\"}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.createContext("/v1beta/auth_tokens", exchange -> {
                LIVE.add("key=" + exchange.getRequestHeaders().getFirst("x-goog-api-key") + " "
                        + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] bytes = "{\"name\":\"auth_tokens/t1\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.createContext("/cognitiveservices/v1", exchange -> {
                String ssml = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                SPEAK.add("key=" + exchange.getRequestHeaders().getFirst("Ocp-Apim-Subscription-Key")
                        + " format=" + exchange.getRequestHeaders().getFirst("X-Microsoft-OutputFormat") + " " + ssml);
                byte[] bytes = "ID3-fake-mp3".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "audio/mpeg");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
