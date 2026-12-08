package tn.nextrole.ai.web;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.web.bind.annotation.RequestParam;
import tn.nextrole.ai.AiProperties;
import tn.nextrole.ai.model.UsageRecorder;
import tn.nextrole.ai.model.Scrubber;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tn.nextrole.platform.web.ServiceClients;

/**
 * Text to voice for the voice agent (S23, practice): Azure AI Speech reads the AI's question with a
 * natural voice; Arabic (fusha) is read by the Tunisian voice Reem (ar-TN). Only the question goes out, without e-mail, phone
 * or link; nothing is stored but a small cache in memory (the same questions come back).
 * API: learn.microsoft.com/azure/ai-services/speech-service/rest-text-to-speech (read 2026-11-25).
 */
@RestController
class SpeakController {

    record SpeakBody(String text, String lang) {
    }

    record Status(boolean enabled, Map<String, String> voices) {
    }

    private static final Logger log = LoggerFactory.getLogger(SpeakController.class);
    private static final int MAX_CHARS = 600;
    /** The provider's name in ai.prices. */
    static final String AZURE = "Azure Speech";
    private static final int CACHE = 300;
    /** 20 % slower than the default: the default voices read questions too fast (user, 2026-11-25). */
    static final String RATE = "-20%";
    /** Azure puts a second of silence around each sentence: a call with it feels slow (measured 2026-12-05). */
    private static final String SILENCE = "<mstts:silence type='Leading-exact' value='50ms'/><mstts:silence type='Tailing-exact' value='300ms'/>";
    static final Map<String, String> VOICES = Map.of(
            "fr", "fr-FR-DeniseNeural",
            "en", "en-US-JennyNeural",
            "it", "it-IT-ElsaNeural",
            "es", "es-ES-ElviraNeural",
            "de", "de-DE-KatjaNeural",
            "ar", "ar-TN-ReemNeural");
    private static final Map<String, String> TAGS = Map.of("fr", "fr-FR", "en", "en-US", "it", "it-IT", "es", "es-ES", "de", "de-DE",
            "ar", "ar-TN");

    private final AiProperties.Azure azure;
    private final RestClient http;
    private final RateLimiter limits;
    private final UsageRecorder usage;
    private final Map<String, byte[]> cache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
            return size() > CACHE;
        }
    };

    SpeakController(AiProperties properties, RateLimiter limits, UsageRecorder usage) {
        this.usage = usage;
        this.azure = properties.azure();
        this.http = azure.enabled() ? ServiceClients.create(azure.baseUrl(), Duration.ofSeconds(20)) : null;
        this.limits = limits;
    }

    @GetMapping("/api/ai/speak")
    Status status() {
        return new Status(azure.enabled(), azure.enabled() ? VOICES : Map.of());
    }

    @PostMapping(path = "/api/ai/speak", produces = "audio/mpeg")
    ResponseEntity<byte[]> speak(@AuthenticationPrincipal Jwt jwt, @RequestBody SpeakBody body,
                                 @RequestParam(name = "session", required = false) UUID session) {
        if (!azure.enabled()) {
            throw ApiException.unavailable("tts_unavailable", "La voix du serveur n’est pas configurée.");
        }
        limits.check("speak:" + jwt.getSubject(), 300, Duration.ofHours(1));
        String lang = body == null || !VOICES.containsKey(body.lang()) ? "fr" : body.lang();
        String text = body == null || body.text() == null ? "" : Scrubber.scrub(body.text().strip(), List.of());
        if (text.isEmpty()) {
            throw ApiException.badRequest("no_text", "Rien à lire.");
        }
        if (text.length() > MAX_CHARS) {
            text = text.substring(0, MAX_CHARS);
        }
        String key = lang + "|" + text;
        byte[] audio;
        synchronized (cache) {
            audio = cache.get(key);
        }
        if (audio == null) {
            // Azure bills the characters it reads (the SSML marks aside); a cached question costs nothing.
            long started = System.currentTimeMillis();
            UUID user = UUID.fromString(jwt.getSubject());
            try {
                audio = synthesize(lang, text);
            } catch (ApiException e) {
                usage.record(UsageRecorder.Line.units("tts", user, "voice.speak", AZURE, VOICES.get(lang), false, "unavailable",
                        null, "character", System.currentTimeMillis() - started, session, lang));
                throw e;
            }
            usage.record(UsageRecorder.Line.units("tts", user, "voice.speak", AZURE, VOICES.get(lang), true, null,
                    BigDecimal.valueOf(text.length()), "character", System.currentTimeMillis() - started, session, lang));
            synchronized (cache) {
                cache.put(key, audio);
            }
        }
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/mpeg"))
                .header("Cache-Control", "private, max-age=86400").body(audio);
    }

    private byte[] synthesize(String lang, String text) {
        String ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xmlns:mstts='http://www.w3.org/2001/mstts' xml:lang='"
                + TAGS.get(lang) + "'><voice xml:lang='" + TAGS.get(lang) + "' name='" + VOICES.get(lang) + "'>" + SILENCE
                + "<prosody rate='" + RATE + "'>" + escape(text) + "</prosody></voice></speak>";
        try {
            byte[] audio = http.post().uri("/cognitiveservices/v1")
                    .header("Ocp-Apim-Subscription-Key", azure.key())
                    .header("X-Microsoft-OutputFormat", "audio-24khz-48kbitrate-mono-mp3")
                    .header("User-Agent", "nextrole")
                    .contentType(MediaType.parseMediaType("application/ssml+xml"))
                    .body(ssml.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    .retrieve()
                    .body(byte[].class);
            if (audio == null || audio.length == 0) {
                throw unavailable();
            }
            log.info("Speak: {} chars, {}", text.length(), lang);
            return audio;
        } catch (RestClientResponseException e) {
            log.warn("Azure speech answered {}", e.getStatusCode().value());
            throw unavailable();
        } catch (RestClientException e) {
            log.warn("Azure speech not reached: {}", e.getClass().getSimpleName());
            throw unavailable();
        }
    }

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }

    private static ApiException unavailable() {
        return ApiException.unavailable("tts_unavailable", "La voix du serveur ne répond pas. La voix du navigateur prend le relais.");
    }
}
