package tn.nextrole.career.cv;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.InternalKey;
import tools.jackson.databind.JsonNode;

/** The signed-in candidate's primary CV (S24, S05, S28); « Mes CV » is {@link CvLibraryController}. */
@RestController
@RequestMapping("/api/career/cv")
class CvController {

    record CreateBody(@Pattern(regexp = "fr|en", message = "Langue inconnue.") String language,
                      @Size(max = 120) String email,
                      @Size(max = 40) String phone,
                      Boolean empty) {
    }

    record SaveBody(@NotNull JsonNode tree, @NotNull @Min(1) Integer version, @Size(max = 120) String note) {
    }

    record TranslateBody(@NotNull @Pattern(regexp = "fr|en", message = "Langue inconnue.") String to,
                         @NotNull @Min(1) Integer version) {
    }

    private final CvService cvs;

    CvController(CvService cvs) {
        this.cvs = cvs;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    @GetMapping
    CvService.CvView get() {
        return cvs.get(me());
    }

    /** Makes the CV from the profile with the AI ({@code empty}: a blank CV); made again, it becomes a new version. */
    @PostMapping("/create")
    CvService.CvView create(@Valid @RequestBody(required = false) CreateBody body) {
        CreateBody b = body == null ? new CreateBody(null, null, null, null) : body;
        return cvs.create(me(), new CvService.CreateRequest(b.language(), b.email(), b.phone(), Boolean.TRUE.equals(b.empty())));
    }

    @PutMapping
    CvService.CvView save(@Valid @RequestBody SaveBody body) {
        if (!body.tree().isObject()) {
            throw ApiException.badRequest("bad_cv", "CV illisible.");
        }
        return cvs.save(me(), body.tree(), body.version(), body.note());
    }

    @GetMapping("/versions")
    List<CvRepository.VersionRow> versions() {
        return cvs.versions(me());
    }

    @GetMapping("/versions/{id}")
    Map<String, JsonNode> version(@PathVariable UUID id) {
        return Map.of("tree", cvs.version(me(), id));
    }

    @PostMapping("/versions/{id}/restore")
    CvService.CvView restore(@PathVariable UUID id) {
        return cvs.restore(me(), id);
    }

    @PostMapping("/translate")
    CvService.CvView translate(@Valid @RequestBody TranslateBody body) {
        return cvs.translate(me(), body.to(), body.version());
    }

    /** coach reads the primary CV of a candidate who shares it (the share is checked in coach). */
    @RestController
    @RequestMapping("/internal/cvs")
    static class InternalCvs {

        private final CvService cvs;
        private final InternalKey key;

        InternalCvs(CvService cvs, InternalKey key) {
            this.cvs = cvs;
            this.key = key;
        }

        @GetMapping("/{userId}")
        CvService.CvView cv(@RequestHeader(name = InternalKey.HEADER, required = false) String presented,
                            @PathVariable UUID userId) {
            key.require(presented);
            return cvs.shared(userId).orElseThrow(ApiException::notFound);
        }
    }
}
