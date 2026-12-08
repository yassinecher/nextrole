package tn.nextrole.ai.web;

import java.io.IOException;
import java.time.Duration;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;
import java.math.BigDecimal;
import java.util.UUID;
import tn.nextrole.ai.AiProperties;
import tn.nextrole.ai.model.UsageRecorder;
import tn.nextrole.ai.model.VoiceSessions;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tn.nextrole.platform.web.ServiceClients;
import tools.jackson.databind.JsonNode;

/**
 * Voice to text (S23, S35, M3): the recorded answer goes to the whisper sidecar of this pod and
 * comes back as text, for the user to read and correct before sending. In a voice call, the answer
 * comes piece by piece while it is being said (live). The audio is never stored nor sent outside the
 * server; only its length is logged.
 */
@RestController
class VoiceController {

    /**
     * metrics: words and silences of the recording (length, words per minute, long silences, « euh »);
     * spans: when there was a voice, in seconds from the start.
     */
    record Transcript(String text, String language, double seconds, JsonNode metrics, JsonNode spans) {
    }

    private static final Logger log = LoggerFactory.getLogger(VoiceController.class);
    private static final long MAX_BYTES = 12L * 1024 * 1024;
    private static final Set<String> LANGS = Set.of("fr", "en", "ar", "auto");
    /** The provider's name in ai.prices: the whisper of the ai pod. */
    static final String WHISPER = "nextrole Whisper";

    private final RestClient whisper;
    private final RateLimiter limits;
    private final UsageRecorder usage;
    private final VoiceSessions voices;

    VoiceController(AiProperties properties, RateLimiter limits, UsageRecorder usage, VoiceSessions voices) {
        this.usage = usage;
        this.voices = voices;
        this.whisper = ServiceClients.create(properties.whisperUrl(), properties.voiceTimeout());
        this.limits = limits;
    }

    @PostMapping(path = "/api/ai/voice", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Transcript transcribe(@AuthenticationPrincipal Jwt jwt, @RequestParam("audio") MultipartFile audio,
                          @RequestParam(name = "lang", defaultValue = "auto") String lang,
                          @RequestParam(name = "live", defaultValue = "false") boolean live,
                          @RequestParam(name = "context", defaultValue = "") String context,
                          @RequestParam(name = "session", required = false) UUID session) {
        if (live) {
            limits.check("voice-live:" + jwt.getSubject(), 900, Duration.ofHours(1));
            // The call's ear: only inside an open call with voice time left (the plan's limits).
            voices.requireOpen(UUID.fromString(jwt.getSubject()));
        } else {
            limits.check("voice:" + jwt.getSubject(), 60, Duration.ofHours(1));
        }
        if (audio == null || audio.isEmpty()) {
            throw ApiException.badRequest("no_audio", "Aucun son reçu. Vérifiez le micro.");
        }
        if (audio.getSize() > MAX_BYTES) {
            throw ApiException.badRequest("audio_too_long", "L’enregistrement est trop long : 3 minutes au plus.");
        }
        byte[] bytes;
        try {
            bytes = audio.getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("no_audio", "Aucun son reçu. Vérifiez le micro.");
        }
        String language = LANGS.contains(lang) ? lang : "auto";
        String before = context.length() > 400 ? context.substring(context.length() - 400) : context;
        JsonNode body;
        long started = System.currentTimeMillis();
        UUID user = UUID.fromString(jwt.getSubject());
        String feature = live ? "voice.live" : "voice.transcribe";
        try {
            body = whisper.post().uri(u -> {
                        u.path("/transcribe").queryParam("lang", language);
                        if (live) {
                            u.queryParam("live", 1);
                        }
                        return before.isBlank() ? u.build() : u.queryParam("context", "{words}").build(before);
                    })
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .body(bytes)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 413) {
                throw ApiException.badRequest("audio_too_long", "L’enregistrement est trop long : 3 minutes au plus.");
            }
            if (status == 400) {
                throw ApiException.badRequest("unreadable_audio", "Ce son n’a pas pu être lu. Réessayez, ou écrivez votre réponse.");
            }
            log.warn("Whisper answered {}", status);
            usage.record(UsageRecorder.Line.units("stt", user, feature, WHISPER, "whisper", false, "http_" + status, BigDecimal.ZERO,
                    "second", System.currentTimeMillis() - started, session, language));
            throw unavailable();
        } catch (RestClientException e) {
            log.warn("Whisper not reached: {}", e.getClass().getSimpleName());
            usage.record(UsageRecorder.Line.units("stt", user, feature, WHISPER, "whisper", false, "network", null,
                    "second", System.currentTimeMillis() - started, session, language));
            throw unavailable();
        }
        if (body == null) {
            throw unavailable();
        }
        usage.record(UsageRecorder.Line.units("stt", user, feature, WHISPER, "whisper", true, null,
                body.path("seconds").isNumber() ? BigDecimal.valueOf(body.path("seconds").asDouble()) : null, "second",
                System.currentTimeMillis() - started, session, language));
        if (!live) {
            log.info("Voice: {} s transcribed", body.path("seconds").asDouble());
        }
        return new Transcript(body.path("text").asString(""), body.path("language").asString(""), body.path("seconds").asDouble(),
                body.path("metrics").isObject() ? body.get("metrics") : null, body.path("spans").isArray() ? body.get("spans") : null);
    }

    private static ApiException unavailable() {
        return ApiException.unavailable("voice_unavailable", "La voix n’est pas disponible pour le moment. Écrivez votre réponse.");
    }
}
