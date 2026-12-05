package tn.nextrole.career.cv.review;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.career.cv.review.ReviewController.DecisionBody;
import tn.nextrole.platform.security.ActorContext;
import tools.jackson.databind.node.ObjectNode;

/**
 * « Chat RH » about one CV (lot CV-4). Every id is looked up with the signed-in candidate: someone
 * else's CV or message answers 404.
 */
@RestController
@RequestMapping("/api/career/cvs/{id}/chat")
class ChatController {

    record SendBody(@NotBlank @Size(max = ChatService.MAX_TEXT, message = "Votre message est trop long.") String text,
                    @Pattern(regexp = "fr|en", message = "Langue inconnue.") String lang) {
    }

    record ApplyBody(@Min(0) int version, @NotNull @Size(max = 40) List<@Valid DecisionBody> decisions) {
    }

    private final ChatService chat;

    ChatController(ChatService chat) {
        this.chat = chat;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    @GetMapping
    List<ObjectNode> history(@PathVariable UUID id) {
        return chat.history(me(), id);
    }

    /** The candidate's message; answers with it and the recruiter's reply. */
    @PostMapping
    List<ObjectNode> send(@PathVariable UUID id, @Valid @RequestBody SendBody body) {
        return chat.send(me(), id, body.text(), body.lang());
    }

    @PostMapping("/{messageId}/apply")
    ChatService.Applied apply(@PathVariable UUID id, @PathVariable UUID messageId, @Valid @RequestBody ApplyBody body) {
        List<Edits.Decision> decisions = body.decisions().stream()
                .map(d -> new Edits.Decision(d.id(), d.action(), d.text()))
                .toList();
        return chat.apply(me(), id, messageId, body.version(), decisions);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void clear(@PathVariable UUID id) {
        chat.clear(me(), id);
    }
}
