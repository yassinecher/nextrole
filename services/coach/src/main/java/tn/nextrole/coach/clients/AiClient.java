package tn.nextrole.coach.clients;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tn.nextrole.coach.CoachApplication.CoachProperties;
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
    /** The practice session the calls of this thread belong to (§8: the cost of each interview). */
    private final ThreadLocal<Tag> tag = new ThreadLocal<>();

    public record Tag(UUID sessionId, String language) {
    }

    /** Runs with the tag of a session: tagged(id, lang, () -> ai.chat(…)). */
    public <T> T tagged(UUID sessionId, String language, java.util.function.Supplier<T> work) {
        Tag before = tag.get();
        tag.set(new Tag(sessionId, language));
        try {
            return work.get();
        } finally {
            if (before == null) {
                tag.remove();
            } else {
                tag.set(before);
            }
        }
    }

    AiClient(CoachProperties properties) {
        this.http = ServiceClients.create(properties.aiUrl(), properties.aiTimeout());
    }

    public Result chat(String task, List<Message> messages, int maxTokens, double temperature, boolean json,
                       List<String> redact) {
        return chat(task, messages, maxTokens, temperature, json, null, redact);
    }

    /** @param schema the JSON schema the answer must follow: no field can be left out */
    public Result chat(String task, List<Message> messages, int maxTokens, double temperature, boolean json,
                       Map<String, Object> schema, List<String> redact) {
        String bearer = ServiceClients.currentBearer()
                .orElseThrow(() -> new IllegalStateException("The AI is called for a signed-in user only"));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("task", task);
        body.put("messages", messages);
        body.put("maxTokens", maxTokens);
        body.put("temperature", temperature);
        body.put("json", json);
        if (schema != null) {
            body.put("schema", schema);
        }
        body.put("redact", redact);
        Tag current = tag.get();
        if (current != null) {
            body.put("sessionId", current.sessionId());
            body.put("language", aiLanguage(current.language()));
        }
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

    /** The plan's interviews this month (ai counts completed ones: their report was written). limit null: no limit. */
    public record InterviewQuota(String plan, Integer limit, long completed, long unfinished, Integer left, String resetsAt) {
    }

    /** Empty when ai does not answer: the caller keeps its own rule. */
    public java.util.Optional<InterviewQuota> interviewQuota() {
        java.util.Optional<String> bearer = ServiceClients.currentBearer();
        if (bearer.isEmpty()) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.ofNullable(http.get().uri("/internal/quota/interview")
                    .header(HttpHeaders.AUTHORIZATION, bearer.get())
                    .retrieve()
                    .body(InterviewQuota.class));
        } catch (RestClientResponseException | ResourceAccessException e) {
            return java.util.Optional.empty();
        }
    }

    /** Where the browser connects for the recruiter's voice (Gemini Live), with these instructions. */
    public record Door(String url, String model) {
    }

    public Door live(String language, String system, List<String> redact) {
        String bearer = ServiceClients.currentBearer()
                .orElseThrow(() -> new IllegalStateException("The AI is called for a signed-in user only"));
        try {
            return http.post().uri("/internal/live")
                    .header(HttpHeaders.AUTHORIZATION, bearer)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(liveBody(language, system, redact))
                    .retrieve()
                    .body(Door.class);
        } catch (RestClientResponseException | ResourceAccessException e) {
            throw ApiException.unavailable("live_unavailable", "La voix ne répond pas pour le moment.");
        }
    }

    private Map<String, Object> liveBody(String language, String system, List<String> redact) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("lang", language);
        body.put("system", system);
        body.put("redact", redact);
        Tag current = tag.get();
        if (current != null) {
            body.put("session", current.sessionId());
        }
        return body;
    }

    /** « tn » (Derja) is Tunisian Arabic for ai. */
    private static String aiLanguage(String language) {
        return language == null ? null : "tn".equals(language) ? "ar-TN" : language;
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
