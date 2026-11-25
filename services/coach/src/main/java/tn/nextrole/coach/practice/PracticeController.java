package tn.nextrole.coach.practice;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.security.ActorContext;

/** The practice room of the signed-in candidate (S14, S34, S03, S15, S36, S37). */
@RestController
@RequestMapping("/api/coach/practice")
class PracticeController {

    record NewSessionBody(
            @NotNull @Pattern(regexp = "general|bank|offer", message = "Type de séance inconnu.") String source,
            @Min(1) @Max(8) Integer count,
            @Pattern(regexp = "fr|en|ar", message = "Langue inconnue.") String language,
            @Min(0) @Max(30) Integer thinkSeconds,
            @Size(max = 12) List<UUID> questionIds,
            @Size(max = 12) List<UUID> bankIds,
            UUID offerId,
            @Pattern(regexp = "text|audio|video", message = "Mode inconnu.") String mode) {
    }

    record AnswerBody(@NotBlank(message = "Écrivez votre réponse.") @Size(max = 6000, message = "6 000 caractères au plus.") String answer,
                      tools.jackson.databind.JsonNode metrics) {
    }

    record ModeBody(@NotNull @Pattern(regexp = "text|audio|video", message = "Mode inconnu.") String mode) {
    }

    record BankBody(
            @NotNull @Pattern(regexp = "intro|motivation|behavioral|strength|weakness|technical|project", message = "Type inconnu.") String kind,
            @NotBlank @Size(min = 5, max = 600, message = "Entre 5 et 600 caractères.") String text,
            @Size(max = 600) String expects) {
    }

    private final PracticeService practice;

    PracticeController(PracticeService practice) {
        this.practice = practice;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    @GetMapping
    Map<String, Object> home() {
        PracticeService.Allowance allowance = practice.allowance(me());
        java.util.LinkedHashMap<String, Object> home = new java.util.LinkedHashMap<>();
        home.put("pass", allowance.pass());
        home.put("freePerWeek", allowance.freePerWeek());
        home.put("freeLeft", allowance.freeLeft());
        home.put("sessions", practice.progressSessions(me()));
        return home;
    }

    @PostMapping("/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    PracticeService.SessionView create(@Valid @RequestBody NewSessionBody body) {
        int think = body.thinkSeconds() == null ? 0 : body.thinkSeconds();
        if (think != 0 && think != 15 && think != 30) {
            think = 0;
        }
        return practice.create(me(), new PracticeService.NewSession(body.source(), body.count(), body.language(), think,
                body.offerId(), body.questionIds(), body.bankIds(), body.mode() == null ? "text" : body.mode()));
    }

    @GetMapping("/sessions/{id}")
    PracticeService.SessionView session(@PathVariable UUID id) {
        return practice.view(id);
    }

    @PutMapping("/sessions/{id}/mode")
    PracticeService.SessionView mode(@PathVariable UUID id, @Valid @RequestBody ModeBody body) {
        return practice.setMode(id, body.mode());
    }

    @DeleteMapping("/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) {
        practice.delete(id);
    }

    @PostMapping("/sessions/{id}/finish")
    PracticeService.SessionView finish(@PathVariable UUID id) {
        return practice.finish(id);
    }

    @PostMapping("/sessions/{id}/retry")
    @ResponseStatus(HttpStatus.CREATED)
    PracticeService.SessionView retry(@PathVariable UUID id) {
        return practice.retry(me(), id);
    }

    @PutMapping("/sessions/{id}/questions/{questionId}/answer")
    PracticeService.QuestionView answer(@PathVariable UUID id, @PathVariable UUID questionId,
                                        @Valid @RequestBody AnswerBody body) {
        return practice.answer(me(), id, questionId, body.answer(), body.metrics());
    }

    @DeleteMapping("/sessions/{id}/questions/{questionId}/answer")
    PracticeService.QuestionView clearAnswer(@PathVariable UUID id, @PathVariable UUID questionId) {
        return practice.clearAnswer(id, questionId);
    }

    @PostMapping("/sessions/{id}/questions/{questionId}/feedback")
    PracticeService.QuestionView feedback(@PathVariable UUID id, @PathVariable UUID questionId) {
        return practice.feedback(me(), id, questionId);
    }

    @GetMapping("/progress")
    Map<String, Object> progress() {
        return practice.progress(me());
    }

    @GetMapping("/bank")
    Map<String, Object> bank() {
        return practice.bank(me());
    }

    @PostMapping("/bank")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, UUID> addToBank(@Valid @RequestBody BankBody body) {
        return Map.of("id", practice.addToBank(me(), body.kind(), body.text(), body.expects()));
    }

    @DeleteMapping("/bank/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteFromBank(@PathVariable UUID id) {
        practice.deleteFromBank(id);
    }
}
