package tn.nextrole.career.path;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.career.cv.target.ProfileQuestions;
import tn.nextrole.career.growth.GrowthService;
import tn.nextrole.platform.security.ActorContext;

/** « Mes métiers »: the jobs, their roadmap, their interview, and the questions that complete the profile. */
@RestController
@RequestMapping("/api/career/paths")
class PathController {

    record AddRequest(String title) {
    }

    record StatusRequest(String status) {
    }

    /** status: the step; piece and done: one piece of a project. */
    record StepRequest(String status, Integer piece, Boolean done) {
    }

    record ProfileRequest(boolean accept, String title, String org, String text, List<String> skills) {
    }

    record MarkRequest(int question, String mark) {
    }

    record AnswerRequest(String answer) {
    }

    record KeepRequest(String text, List<String> skills) {
    }

    private final PathService paths;
    private final ProfileQuestions questions;

    PathController(PathService paths, ProfileQuestions questions) {
        this.paths = paths;
        this.questions = questions;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    @GetMapping
    PathService.Board board() {
        return paths.board(me());
    }

    @PostMapping("/analyse")
    PathService.Board analyse() {
        return paths.analyse(me());
    }

    @PostMapping
    PathService.PathCard add(@RequestBody AddRequest request) {
        return paths.add(me(), request.title());
    }

    @GetMapping("/{id}")
    PathService.Detail detail(@PathVariable UUID id) {
        return paths.detail(me(), id);
    }

    @PatchMapping("/{id}")
    PathService.PathCard status(@PathVariable UUID id, @RequestBody StatusRequest request) {
        return paths.status(me(), id, request.status() == null ? "" : request.status());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) {
        paths.delete(me(), id);
    }

    @PostMapping("/{id}/plan")
    PathService.Detail plan(@PathVariable UUID id) {
        return paths.plan(me(), id);
    }

    @PatchMapping("/{id}/steps/{step}")
    PathService.Detail step(@PathVariable UUID id, @PathVariable UUID step, @RequestBody StepRequest request) {
        return paths.step(me(), id, step, request.status(), request.piece(), request.done());
    }

    @PostMapping("/{id}/steps/{step}/profile")
    PathService.Detail profile(@PathVariable UUID id, @PathVariable UUID step, @RequestBody ProfileRequest request) {
        return paths.answer(me(), id, step, request.accept(),
                new GrowthService.Proposal(null, request.title(), request.org(), request.text(), request.skills()));
    }

    @PostMapping("/{id}/interview")
    PathService.Detail interview(@PathVariable UUID id) {
        return paths.interview(me(), id);
    }

    @PatchMapping("/{id}/interview")
    PathService.Detail mark(@PathVariable UUID id, @RequestBody MarkRequest request) {
        return paths.mark(me(), id, request.question(), request.mark());
    }

    // ---------------------------------------------------------------- what the profile does not say yet

    @GetMapping("/questions")
    List<ProfileQuestions.View> questions() {
        return questions.waiting(me(), null);
    }

    /** « Améliorer ma réponse »: nothing enters the profile yet. */
    @PostMapping("/questions/{id}/answer")
    ProfileQuestions.View answer(@PathVariable UUID id, @RequestBody AnswerRequest request) {
        return questions.improve(me(), id, request.answer());
    }

    /** « Ajouter à mon profil ». */
    @PostMapping("/questions/{id}/keep")
    List<ProfileQuestions.View> keep(@PathVariable UUID id, @RequestBody KeepRequest request) {
        questions.keep(me(), id, request.text(), request.skills());
        return questions.waiting(me(), null);
    }

    @PostMapping("/questions/{id}/skip")
    List<ProfileQuestions.View> skip(@PathVariable UUID id) {
        questions.skip(me(), id);
        return questions.waiting(me(), null);
    }
}
