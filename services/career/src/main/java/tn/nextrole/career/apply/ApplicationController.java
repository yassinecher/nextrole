package tn.nextrole.career.apply;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.OffsetDateTime;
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
import tn.nextrole.career.path.PathService;
import tn.nextrole.platform.security.ActorContext;

/** The signed-in candidate's applications (S07, S31, S06, S51, S33, S32). */
@RestController
@RequestMapping("/api/career/applications")
class ApplicationController {

    record NewBody(@Size(max = 20000) String text, @Size(max = 200) String title, @Size(max = 160) String company,
                   @Size(max = 120) String city, @Size(max = 600) String url, UUID jobId) {
    }

    record OfferBody(@NotBlank @Size(max = 200) String title, @Size(max = 160) String company, @Size(max = 120) String city,
                     @Size(max = 600) String url, @Size(max = 20000) String text) {
    }

    record TrackBody(@NotNull @Pattern(regexp = "to_send|sent|interview|offer|rejected|dropped") String stage,
                     LocalDate sentAt,
                     @Pattern(regexp = "follow_email|follow_phone|interview|other") String nextKind,
                     OffsetDateTime nextAt,
                     @Size(max = 200) String nextNote,
                     @Size(max = 4000) String notes) {
    }

    record StageBody(@NotNull @Pattern(regexp = "to_send|sent|interview|offer|rejected|dropped") String stage) {
    }

    record LangBody(@Pattern(regexp = "offer|fr|en") String lang) {
    }

    record LetterBody(@NotNull @Size(max = 6000) String text) {
    }

    record FollowUpBody(@Pattern(regexp = "courteous|direct") String tone, @Pattern(regexp = "short|long") String length,
                        @Pattern(regexp = "fr|en") String lang) {
    }

    record DoneBody(@Pattern(regexp = "follow_email|follow_phone|interview|other") String nextKind, OffsetDateTime nextAt) {
    }

    private final ApplicationService applications;
    private final PathService paths;

    private final AutoApplyService autoApply;

    ApplicationController(ApplicationService applications, PathService paths, AutoApplyService autoApply) {
        this.autoApply = autoApply;
        this.applications = applications;
        this.paths = paths;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    @GetMapping
    ApplicationService.ListView list() {
        return applications.list(me());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ApplicationService.Detail create(@Valid @RequestBody NewBody b) {
        return applications.create(me(), new ApplicationService.NewApplication(b.text(), b.title(), b.company(), b.city(), b.url(),
                b.jobId()));
    }

    @GetMapping("/{id}")
    ApplicationService.Detail get(@PathVariable UUID id) {
        return applications.get(me(), id);
    }

    @PutMapping("/{id}/offer")
    ApplicationService.Detail offer(@PathVariable UUID id, @Valid @RequestBody OfferBody b) {
        return applications.updateOffer(me(), id, new ApplicationService.OfferFacts(b.title(), b.company(), b.city(), b.url(), b.text()));
    }

    @PutMapping("/{id}/track")
    ApplicationService.Detail track(@PathVariable UUID id, @Valid @RequestBody TrackBody b) {
        return applications.track(me(), id, new ApplicationService.Track(b.stage(), b.sentAt(), b.nextKind(), b.nextAt(),
                b.nextNote(), b.notes()));
    }

    @PutMapping("/{id}/stage")
    ApplicationService.Detail stage(@PathVariable UUID id, @Valid @RequestBody StageBody b) {
        return applications.stage(me(), id, b.stage());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) {
        applications.delete(id);
    }

    @PostMapping("/{id}/cv")
    ApplicationService.Detail cv(@PathVariable UUID id, @Valid @RequestBody(required = false) LangBody b) {
        return applications.makeCv(me(), id, b == null ? null : b.lang());
    }

    @PostMapping("/{id}/letter")
    ApplicationService.Detail letter(@PathVariable UUID id, @Valid @RequestBody(required = false) LangBody b) {
        ApplicationService.Detail d = applications.makeLetter(me(), id, b == null ? null : b.lang());
        autoApply.letterChanged(me(), id, d.letter());
        return d;
    }

    @PutMapping("/{id}/letter")
    ApplicationService.Detail saveLetter(@PathVariable UUID id, @Valid @RequestBody LetterBody b) {
        ApplicationService.Detail d = applications.saveLetter(me(), id, b.text());
        autoApply.letterChanged(me(), id, d.letter());
        return d;
    }

    /** What the offer asks for, how well the CV shows it, and the questions about the gaps. */
    @GetMapping("/{id}/questions")
    ApplicationService.Questions questions(@PathVariable UUID id) {
        return applications.questions(me(), id);
    }

    /** The answers go to /api/career/paths/questions/…: one list of questions for the whole profile. */
    @PostMapping("/{id}/questions")
    ApplicationService.Questions ask(@PathVariable UUID id) {
        return applications.ask(me(), id);
    }

    @PostMapping("/{id}/follow-up")
    ApplicationService.Detail followUp(@PathVariable UUID id, @Valid @RequestBody(required = false) FollowUpBody b) {
        FollowUpBody f = b == null ? new FollowUpBody(null, null, null) : b;
        return applications.followUp(me(), id, f.tone(), f.length(), f.lang());
    }

    @PostMapping("/{id}/follow-up/done")
    ApplicationService.Detail followUpDone(@PathVariable UUID id, @Valid @RequestBody(required = false) DoneBody b) {
        return applications.followUpDone(me(), id, b == null ? null : b.nextKind(), b == null ? null : b.nextAt());
    }

    @PostMapping("/{id}/prep")
    ApplicationService.Detail prep(@PathVariable UUID id) {
        return applications.prep(me(), id);
    }

    /** coach reads the offer with the candidate's own token, to train on it (S32); the id of a job of « Mes métiers » works too. */
    @GetMapping("/{id}/offer")
    ApplicationService.OfferForPractice forPractice(@PathVariable UUID id) {
        return applications.forPractice(id).orElseGet(() -> new ApplicationService.OfferForPractice(id, paths.title(me(), id), null, null,
                paths.asOffer(me(), id), "fr", true));
    }
}
