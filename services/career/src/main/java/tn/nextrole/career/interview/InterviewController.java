package tn.nextrole.career.interview;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.security.ActorContext;
import tools.jackson.databind.JsonNode;

/** The onboarding interview of the signed-in candidate (S22, S23, S24). */
@RestController
@RequestMapping("/api/career/interview")
class InterviewController {

    record StartBody(@Pattern(regexp = "fr|en|ar", message = "Langue inconnue.") String language) {
    }

    record AnswerBody(@NotBlank(message = "Écrivez votre réponse.")
                      @Size(max = 4000, message = "4 000 caractères au plus.") String answer) {
    }

    record DecisionBody(@NotNull @Pattern(regexp = "add|reject", message = "Choix inconnu.") String action, JsonNode proposal) {
    }

    private final InterviewService interviews;

    InterviewController(InterviewService interviews) {
        this.interviews = interviews;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    @GetMapping
    InterviewService.InterviewView current() {
        return interviews.current(me());
    }

    /** Starts the interview, or resumes the one in progress. */
    @PostMapping
    InterviewService.InterviewView start(@Valid @RequestBody(required = false) StartBody body) {
        return interviews.start(me(), body == null ? null : body.language());
    }

    @PostMapping("/restart")
    InterviewService.InterviewView restart(@Valid @RequestBody(required = false) StartBody body) {
        return interviews.restart(me(), body == null ? null : body.language());
    }

    @PostMapping("/finish")
    InterviewService.InterviewView finish() {
        return interviews.finish(me());
    }

    @PostMapping("/turns/{turnId}/answer")
    InterviewService.InterviewView answer(@PathVariable UUID turnId, @Valid @RequestBody AnswerBody body) {
        return interviews.answer(me(), turnId, body.answer());
    }

    @PostMapping("/turns/{turnId}/skip")
    InterviewService.InterviewView skip(@PathVariable UUID turnId) {
        return interviews.skip(me(), turnId);
    }

    @PostMapping("/turns/{turnId}/retry")
    InterviewService.TurnView retry(@PathVariable UUID turnId) {
        return interviews.retry(me(), turnId);
    }

    @PostMapping("/turns/{turnId}/proposal")
    InterviewService.Decision decide(@PathVariable UUID turnId, @Valid @RequestBody DecisionBody body) {
        return interviews.decide(me(), turnId, body.action(), body.proposal());
    }
}
