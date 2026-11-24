package tn.nextrole.career.clients;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tn.nextrole.career.CareerApplication.CareerProperties;
import tn.nextrole.platform.web.InternalKey;
import tn.nextrole.platform.web.ServiceClients;

/** Calls account with the internal key: display names, never e-mails. */
@Component
public class AccountClient {

    private static final Logger log = LoggerFactory.getLogger(AccountClient.class);

    private final RestClient http;
    private final InternalKey key;

    AccountClient(CareerProperties properties, InternalKey key) {
        this.http = ServiceClients.create(properties.accountUrl(), Duration.ofSeconds(5));
        this.key = key;
    }

    /** Display names by id; an unknown id is missing from the map. */
    public Map<UUID, String> names(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> names = http.post().uri("/internal/users/names")
                .header(InternalKey.HEADER, key.value())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("ids", List.copyOf(ids)))
                .retrieve()
                .body(new ParameterizedTypeReference<Map<UUID, String>>() {
                });
        return names == null ? Map.of() : names;
    }

    /**
     * The words of a person's name, for ai to take out of a text before a model reads it. Empty when
     * account does not answer: ai still takes out e-mails, phone numbers and links.
     */
    public List<String> nameParts(UUID userId) {
        try {
            String name = names(List.of(userId)).get(userId);
            if (name == null) {
                return List.of();
            }
            return Arrays.stream(name.split("[\\s\\-']+")).filter(w -> w.length() >= 2).distinct().limit(6).toList();
        } catch (RestClientException e) {
            log.warn("No display name from account: {}", e.getMessage());
            return List.of();
        }
    }

    /** Names for a list of people (career pages), with a fallback for the missing ones. */
    public Map<UUID, String> namesOrUnknown(Collection<UUID> ids) {
        Map<UUID, String> found;
        try {
            found = names(ids);
        } catch (RestClientException e) {
            log.warn("No display names from account: {}", e.getMessage());
            found = Map.of();
        }
        Map<UUID, String> result = new LinkedHashMap<>();
        for (UUID id : ids) {
            result.put(id, found.getOrDefault(id, "Compte supprimé"));
        }
        return result;
    }
}
