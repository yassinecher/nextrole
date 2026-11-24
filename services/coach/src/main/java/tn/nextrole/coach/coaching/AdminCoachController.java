package tn.nextrole.coach.coaching;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.coach.coaching.CoachingRepository.CoachRow;
import tn.nextrole.platform.web.ApiException;

/** The admin's coaches (S57): check the applications, approve or suspend, read the flagged reviews. */
@RestController
@RequestMapping("/api/coach/admin")
class AdminCoachController {

    record CheckBody(Boolean identityOk, Boolean backgroundOk, OffsetDateTime callAt) {
    }

    record DecisionBody(@NotNull @Pattern(regexp = "approve|reject|suspend") String decision,
                        @Size(max = 600, message = "600 caractères au plus.") String note) {
    }

    record ModerationBody(@NotNull @Pattern(regexp = "keep|hide") String action) {
    }

    private final CoachDirectory directory;
    private final ClientService clients;

    AdminCoachController(CoachDirectory directory, ClientService clients) {
        this.directory = directory;
        this.clients = clients;
    }

    @GetMapping("/coaches")
    Map<String, Object> coaches(@RequestParam(defaultValue = "pending") String status) {
        if (!List.of("pending", "approved", "rejected", "suspended").contains(status)) {
            throw ApiException.badRequest("unknown_status", "Statut inconnu.");
        }
        return directory.adminList(status);
    }

    @PatchMapping("/coaches/{id}")
    CoachRow check(@PathVariable UUID id, @Valid @RequestBody CheckBody body) {
        CoachRow c = directory.myApplication(id).orElseThrow(ApiException::notFound);
        return directory.check(id, body.identityOk() != null ? body.identityOk() : c.identityOk(),
                body.backgroundOk() != null ? body.backgroundOk() : c.backgroundOk(),
                body.callAt() != null ? body.callAt() : c.callAt());
    }

    @PostMapping("/coaches/{id}/decision")
    CoachRow decide(@PathVariable UUID id, @Valid @RequestBody DecisionBody body) {
        return directory.decide(id, body.decision(), body.note());
    }

    @GetMapping("/reviews")
    List<ClientService.ReviewItem> flagged() {
        return clients.flagged();
    }

    @PostMapping("/reviews/{bookingId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void moderate(@PathVariable UUID bookingId, @Valid @RequestBody ModerationBody body) {
        clients.moderate(bookingId, "hide".equals(body.action()));
    }
}
