package tn.nextrole.coach.clients;

import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tn.nextrole.coach.CoachApplication.CoachProperties;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.InternalKey;
import tn.nextrole.platform.web.ServiceClients;
import tools.jackson.databind.JsonNode;

/**
 * Calls career: with the candidate's own token, the offer of one of their applications for a
 * training session on it (S32); with the internal key, the CV a candidate shares with their coach.
 */
@Component
public class CareerClient {

    public record Offer(UUID id, String title, String company, String city, String text, String language, Boolean job) {
    }

    private static final Logger log = LoggerFactory.getLogger(CareerClient.class);

    private final RestClient http;
    private final InternalKey key;

    CareerClient(CoachProperties properties, InternalKey key) {
        this.http = ServiceClients.create(properties.careerUrl(), Duration.ofSeconds(10));
        this.key = key;
    }

    /**
     * The CV a candidate shares with their coach (S42), read with the internal key; coach checks the
     * share before calling. Null when there is none or career does not answer: the file still shows.
     */
    public JsonNode sharedCv(UUID candidateId) {
        try {
            return http.get().uri("/internal/cvs/{id}", candidateId)
                    .header(InternalKey.HEADER, key.value())
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException | ResourceAccessException e) {
            log.info("No shared CV from career: {}", e.getMessage());
            return null;
        }
    }

    /**
     * The applications a candidate shares with their coach (S42), only the shared ids. An empty list
     * when there is none or career does not answer: the file still shows.
     */
    public JsonNode sharedOffers(UUID candidateId, java.util.List<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return null;
        }
        try {
            return http.get().uri(b -> b.path("/internal/applications/{id}").queryParam("ids", ids.toArray()).build(candidateId))
                    .header(InternalKey.HEADER, key.value())
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException | ResourceAccessException e) {
            log.info("No shared offers from career: {}", e.getMessage());
            return null;
        }
    }

    /**
     * The shared context of the signed-in candidate (goals, experiences, skills; never a name or a
     * contact), read with their own token. Empty when career does not answer: the questions are then
     * written from the offer or the session only.
     */
    public String context(String language) {
        String bearer = ServiceClients.currentBearer().orElse(null);
        if (bearer == null) {
            return "";
        }
        try {
            JsonNode body = http.get().uri(b -> b.path("/api/career/context").queryParam("lang", "en".equals(language) ? "en" : "fr").build())
                    .header(HttpHeaders.AUTHORIZATION, bearer)
                    .retrieve()
                    .body(JsonNode.class);
            return body == null ? "" : body.path("profile").asString("");
        } catch (RestClientResponseException | ResourceAccessException e) {
            log.info("No candidate context from career: {}", e.getMessage());
            return "";
        }
    }

    public Offer offer(UUID applicationId) {
        String bearer = ServiceClients.currentBearer()
                .orElseThrow(() -> new IllegalStateException("An offer is read for a signed-in candidate only"));
        try {
            Offer offer = http.get().uri("/api/career/applications/{id}/offer", applicationId)
                    .header(HttpHeaders.AUTHORIZATION, bearer)
                    .retrieve()
                    .body(Offer.class);
            if (offer == null) {
                throw ApiException.notFound();
            }
            return offer;
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404 || e.getStatusCode().value() == 403) {
                throw ApiException.notFound();
            }
            log.warn("Offer not read from career: {}", e.getStatusCode());
            throw ApiException.unavailable("career_unavailable", "Vos candidatures ne répondent pas. Réessayez dans un instant.");
        } catch (ResourceAccessException e) {
            log.warn("Career unreachable: {}", e.getMessage());
            throw ApiException.unavailable("career_unavailable", "Vos candidatures ne répondent pas. Réessayez dans un instant.");
        }
    }
}
