package tn.nextrole.career.assistant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
import tn.nextrole.platform.security.ActorContext;

/** The career assistant: the conversations of the signed-in candidate, and a new message. */
@RestController
@RequestMapping("/api/career/assistant")
class AssistantController {

    record SendBody(UUID threadId, @NotBlank(message = "Écrivez votre message.") @Size(max = 1000, message = "1 000 caractères au plus.") String text) {
    }

    private final AssistantService assistant;

    AssistantController(AssistantService assistant) {
        this.assistant = assistant;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    @GetMapping("/threads")
    List<AssistantRepository.Thread> threads() {
        return assistant.threads(me());
    }

    @GetMapping("/threads/{id}")
    AssistantService.View thread(@PathVariable UUID id) {
        return assistant.thread(me(), id);
    }

    @DeleteMapping("/threads/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) {
        assistant.delete(me(), id);
    }

    @PostMapping("/messages")
    AssistantService.View send(@Valid @RequestBody SendBody body) {
        return assistant.send(me(), body.threadId(), body.text());
    }
}
