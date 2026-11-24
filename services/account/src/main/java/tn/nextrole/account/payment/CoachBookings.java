package tn.nextrole.account.payment;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tn.nextrole.account.AccountProperties;
import tn.nextrole.platform.web.InternalKey;
import tn.nextrole.platform.web.ServiceClients;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads a booking in coach before a payment starts: the amount, the payer and the coach come from
 * there, never from the browser.
 */
@Component
class CoachBookings {

    record Booking(UUID id, UUID candidateId, UUID coachId, String title, int priceMillimes, OffsetDateTime startsAt,
                   String status, OffsetDateTime createdAt) {
    }

    private final RestClient http;
    private final InternalKey key;
    private final JsonMapper json;

    CoachBookings(PaymentProperties payments, AccountProperties account, JsonMapper json) {
        this.http = ServiceClients.create(payments.coachUrl(), Duration.ofSeconds(5));
        this.key = new InternalKey(account.internalApiKey());
        this.json = json;
    }

    Optional<Booking> find(UUID id) {
        String answer;
        try {
            answer = http.get().uri("/internal/bookings/{id}", id)
                    .header(InternalKey.HEADER, key.value())
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
                return Optional.empty();
            }
            throw e;
        }
        JsonNode b = json.readTree(answer);
        return Optional.of(new Booking(UUID.fromString(b.get("id").asString()),
                UUID.fromString(b.get("candidateId").asString()), UUID.fromString(b.get("coachId").asString()),
                b.get("title").asString(), b.get("priceMillimes").asInt(), OffsetDateTime.parse(b.get("startsAt").asString()),
                b.get("status").asString(), OffsetDateTime.parse(b.get("createdAt").asString())));
    }
}
