package tn.nextrole.career.clients;

import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tn.nextrole.career.CareerApplication.CareerProperties;
import tn.nextrole.platform.web.ServiceClients;
import tools.jackson.databind.JsonNode;

/**
 * Calls coach with the candidate's own token: their interview practice (scores, weak points, sessions), for the career
 * assistant. Empty when coach does not answer: the assistant then says it could not read it.
 */
@Component
public class CoachClient {

    private static final Logger log = LoggerFactory.getLogger(CoachClient.class);

    private final RestClient http;

    CoachClient(CareerProperties properties) {
        this.http = ServiceClients.create(properties.coachUrl(), Duration.ofSeconds(10));
    }

    public Optional<JsonNode> progress() {
        String bearer = ServiceClients.currentBearer().orElse(null);
        if (bearer == null) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(http.get().uri("/api/coach/practice/progress")
                    .header(HttpHeaders.AUTHORIZATION, bearer)
                    .retrieve()
                    .body(JsonNode.class));
        } catch (RestClientResponseException | ResourceAccessException e) {
            log.info("No interview history from coach: {}", e.getMessage());
            return Optional.empty();
        }
    }
}
