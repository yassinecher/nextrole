package tn.nextrole.career.growth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.web.ApiException;

/** « Ajouter un rapport » : the report of a project, read for one experience of the profile, then the lines the person ticks. */
@RestController
@RequestMapping("/api/career/profile/entries/{entryId}/document")
class DocumentController {

    record KeepRequest(@Size(max = 20) List<@Size(max = 300) String> lines) {
    }

    private final GithubService github;

    DocumentController(GithubService github) {
        this.github = github;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ProjectDocument.Read read(@PathVariable String entryId, @RequestParam("file") MultipartFile file) {
        return github.readDocument(me(), checked(entryId), file);
    }

    @PostMapping("/{readId}")
    GithubService.Attached keep(@PathVariable String entryId, @PathVariable String readId, @Valid @RequestBody KeepRequest body) {
        return github.attachDocument(me(), checked(entryId), checked(readId), body.lines());
    }

    private static String checked(String id) {
        if (id == null || !id.matches("[A-Za-z0-9-]{1,40}")) {
            throw ApiException.notFound();
        }
        return id;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }
}
