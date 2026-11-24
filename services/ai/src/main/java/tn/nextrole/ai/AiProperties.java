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
 */
@ConfigurationProperties("nextrole.ai")
public record AiProperties(
        String keyEncryptionKey,
        @DefaultValue("75s") Duration callTimeout,
        @DefaultValue Nvidia nvidia,
        @DefaultValue("false") boolean allowLocalHttp,
        @DefaultValue("http://127.0.0.1:9000") String whisperUrl,
        @DefaultValue("150s") Duration voiceTimeout) {

    public AiProperties {
        if (keyEncryptionKey == null || keyEncryptionKey.isBlank()) {
            throw new IllegalStateException("KEY_ENCRYPTION_KEY must be set (node scripts/make-env.mjs)");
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
