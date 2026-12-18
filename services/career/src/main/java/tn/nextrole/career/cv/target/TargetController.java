package tn.nextrole.career.cv.target;

import jakarta.validation.Valid;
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
import tools.jackson.databind.node.ObjectNode;

/**
 * « Créer un CV » par objectif (lot CV-5): a new CV of « Mes CV » for a role and a sector, its questions
 * on what is missing (one at a time) and the comparison of a CV with a job description. Every id is
 * looked up with the signed-in candidate: someone else's CV, question or application answers 404.
 */
@RestController
@RequestMapping("/api/career/cv-target")
class TargetController {

    record NewBody(@Pattern(regexp = "profile|cv", message = "Choix inconnu.") String source,
                   UUID sourceCvId,
                   @Size(max = 300) String goal,
                   @Size(max = 120) String role,
                   @Size(max = 20) String sector,
                   UUID jobId,
                   UUID applicationId,
                   @Size(max = 20000) String text,
                   @Size(max = 80) String name,
                   @Pattern(regexp = "fr|en", message = "Langue inconnue.") String language) {
    }

    record AnswerBody(@NotNull UUID cvId, @Size(max = 2000) String text) {
    }

    record AcceptBody(@NotNull UUID cvId, boolean accept, JsonNode proposal) {
    }

    record CvBody(@NotNull UUID cvId) {
    }

    record CompareBody(@NotNull UUID cvId, UUID jobId, UUID applicationId, @Size(max = 20000) String text) {
    }

    private final TargetService targets;

    TargetController(TargetService targets) {
        this.targets = targets;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    /** The sectors (with their template) and the candidate's offers to aim at. */
    @GetMapping("/options")
    TargetService.Options options() {
        return targets.options(me());
    }

    @PostMapping
    TargetService.TargetView create(@Valid @RequestBody NewBody b) {
        return targets.create(me(), new TargetService.NewTarget(b.source(), b.sourceCvId(), b.goal(), b.role(), b.sector(), b.jobId(),
                b.applicationId(), b.text(), b.name(), b.language()));
    }

    @GetMapping("/{cvId}")
    TargetService.TargetView get(@PathVariable UUID cvId) {
        return targets.get(me(), cvId);
    }

    @PostMapping("/{cvId}/remake")
    TargetService.TargetView remake(@PathVariable UUID cvId) {
        return targets.remake(me(), cvId);
    }

    @PostMapping("/questions/{id}/skip")
    TargetService.TargetView skip(@PathVariable UUID id, @Valid @RequestBody CvBody b) {
        return targets.skip(me(), b.cvId(), id);
    }

    @PostMapping("/questions/{id}/answer")
    TargetService.TargetView answer(@PathVariable UUID id, @Valid @RequestBody AnswerBody b) {
        return targets.answer(me(), b.cvId(), id, b.text());
    }

    /** Yes: the answer enters the profile (as edited) and the CV is made again. No: nothing changes. */
    @PostMapping("/questions/{id}/accept")
    TargetService.TargetView accept(@PathVariable UUID id, @Valid @RequestBody AcceptBody b) {
        return targets.accept(me(), b.cvId(), id, b.accept(), b.proposal());
    }

    @PostMapping("/compare")
    ObjectNode compare(@Valid @RequestBody CompareBody b) {
        return targets.compare(me(), b.cvId(), b.jobId(), b.applicationId(), b.text());
    }
}
