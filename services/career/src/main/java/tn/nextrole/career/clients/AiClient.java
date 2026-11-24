package tn.nextrole.career.clients;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tn.nextrole.career.CareerApplication.CareerProperties;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.ServiceClients;
import tools.jackson.databind.JsonNode;

/**
 * Calls ai with the candidate's own token: the call counts in their daily allowance, and ai takes
 * out e-mails, phone numbers, links and the names given in {@code redact} before the model reads.
 */
@Component
public class AiClient {

    public record Message(String role, String content) {
    }

    public record Result(String text, JsonNode data, String provider, String model, long ms) {
    }

    private final RestClient http;

    AiClient(CareerProperties properties) {
        this.http = ServiceClients.create(properties.aiUrl(), properties.aiTimeout());
    }

    public Result chat(String task, List<Message> messages, int maxTokens, double temperature, boolean json,
                       List<String> redact) {
        String bearer = ServiceClients.currentBearer()
                .orElseThrow(() -> new IllegalStateException("The AI is called for a signed-in user only"));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("task", task);
        body.put("messages", messages);
        body.put("maxTokens", maxTokens);
        body.put("temperature", temperature);
        body.put("json", json);
        body.put("redact", redact);
        try {
            return http.post().uri("/internal/chat")
                    .header(HttpHeaders.AUTHORIZATION, bearer)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(Result.class);
        } catch (RestClientResponseException e) {
            JsonNode error = readError(e);
            HttpStatus status = HttpStatus.resolve(e.getStatusCode().value());
            if (error != null && status != null && status.value() < 500 && status != HttpStatus.UNAUTHORIZED) {
                throw new ApiException(status, error.path("error").asString("ai_error"),
                        error.path("message").asString("L’IA a refusé la demande."));
            }
            if (error != null && "ai_not_configured".equals(error.path("error").asString(""))) {
                throw ApiException.unavailable("ai_not_configured", "L’IA n’est pas encore configurée. Réessayez plus tard.");
            }
            throw unavailable();
        } catch (ResourceAccessException e) {
            throw unavailable();
        }
    }

    private static JsonNode readError(RestClientResponseException e) {
        try {
            return e.getResponseBodyAs(JsonNode.class);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static ApiException unavailable() {
        return ApiException.unavailable("ai_unavailable", "L’IA ne répond pas pour le moment. Réessayez dans quelques minutes.");
    }
}
