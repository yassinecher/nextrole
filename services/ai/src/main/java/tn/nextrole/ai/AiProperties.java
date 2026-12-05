package tn.nextrole.ai;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param keyEncryptionKey AES-256 key (32 bytes, base64) that seals the providers' API keys
 * @param callTimeout      how long one model may take to answer
 * @param nvidia           the free NVIDIA endpoint, added at the first start when no provider exists
 * @param allowLocalHttp   tests only: a provider may answer on http://localhost
 * @param whisperUrl       voice to text: the whisper sidecar of the same pod
 * @param voiceTimeout     how long one transcription may take on the CPU
 * @param azure            text to voice (Azure AI Speech); off without a key
 * @param gemini           the voice call (Gemini Live, Google AI Studio); off without a key
 */
@ConfigurationProperties("nextrole.ai")
public record AiProperties(
        String keyEncryptionKey,
        @DefaultValue("75s") Duration callTimeout,
        @DefaultValue Nvidia nvidia,
        @DefaultValue("false") boolean allowLocalHttp,
        @DefaultValue("http://127.0.0.1:9000") String whisperUrl,
        @DefaultValue("150s") Duration voiceTimeout,
        @DefaultValue Azure azure,
        @DefaultValue Gemini gemini) {

    public AiProperties {
        if (keyEncryptionKey == null || keyEncryptionKey.isBlank()) {
            throw new IllegalStateException("KEY_ENCRYPTION_KEY must be set (node scripts/make-env.mjs)");
        }
    }

    /** @param url tests only: another host than https://{region}.tts.speech.microsoft.com */
    public record Azure(String key, String region, String url) {

        public boolean enabled() {
            return key != null && !key.isBlank() && ((region != null && region.matches("[a-z0-9]{3,30}")) || (url != null && !url.isBlank()));
        }

        public String baseUrl() {
            return url != null && !url.isBlank() ? url : "https://" + region + ".tts.speech.microsoft.com";
        }
    }

    /** @param url tests only: another host than Google's */
    public record Gemini(String key, @DefaultValue("https://generativelanguage.googleapis.com") String url) {

        public boolean enabled() {
            return key != null && !key.isBlank();
        }
    }

    /** @param models comma-separated, first one first: the default chain of every task */
    public record Nvidia(String apiKey, @DefaultValue("https://integrate.api.nvidia.com/v1") String baseUrl, String models) {

        public List<String> modelList() {
            return models == null ? List.of()
                    : Arrays.stream(models.split(",")).map(String::strip).filter(m -> !m.isEmpty()).toList();
        }
    }
}
