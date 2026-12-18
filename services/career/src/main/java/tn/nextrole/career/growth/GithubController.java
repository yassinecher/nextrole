package tn.nextrole.career.growth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.web.ApiException;

/**
 * « Mes projets GitHub » (lot CV-3): the public repositories of the candidate's GitHub account, their project entry (profile, then CV, once accepted) and their review.
 */
@RestController
@RequestMapping("/api/career/github")
class GithubController {

    record AnswerRequest(boolean accept, String title, String text, String dates, List<String> tools) {
    }

    record AccountRequest(@NotBlank @Size(max = 200) String login) {
    }

    record AttachRequest(@NotBlank @Size(max = 40) String entryId, @Size(max = 20) List<@Size(max = 300) String> lines) {
    }

    private final GithubService github;

    GithubController(GithubService github) {
        this.github = github;
    }

    @GetMapping("/account")
    GithubService.Account account() {
        return github.account(me());
    }

    /** Which GitHub account is mine: its name or its address. */
    @PutMapping("/account")
    GithubService.Account declare(@Valid @RequestBody AccountRequest body) {
        return github.declare(me(), body.login());
    }

    @GetMapping("/repos")
    List<GithubService.RepoSummary> repos() {
        return github.repos(me());
    }

    @GetMapping("/imported")
    List<GithubService.RepoView> imported() {
        return github.imported(me());
    }

    @GetMapping("/repos/{name}")
    GithubService.RepoView get(@PathVariable String name) {
        return github.get(me(), checked(name));
    }

    @PostMapping("/repos/{name}/read")
    GithubService.RepoView read(@PathVariable String name) {
        return github.read(me(), checked(name));
    }

    @PostMapping("/repos/{name}/profile")
    GithubService.RepoView answer(@PathVariable String name, @RequestBody AnswerRequest body) {
        GithubRead.Proposal edited = new GithubRead.Proposal(body.title(), body.text(), body.dates(), body.tools(), null);
        return github.answer(me(), checked(name), body.accept(), edited);
    }

    @PostMapping("/repos/{name}/cv")
    GithubService.RepoView cv(@PathVariable String name) {
        return github.addToCv(me(), checked(name));
    }

    /** « Lire le code » : the deep read of one repository, and the experiences it may belong to. */
    @PostMapping("/repos/{name}/deep")
    GithubService.Deep deep(@PathVariable String name) {
        return github.deep(me(), checked(name));
    }

    @GetMapping("/repos/{name}/deep")
    GithubService.Deep lastRead(@PathVariable String name) {
        return github.lastRead(me(), checked(name));
    }

    /** The ticked lines go into one experience of the profile and of the main CV. */
    @PostMapping("/repos/{name}/attach")
    GithubService.Attached attach(@PathVariable String name, @Valid @RequestBody AttachRequest body) {
        return github.attach(me(), checked(name), body.entryId(), body.lines());
    }

    @PostMapping("/repos/{name}/review")
    GithubService.Review review(@PathVariable String name) {
        return github.review(me(), checked(name));
    }

    private static String checked(String name) {
        if (name == null || !GithubService.NAME.matcher(name).matches()) {
            throw ApiException.notFound();
        }
        return name;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }
}
