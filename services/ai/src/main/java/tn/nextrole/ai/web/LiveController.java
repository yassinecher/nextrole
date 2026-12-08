package tn.nextrole.ai.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import java.util.UUID;
import tn.nextrole.ai.AiProperties;
import tn.nextrole.ai.model.UsageRecorder;
import tn.nextrole.ai.model.VoiceSessions;
import tn.nextrole.ai.model.Scrubber;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tn.nextrole.platform.web.ServiceClients;
import tools.jackson.databind.JsonNode;

/**
 * The voice call with Gemini Live. The browser talks to Google directly, with a token that lasts a few minutes, opens one
 * connection only and cannot change what is written here; the key never leaves the server. Two connections: the ear writes
 * what the candidate says while they say it, the voice is the recruiter, who gets text only.
 *
 * <p>Free offer of Google AI Studio: Google may use what is said to improve its products (the privacy page says so). It is
 * the call's voice and ear by default (user decision 2026-12-05); nextrole's own take over without a word when it fails, and
 * for people in the EEA, Switzerland or the United Kingdom, for whom the free offer is not (Google's terms, read 2026-12-05).
 * API: aistudio.google.com/docs/live-api (read and tried on 2026-12-05).
 */
@RestController
class LiveController {

    record Status(boolean enabled) {
    }

    /** @param words names the candidate may say (« Spring Boot »): they are then well written */
    record EarBody(String lang, @Size(max = 100) List<@Size(max = 60) String> words, UUID session) {
    }

    record VoiceBody(String lang, @NotBlank @Size(max = 24_000) String system, @Size(max = 20) List<@Size(max = 80) String> redact,
                     UUID session) {
    }

    /** Where the browser connects; the address holds the token. */
    record Door(String url, String model) {
    }

    private static final Logger log = LoggerFactory.getLogger(LiveController.class);
    private static final String SOCKET = "wss://generativelanguage.googleapis.com/ws/"
            + "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContentConstrained?access_token=";
    private static final String EAR = "models/gemini-3.5-transcribe-live";
    private static final String VOICE = "models/gemini-4-live";
    private static final String VOICE_NAME = "Kore";
    /** The provider's name in ai.prices. */
    static final String GOOGLE = "Google Gemini";
    /** The voice's language; tn: Tunisian Derja. */
    private static final Map<String, String> TAGS = Map.of("fr", "fr-FR", "en", "en-US", "it", "it-IT", "es", "es-ES", "de", "de-DE",
            "ar", "ar-XA", "tn", "ar-TN");
    /**
     * What the ear expects. Arabic without a language: Google guessed Italian or Portuguese from a Tunisian voice (staging,
     * 2026-12-05). With Tunisian Arabic, standard Arabic and Derja are both right, the French and English words Tunisians
     * mix in too, and an answer wholly in French is still written in French. Not French as a second language: after a pause,
     * the end of a Derja answer was then lost (tried on 2026-12-05).
     */
    private static final List<String> TUNISIAN = List.of("ar-TN");
    private static final Map<String, List<String>> HEARD = Map.of("fr", List.of("fr-FR"), "en", List.of("en-US"), "it", List.of("it-IT"),
            "es", List.of("es-ES"), "de", List.of("de-DE"), "ar", TUNISIAN, "tn", TUNISIAN);
    /** The call says itself when somebody starts and stops: Google's own rule (a silence) would cut people who think. */
    private static final Map<String, Object> BY_HAND = Map.of("automaticActivityDetection", Map.of("disabled", true));

    private final AiProperties.Gemini gemini;
    private final RestClient http;
    private final RateLimiter limits;
    private final UsageRecorder usage;
    private final VoiceSessions voices;

    LiveController(AiProperties properties, RateLimiter limits, UsageRecorder usage, VoiceSessions voices) {
        this.usage = usage;
        this.voices = voices;
        this.gemini = properties.gemini();
        this.http = gemini.enabled() ? ServiceClients.create(gemini.url(), Duration.ofSeconds(8)) : null;
        this.limits = limits;
    }

    @GetMapping("/api/ai/live")
    Status status() {
        return new Status(gemini.enabled());
    }

