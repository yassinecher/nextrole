package tn.nextrole.career.cv.review;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.security.ActorContext;
import tools.jackson.databind.node.ObjectNode;

/**
 * « Revue » of one CV (lot CV-4). Every id is looked up with the signed-in candidate: someone else's CV
 * or review answers 404.
 */
@RestController
@RequestMapping("/api/career/cvs/{id}/review")
class ReviewController {

    record ReviewBody(@Pattern(regexp = "fr|en", message = "Langue inconnue.") String lang,
                      @Size(max = 120) String targetRole,
                      @Size(max = 20000) String jobDescription) {
    }

    record DecisionBody(@NotNull @Size(max = 10) String id,
                        @NotNull @Pattern(regexp = "accept|reject|edit", message = "Choix inconnu.") String action,
                        @Size(max = 1500) String text) {
    }

    record ApplyBody(@Min(0) int version, @NotNull @Size(max = 40) List<@Valid DecisionBody> decisions) {
    }

    private final ReviewService reviews;

    ReviewController(ReviewService reviews) {
        this.reviews = reviews;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    /** The last review of this CV; 204 when there is none yet. */
    @GetMapping
    ResponseEntity<ObjectNode> latest(@PathVariable UUID id) {
        ObjectNode review = reviews.latest(me(), id);
        return review == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(review);
    }

    /** Reviews the CV as it is now, optionally against a role or a pasted offer. */
    @PostMapping
    ObjectNode review(@PathVariable UUID id, @Valid @RequestBody(required = false) ReviewBody body) {
        ReviewBody b = body == null ? new ReviewBody(null, null, null) : body;
        return reviews.review(me(), id, new ReviewService.Request(b.lang(), b.targetRole(), b.jobDescription()));
    }

    /** The candidate's choices: the accepted and edited corrections make one new version of the CV. */
    @PostMapping("/{reviewId}/apply")
    ReviewService.Applied apply(@PathVariable UUID id, @PathVariable UUID reviewId, @Valid @RequestBody ApplyBody body) {
        List<Edits.Decision> decisions = body.decisions().stream()
                .map(d -> new Edits.Decision(d.id(), d.action(), d.text()))
                .toList();
        return reviews.apply(me(), id, reviewId, body.version(), decisions);
    }
}
