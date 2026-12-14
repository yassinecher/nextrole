package tn.nextrole.career.path;

import java.time.YearMonth;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.career.cv.CvLibrary;
import tn.nextrole.career.cv.target.ProfileQuestions;
import tn.nextrole.career.growth.GithubService;
import tn.nextrole.career.profile.ProfileDoc;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.career.profile.Work;
import tn.nextrole.platform.security.ActorContext;
import tools.jackson.databind.JsonNode;

/**
 * The central profile at a glance: the experience counted apart (company, freelance, internships), how many of each kind of
 * entry, where the information comes from, the repositories read, the chosen jobs and the preparation of their interviews. The
 * page shows it above the profile itself; nothing is stored here.
 */
@RestController
@RequestMapping("/api/career/profile/overview")
class ProfileOverview {

    /** score: the last one of the job, or null before its first reading. known, asked: the questions of its interview. */
    record Job(UUID id, String title, Integer score, String readiness, int known, int asked, List<String> review) {
    }

    /**
     * Where the entries and the skills come from.
     *
     * @param cv        read in an imported CV
     * @param said      said by the person: their answers, the interview, the page
     * @param github    shown by a repository
     * @param confirmed the person has said that they are right
     * @param toConfirm read in a file or guessed, nobody has confirmed yet
     */
    record Sources(int cv, int said, int github, int confirmed, int toConfirm) {
    }

    /** sections: entries by type (employment, internship, freelance, client…), « other » when nothing says the type. */
    record View(Experience.Total experience, String experienceText, Map<String, Integer> sections, int skills, int skillsShown, Sources sources,
                List<GithubService.Known> repositories, List<Job> jobs, int questions, boolean hasCv) {
    }

    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");

    private final ProfileService profiles;
    private final CvLibrary cvs;
    private final GithubService github;
    private final PathRepository paths;
    private final ProfileQuestions questions;

    ProfileOverview(ProfileService profiles, CvLibrary cvs, GithubService github, PathRepository paths, ProfileQuestions questions) {
        this.profiles = profiles;
        this.cvs = cvs;
        this.github = github;
        this.paths = paths;
        this.questions = questions;
    }

    @GetMapping
    View get() {
        UUID me = ActorContext.current().userId();
        JsonNode profile = profiles.doc(me);
        JsonNode cv = cvs.primary(me).map(CvLibrary.Cv::tree).orElse(null);
        Experience.Total experience = Experience.total(cv, profile, YearMonth.now(TUNIS));
        List<Job> jobs = paths.paths(me).stream().filter(p -> "chosen".equals(p.status())).map(p -> {
            List<PathRepository.ScoreRow> scores = paths.scores(me, p.id());
            PathRepository.ScoreRow last = scores.isEmpty() ? null : scores.getLast();
            List<String> review = p.interview() == null ? List.of() : p.interview().path("questions").valueStream()
                    .filter(q -> "review".equals(q.path("mark").asString(""))).map(q -> q.path("skill").asString("")).filter(s -> !s.isBlank()).distinct().limit(5).toList();
            return new Job(p.id(), p.title(), last == null ? null : last.score(), last == null ? null : last.readiness(),
                    InterviewPrep.count(p.interview(), "known"), InterviewPrep.count(p.interview(), null), review);
        }).toList();
        Evidence worked = Evidence.of(String.join("\n", profile.path("entries").valueStream().map(JsonNode::toString).toList()), List.of());
        int shown = (int) profile.path("skills").valueStream().filter(s -> worked.shows(s.path("name").asString(""))).count();
        return new View(experience, Experience.both(experience), sections(profile), profile.path("skills").size(), shown, sources(profile), github.known(me), jobs,
                questions.waiting(me, null).size(), cv != null);
    }

    static Map<String, Integer> sections(JsonNode profile) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String t : List.of(Work.EMPLOYMENT, Work.INTERNSHIP, Work.FREELANCE, Work.CLIENT, Work.PERSONAL, Work.ACADEMIC, Work.DIPLOMA, Work.CERTIFICATION)) {
            out.put(t, 0);
        }
        profile.path("entries").forEach(e -> out.merge(e.path("type").asString("").isEmpty() ? "other" : e.path("type").asString(""), 1, Integer::sum));
        return out;
    }

    static Sources sources(JsonNode profile) {
        int cv = 0;
        int said = 0;
        int github = 0;
        int confirmed = 0;
        int toConfirm = 0;
        for (String list : List.of("entries", "skills")) {
            for (JsonNode x : profile.path(list)) {
                String source = x.path("source").asString("");
                if (ProfileDoc.IMPORTED.equals(source)) {
                    cv++;
                } else if ("github".equals(source) || !x.path("repo").asString("").isEmpty()) {
                    github++;
                } else {
                    said++;
                }
                // A type only guessed leaves a question open, whoever gave the entry
                boolean guessed = "entries".equals(list) && !x.path("typeSure").asBoolean(false) && !"education".equals(x.path("kind").asString(""));
                if (ProfileDoc.IMPORTED.equals(source) && !x.path("confirmed").asBoolean(false) || guessed) {
                    toConfirm++;
                } else {
                    confirmed++;
                }
            }
        }
        return new Sources(cv, said, github, confirmed, toConfirm);
    }
}