    /** The ear: what is said becomes text, nothing else. */
    @PostMapping("/api/ai/live")
    Door ear(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody EarBody body) {
        limits.check("live-ear:" + jwt.getSubject(), 80, Duration.ofHours(1));
        String lang = lang(body.lang());
        List<String> words = body.words() == null ? List.of()
                : body.words().stream().map(w -> Scrubber.scrub(w.strip(), List.of())).filter(w -> !w.isEmpty() && !w.startsWith("[")).distinct().toList();
        Map<String, Object> text = Map.of("customVocabulary", words, "languageCodes", HEARD.get(lang));
        return door(jwt, "voice.live.ear", body.session(), lang, EAR, Map.of(
                "model", EAR,
                "generationConfig", Map.of("responseModalities", List.of("TEXT")),
                "inputAudioTranscription", text,
                "realtimeInputConfig", BY_HAND));
    }

    /** The recruiter's voice, for coach only (the gateway never routes /internal): it writes the instructions. */
    @PostMapping("/internal/live")
    Door voice(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody VoiceBody body) {
        limits.check("live-voice:" + jwt.getSubject(), 40, Duration.ofHours(1));
        String system = Scrubber.scrub(body.system(), body.redact() == null ? List.of() : body.redact());
        return door(jwt, "voice.live.voice", body.session(), lang(body.lang()), VOICE, Map.of(
                "model", VOICE,
                "generationConfig", Map.of(
                        "responseModalities", List.of("AUDIO"),
                        "thinkingConfig", Map.of("thinkingLevel", "MINIMAL"),
                        "speechConfig", Map.of(
                                "languageCode", TAGS.get(lang(body.lang())),
                                "voiceConfig", Map.of("prebuiltVoiceConfig", Map.of("voiceName", VOICE_NAME)))),
                "systemInstruction", Map.of("parts", List.of(Map.of("text", system))),
                "outputAudioTranscription", Map.of(),
                "realtimeInputConfig", BY_HAND));
    }

    /**
     * The talk itself goes from the browser to Google: the server sees no token count, so the line stays « incomplete »
     * (cost unknown), never 0.
     */
    private Door door(Jwt jwt, String feature, UUID session, String lang, String model, Map<String, Object> setup) {
        if (!gemini.enabled()) {
            throw unavailable();
        }
        long started = System.currentTimeMillis();
        UUID user = UUID.fromString(jwt.getSubject());
        // Only inside an open call with voice time left (the plan's limits, ai.voice_sessions); the token ends with it.
        int left = voices.requireOpen(user);
        String name = model.substring("models/".length());
        try {
            Door door = open(model, setup, Duration.ofSeconds(Math.min(30 * 60, left + 60)));
            usage.record(UsageRecorder.Line.units("live", user, feature, GOOGLE, name, true, null, null, "token",
                    System.currentTimeMillis() - started, session, lang));
            return door;
        } catch (ApiException e) {
            usage.record(UsageRecorder.Line.units("live", user, feature, GOOGLE, name, false, "unavailable", BigDecimal.ZERO, "token",
                    System.currentTimeMillis() - started, session, lang));
            throw e;
        }
    }

    private Door open(String model, Map<String, Object> setup, Duration lasts) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        try {
            JsonNode token = http.post().uri("/v1beta/auth_tokens")
                    .header("x-goog-api-key", gemini.key())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "uses", 1,
                            "newSessionExpireTime", now.plus(Duration.ofMinutes(2)).toString(),
                            "expireTime", now.plus(lasts).toString(),
                            "bidiGenerateContentSetup", setup))
                    .retrieve()
                    .body(JsonNode.class);
            String name = token == null ? "" : token.path("name").asString("");
            if (name.isEmpty()) {
                throw unavailable();
            }
            return new Door(SOCKET + name, model);
        } catch (RestClientResponseException e) {
            log.warn("Gemini answered {} for {}", e.getStatusCode().value(), model);
            throw unavailable();
        } catch (RestClientException e) {
            log.warn("Gemini not reached: {}", e.getClass().getSimpleName());
            throw unavailable();
        }
    }

    private static String lang(String asked) {
        return asked != null && TAGS.containsKey(asked) ? asked : "fr";
    }

    private static ApiException unavailable() {
        return ApiException.unavailable("live_unavailable", "La voix ne répond pas pour le moment.");
    }
}
