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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tn.nextrole.career.CareerApplication.CareerProperties;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.InternalKey;
import tn.nextrole.platform.web.ServiceClients;
import tools.jackson.databind.JsonNode;

/** Calls account with the internal key: display names (never e-mails), and the person's Gmail for their applications. */
@Component
public class AccountClient {

    private static final Logger log = LoggerFactory.getLogger(AccountClient.class);

    private final RestClient http;
    /** Sending from Gmail: a token refresh at Google, then the mail with its PDF. */
    private final RestClient mailHttp;
    private final InternalKey key;

    AccountClient(CareerProperties properties, InternalKey key) {
        this.http = ServiceClients.create(properties.accountUrl(), Duration.ofSeconds(5));
        this.mailHttp = ServiceClients.create(properties.accountUrl(), Duration.ofSeconds(60));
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

    // ---------------------------------------------------------------- « Candidatures automatiques »

    /** A person's Gmail as account sees it; never the address. */
    public record GmailStatus(boolean available, boolean connected, boolean broken, int sentToday, int dailyLimit) {
        public boolean working() {
            return available && connected && !broken;
        }
    }

    /** One PDF that goes with a mail. */
    public record Attachment(String name, String base64) {
    }

    /** @param attachments the CV, then the letter when there is one */
    public record Mail(UUID userId, String purpose, String to, String subject, String text, List<Attachment> attachments) {
    }

    /** A 5-minute token for ai, in the person's name, for the run they turned on. */
    public record BackgroundToken(String token, long expiresIn, String role) {
    }

    public GmailStatus gmailStatus(UUID userId) {
        try {
            GmailStatus status = http.post().uri("/internal/gmail/status")
                    .header(InternalKey.HEADER, key.value())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("userId", userId))
                    .retrieve()
                    .body(GmailStatus.class);
            return status == null ? new GmailStatus(false, false, false, 0, 0) : status;
        } catch (RestClientException e) {
            log.warn("No Gmail status from account: {}", e.getClass().getSimpleName());
            return new GmailStatus(false, false, false, 0, 0);
        }
    }

    /** One mail from the person's Gmail; account's refusals come back with their code (gmail_reconnect, …). */
    public String gmailSend(Mail mail) {
        try {
            JsonNode answer = mailHttp.post().uri("/internal/gmail/send")
                    .header(InternalKey.HEADER, key.value())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(mail)
                    .retrieve()
                    .body(JsonNode.class);
            return answer == null ? "" : answer.path("id").asString("");
        } catch (RestClientResponseException e) {
            throw refusal(e, "gmail_failed", "Gmail n’a pas pu envoyer ce message.");
        } catch (RestClientException e) {
            throw ApiException.unavailable("gmail_unavailable", "Gmail ne répond pas pour le moment. Réessayez dans quelques minutes.");
        }
    }

    public BackgroundToken backgroundToken(UUID userId) {
        try {
            BackgroundToken token = http.post().uri("/internal/tokens/background")
                    .header(InternalKey.HEADER, key.value())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("userId", userId, "purpose", "auto_apply"))
                    .retrieve()
                    .body(BackgroundToken.class);
            if (token == null || token.token() == null || token.token().isBlank()) {
                throw ApiException.unavailable("account_unavailable", "Le compte ne répond pas pour le moment.");
            }
            return token;
        } catch (RestClientResponseException e) {
            throw refusal(e, "account_refused", "Le compte a refusé la demande.");
        } catch (RestClientException e) {
            throw ApiException.unavailable("account_unavailable", "Le compte ne répond pas pour le moment.");
        }
    }

    private static ApiException refusal(RestClientResponseException e, String code, String message) {
        JsonNode error;
        try {
            error = e.getResponseBodyAs(JsonNode.class);
        } catch (RuntimeException ignored) {
            error = null;
        }
        HttpStatus status = HttpStatus.resolve(e.getStatusCode().value());
        if (status == null || status.is5xxServerError()) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
        }
        return new ApiException(status, error == null ? code : error.path("error").asString(code),
                error == null ? message : error.path("message").asString(message));
    }
}
