package tn.nextrole.career.cv;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * « Mes CV » (lot CV-1): the candidate's CVs, each with its name, its target, its versions. Every id
 * is looked up with the signed-in candidate: someone else's CV or version answers 404.
 */
@RestController
@RequestMapping("/api/career/cvs")
class CvLibraryController {

    record NewBody(@NotNull @Pattern(regexp = "empty|profile|copy", message = "Choix inconnu.") String from,
                   UUID sourceId,
                   @Size(max = 80) String name,
                   @Size(max = 120) String targetRole,
                   @Size(max = 80) String sector,
                   UUID applicationId,
                   UUID jobId,
                   @Pattern(regexp = "fr|en", message = "Langue inconnue.") String language,
                   @Size(max = 120) String email,
                   @Size(max = 40) String phone) {
    }

    record DetailsBody(@NotNull @Size(min = 1, max = 80) String name,
                       @Size(max = 120) String targetRole,
                       @Size(max = 80) String sector,
                       UUID applicationId,
                       UUID jobId) {
    }

    record RemakeBody(@Pattern(regexp = "fr|en", message = "Langue inconnue.") String language,
                      @Size(max = 120) String email,
                      @Size(max = 40) String phone) {
    }

    private final CvService cvs;

    CvLibraryController(CvService cvs) {
        this.cvs = cvs;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    @GetMapping
    List<CvRepository.Summary> list() {
        return cvs.list(me());
    }

    /** A new CV: blank, from the profile (with the AI) or a copy of one of the candidate's CVs. */
    @PostMapping
    CvService.CvView create(@Valid @RequestBody NewBody b) {
        if ("copy".equals(b.from()) && b.sourceId() == null) {
            throw ApiException.badRequest("no_source", "Choisissez le CV à copier.");
        }
        return cvs.createCv(me(), new CvService.NewCv(b.from(), b.sourceId(), b.name(), b.targetRole(), b.sector(),
                b.applicationId(), b.jobId(), b.language(), b.email(), b.phone()));
    }

    @GetMapping("/{id}")
    CvService.CvView get(@PathVariable UUID id) {
        return cvs.get(me(), id);
    }

    @PutMapping("/{id}")
    CvService.CvView save(@PathVariable UUID id, @Valid @RequestBody CvController.SaveBody body) {
        if (!body.tree().isObject()) {
            throw ApiException.badRequest("bad_cv", "CV illisible.");
        }
        return cvs.save(me(), id, body.tree(), body.version(), body.note());
    }

    /** The name and the target: role, sector, linked application or offer. */
    @PutMapping("/{id}/details")
    CvService.CvView details(@PathVariable UUID id, @Valid @RequestBody DetailsBody b) {
        return cvs.details(me(), id, new CvService.Details(b.name(), b.targetRole(), b.sector(), b.applicationId(), b.jobId()));
    }

    @PostMapping("/{id}/primary")
    CvService.CvView primary(@PathVariable UUID id) {
        return cvs.makePrimary(me(), id);
    }

    /** Never the last CV (409 last_cv). */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) {
        cvs.delete(me(), id);
    }

    /** Made again from the profile with the AI: a new version of this CV. */
    @PostMapping("/{id}/remake")
    CvService.CvView remake(@PathVariable UUID id, @Valid @RequestBody(required = false) RemakeBody body) {
        RemakeBody b = body == null ? new RemakeBody(null, null, null) : body;
        return cvs.remake(me(), id, b.language(), b.email(), b.phone());
    }

    @PostMapping("/{id}/translate")
    CvService.CvView translate(@PathVariable UUID id, @Valid @RequestBody CvController.TranslateBody body) {
        return cvs.translate(me(), id, body.to(), body.version());
    }

    @GetMapping("/{id}/versions")
    List<CvRepository.VersionRow> versions(@PathVariable UUID id) {
        return cvs.versions(me(), id);
    }

    @GetMapping("/{id}/versions/{versionId}")
    Map<String, JsonNode> version(@PathVariable UUID id, @PathVariable UUID versionId) {
        return Map.of("tree", cvs.version(me(), id, versionId).tree());
    }

    @PostMapping("/{id}/versions/{versionId}/restore")
    CvService.CvView restore(@PathVariable UUID id, @PathVariable UUID versionId) {
        return cvs.restore(me(), id, versionId);
    }

    /** Two versions section by section; without {@code to}, against the CV as it is now. */
    @GetMapping("/{id}/compare")
    ObjectNode compare(@PathVariable UUID id, @RequestParam UUID from, @RequestParam(required = false) UUID to) {
        return cvs.compare(me(), id, from, to);
    }
}
