package tn.nextrole.ai.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.ai.model.ChatGateway;
import tn.nextrole.platform.web.InternalKey;
import tools.jackson.databind.JsonNode;

/**
 * For coach and career only (the gateway never routes /internal). Either the user's own internal
 * token travels on (aud ai): the call counts in that user's daily allowance; or the internal key,
 * for work without a user.
 */
@RestController
class InternalChatController {

    record MessageBody(@Pattern(regexp = "system|user|assistant") String role,
                       @NotBlank @Size(max = 40_000) String content) {
    }

    record ChatBody(@NotBlank @Size(max = 60) String task,
                    @NotEmpty @Size(max = 40) List<@Valid MessageBody> messages,
                    @Min(16) @Max(6000) Integer maxTokens,
                    @DecimalMin("0.0") @DecimalMax("1.5") Double temperature,
                    Boolean json,
                    JsonNode schema,
                    @Size(max = 20) List<@Size(max = 80) String> redact,
                    UUID sessionId,
                    @Pattern(regexp = "[a-z]{2}(-[A-Z]{2})?") String language) {
    }

    private final ChatGateway gateway;
    private final InternalKey key;

    InternalChatController(ChatGateway gateway, InternalKey key) {
        this.gateway = gateway;
        this.key = key;
    }

    @PostMapping("/internal/chat")
    ChatGateway.Result chat(@AuthenticationPrincipal Jwt jwt,
                            @RequestHeader(name = InternalKey.HEADER, required = false) String internalKey,
                            @Valid @RequestBody ChatBody body) {
        UUID user = null;
        if (jwt != null) {
            user = UUID.fromString(jwt.getSubject());
        } else {
            key.require(internalKey);
        }
        List<ChatGateway.Message> messages = body.messages().stream()
                .map(m -> new ChatGateway.Message(m.role() == null ? "user" : m.role(), m.content()))
                .toList();
        return gateway.run(new ChatGateway.Request(body.task(), messages, body.maxTokens(), body.temperature(),
                Boolean.TRUE.equals(body.json()), body.schema() != null && body.schema().isObject() ? body.schema() : null, body.redact() == null ? List.of() : body.redact(), body.sessionId(), body.language()), user);
    }
}
