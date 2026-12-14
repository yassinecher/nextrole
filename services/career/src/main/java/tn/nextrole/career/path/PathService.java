package tn.nextrole.career.path;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.career.clients.AiClient;
import tn.nextrole.career.clients.Together;
import tn.nextrole.career.context.CandidateContext;
import tn.nextrole.career.cv.CvLibrary;
import tn.nextrole.career.cv.CvTree;
import tn.nextrole.career.cv.target.ProfileQuestions;
import tn.nextrole.career.growth.Catalog;
import tn.nextrole.career.growth.GrowthService;
import tn.nextrole.career.growth.Market;
import tn.nextrole.career.growth.Resources;
import tn.nextrole.career.profile.ProfileDoc;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.career.search.MarketOffers;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * « Mes métiers »: the jobs a person can aim at, worked out from their own CV and profile, with or without an offer today.
 * Each job says how close they are and why, what is missing and how to get it, and follows them until they apply. The same
 * chosen jobs feed the offers page and « Candidatures automatiques »; what is learnt or answered here enters the one shared
 * profile, with their yes.
 */
@Service
public class PathService {

    public record Progress(int learnDone, int learn, int certificationsDone, int certifications, int projectsDone, int projects,
                           int interviewKnown, int interview, int percent) {
    }

    /** idea: a job the person did not name themselves; offers: the open offers of this job these last 60 days. */
    public record PathCard(UUID id, String title, String source, String status, boolean idea, String why, List<String> keywords,
                           Readiness.Result fit, int offers, List<Market.OfferRef> examples, String experience, List<String> next,
                           int weeks, boolean planned, Progress progress) {
    }

    /** stale: the profile has changed since the analysis; empty: nothing to read yet in the CV and the profile. */
    public record Board(OffsetDateTime analysedAt, boolean stale, boolean empty, List<PathCard> paths,
                        List<ProfileQuestions.View> questions) {
    }

    public record StepView(UUID id, int stage, String kind, String title, boolean essential, String status, String profileStatus,
                           OffsetDateTime doneAt, JsonNode detail, List<Resources.Entry> resources, Catalog.Entry certification,
                           GrowthService.Proposal proposal) {
    }

    /** A weak point and where to work on it. */
    public record Weak(String skill, List<Resources.Entry> resources) {
    }

    public record Detail(PathCard path, List<StepView> steps, List<PathRepository.ScoreRow> scores, JsonNode interview,
                         List<Weak> weak, List<ProfileQuestions.View> questions) {
    }

    /** A chosen job, as the search and the automatic applications use it. */
    public record Wanted(UUID id, String title, List<String> keywords, List<String> needs) {
    }

    /** Everything read about the person once per request. */
    private record Me(JsonNode profile, JsonNode cv, String facts, String background, String goals, Experience.Total years, Evidence evidence,
                      List<String> vocabulary, List<String> named, String key) {
        boolean empty() {
            return background.isBlank();
        }
    }

    private record Figures(int offers, List<Market.OfferRef> examples, Map<String, Integer> needs, List<String> texts) {
    }

    private record Cached(Instant at, Figures figures) {
    }

    static final int MAX_PATHS = 24;
    /** An offer shorter than this says too little to be judged on its skills. */
    private static final int SHORT_TEXT = 300;
    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");
    private static final Logger log = LoggerFactory.getLogger(PathService.class);
    private static final List<String> STATUSES = List.of("chosen", "proposed", "hidden");

    private final PathRepository repo;
    private final ProfileQuestions questions;
    private final ProfileService profiles;
    private final CvLibrary cvs;
    private final MarketOffers offers;
    private final Catalog catalog;
    private final Resources resources;
    private final AiClient ai;
    private final AccountClient account;
    private final RateLimiter limits;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    /** What the indexed offers say of a job, for ten minutes: the page opens it for every job at once. */
    private final Map<String, Cached> figures = new ConcurrentHashMap<>();

    PathService(PathRepository repo, ProfileQuestions questions, ProfileService profiles, CvLibrary cvs, MarketOffers offers,
                Catalog catalog, Resources resources, AiClient ai, AccountClient account, RateLimiter limits, TransactionTemplate tx,
                JsonMapper json) {
        this.repo = repo;
        this.questions = questions;
        this.profiles = profiles;
        this.cvs = cvs;
        this.offers = offers;
        this.catalog = catalog;
        this.resources = resources;
        this.ai = ai;
        this.account = account;
        this.limits = limits;
        this.tx = tx;
        this.json = json;
    }

    // ---------------------------------------------------------------- the board

    public Board board(UUID userId) {
        Me me = me(userId);
        PathRepository.BoardRow board = repo.board(userId).orElse(null);
        List<PathCard> cards = new ArrayList<>();
        for (PathRepository.PathRow p : repo.paths(userId)) {
            cards.add(card(userId, me, p));
        }
        cards.sort(Comparator.comparingInt((PathCard c) -> "chosen".equals(c.status()) ? 0 : "proposed".equals(c.status()) ? 1 : 2)
                .thenComparingInt(c -> c.fit().level().ordinal())
                .thenComparingInt(c -> -c.fit().score()));
        return new Board(board == null ? null : board.analysedAt(), board != null && !board.profileKey().equals(me.key()), me.empty(),
                cards, questions.waiting(userId, null));
    }

    /** Reads the CV and the profile and proposes jobs. What the person chose, hid or wrote stays. */
    public Board analyse(UUID userId) {
        Me me = me(userId);
        if (me.empty()) {
            throw ApiException.conflict("profile_empty",
                    "Votre profil est vide. Importez votre CV ou faites l’entretien de départ, puis revenez ici.");
        }
        limits.check("paths:" + userId, 8, Duration.ofHours(1));
        List<PathRepository.PathRow> kept = repo.paths(userId).stream()
                .filter(p -> !"proposed".equals(p.status()) || "person".equals(p.source())).toList();
        List<String> roles = me.named();
        Market.Needs market = roles.isEmpty() ? null : Market.needs(roles, offers.matching(roles, Market.DAYS));
        List<String> titles = kept.stream().map(PathRepository.PathRow::title).toList();
        List<String> asked = questions.asked(userId);
        List<String> names = account.nameParts(userId);
        Together.Answers<JsonNode> answers = Together.ask(Analysis.PARTS.stream().<Supplier<JsonNode>>map(part -> () -> ai.chat("career.paths",
                List.of(new AiClient.Message("system", Analysis.SYSTEM), new AiClient.Message("user",
                        Analysis.prompt(me.background(), me.goals(), me.years(), market, titles, asked, part, null))),
                2400, 0.4, true, names).data()).toList());
        ApiException silent = answers.silent();
        Analysis.Read read = Analysis.read(Analysis.joined(answers.done()), me.facts(), me.vocabulary(), me.evidence(),
                kept.stream().map(PathRepository.PathRow::key).toList(), null);
        List<Analysis.Path> found = new ArrayList<>(read.paths());
        if (found.isEmpty()) {
            // The AI is silent: the jobs the person named themselves, with what the offers ask for. Never a list of ours.
            Set<String> keys = new HashSet<>(kept.stream().map(PathRepository.PathRow::key).toList());
            for (String role : roles) {
                Analysis.Path p = Analysis.fromMarket(role, Market.needs(List.of(role), offers.precise(List.of(role), Market.DAYS)),
                        me.evidence());
                if (p != null && keys.add(p.key())) {
                    found.add(p);
                }
            }
        }
        if (found.isEmpty()) {
            throw silent != null ? silent : ApiException.unavailable("ai_empty",
                    "L’IA n’a pas fait de proposition utilisable. Réessayez dans quelques minutes.");
        }
        List<ProfileQuestions.Ask> asks = read.questions();
        tx.executeWithoutResult(s -> {
            if (answers.silent() == null) {
                // A part did not arrive: the jobs already proposed stay beside the new ones
                repo.deleteProposed(userId);
            }
            int position = 0;
            for (Analysis.Path p : found) {
                if (repo.count(userId) < MAX_PATHS) {
                    repo.insert(userId, p, "ai", "proposed", position++);
                }
            }
            repo.board(userId, me.key());
            ProfileQuestions.Ask type = ProfileQuestions.typeQuestion(me.profile());
            questions.add(userId, null, type == null ? asks : java.util.stream.Stream.concat(java.util.stream.Stream.of(type), asks.stream()).toList());
        });
        return board(userId);
    }

    /** A job the person types: described by the AI (or by the offers), and chosen at once. */
    public PathCard add(UUID userId, String typed) {
        String title = Analysis.title(typed == null ? "" : typed);
        if (title == null || title.length() < 3) {
            throw ApiException.badRequest("bad_title", "Écrivez un nom de métier, par exemple « Développeur Java ». Pas de stage ni de PFE.");
        }
        Me me = me(userId);
        String key = Analysis.key(title);
        PathRepository.PathRow known = repo.paths(userId).stream().filter(p -> p.key().equals(key)).findFirst().orElse(null);
        if (known != null) {
            repo.status(userId, known.id(), "chosen");
            return card(userId, me, repo.path(userId, known.id()).orElseThrow());
        }
        if (repo.count(userId) >= MAX_PATHS) {
            throw ApiException.conflict("too_many", "Vous avez déjà " + MAX_PATHS + " métiers. Supprimez-en un d’abord.");
        }
        limits.check("paths-add:" + userId, 15, Duration.ofHours(1));
        Analysis.Path path = null;
        ApiException silent = null;
        try {
            AiClient.Result r = ai.chat("career.paths", List.of(new AiClient.Message("system", Analysis.SYSTEM),
                    new AiClient.Message("user", Analysis.prompt(me.background(), me.goals(), me.years(), null, List.of(),
                            questions.asked(userId), null, title))), 1600, 0.3, true, account.nameParts(userId));
            Analysis.Read read = Analysis.read(r.data(), me.facts(), me.vocabulary(), me.evidence(), List.of(), title);
            path = read.paths().isEmpty() ? null : read.paths().getFirst();
        } catch (ApiException e) {
            silent = e;
        }
        if (path == null) {
            path = Analysis.fromMarket(title, Market.needs(List.of(title), offers.precise(List.of(title), Market.DAYS)), me.evidence());
        }
        if (path == null) {
            throw silent != null ? silent : ApiException.badRequest("unknown_job",
                    "Nous n’avons pas reconnu ce métier. Écrivez-le comme dans une offre d’emploi.");
        }
        UUID id = repo.insert(userId, path, "person", "chosen", 0)
                .orElseThrow(() -> ApiException.conflict("already_there", "Ce métier est déjà dans votre liste."));
        return card(userId, me, repo.path(userId, id).orElseThrow());
    }

    /** « Choisir », « ne plus suivre » or « masquer ». */
    public PathCard status(UUID userId, UUID id, String status) {
        if (!STATUSES.contains(status)) {
            throw ApiException.badRequest("bad_status", "Choix inconnu.");
        }
        if (!repo.status(userId, id, status)) {
            throw ApiException.notFound();
        }
        return card(userId, me(userId), repo.path(userId, id).orElseThrow());
    }

    public void delete(UUID userId, UUID id) {
        if (!repo.delete(userId, id)) {
            throw ApiException.notFound();
        }
    }

    /** The chosen jobs, for the search and the automatic applications. */
    public List<Wanted> wanted(UUID userId) {
        return repo.paths(userId).stream().filter(p -> "chosen".equals(p.status()))
                .map(p -> new Wanted(p.id(), p.title(), keywords(p), needs(p).stream().map(Readiness.Need::name).toList())).toList();
    }

    /** The chosen job a title belongs to, if any: an application can then say which job it was for. */
    public static Wanted of(String offerTitle, List<Wanted> wanted) {
        return wanted.stream().filter(w -> MarketOffers.names(offerTitle, w.keywords())).findFirst().orElse(null);
    }

    // ---------------------------------------------------------------- one job

    public Detail detail(UUID userId, UUID id) {
        return detail(userId, me(userId), repo.path(userId, id).orElseThrow(ApiException::notFound));
    }

    private Detail detail(UUID userId, Me me, PathRepository.PathRow p) {
        PathCard card = card(userId, me, p);
        List<StepView> steps = repo.steps(userId, p.id()).stream().map(this::view).toList();
        List<Weak> weak = InterviewPrep.weak(p.interview(), card.fit()).stream()
                .map(s -> new Weak(s, resources.forSkill(Evidence.names(s)).stream().limit(2).toList())).toList();
        return new Detail(card, steps, repo.scores(userId, p.id()), p.interview(), weak,
                questions.waiting(userId, p.id()).stream().limit(6).toList());
    }

    /** The roadmap: learning steps, certifications of the catalogue, projects, then CV, interview and offers. */
    public Detail plan(UUID userId, UUID id) {
        PathRepository.PathRow p = repo.path(userId, id).orElseThrow(ApiException::notFound);
        limits.check("path-plan:" + userId, 10, Duration.ofHours(1));
        Me me = me(userId);
        Figures f = figures(p);
        Readiness.Result fit = fit(me, p, f);
        List<Roadmap.Candidate> candidates = Roadmap.candidates(fit, catalog, f.texts());
        List<String> names = account.nameParts(userId);
        Together.Answers<JsonNode> answers = Together.ask(Roadmap.PARTS.stream().<Supplier<JsonNode>>map(part -> () -> ai.chat("career.plan",
                List.of(new AiClient.Message("system", Roadmap.SYSTEM), new AiClient.Message("user",
                        Roadmap.prompt(p.title(), fit, me.background(), candidates, f.offers(), part))),
                2400, 0.3, true, names).data()).toList());
        Roadmap.Made made = Roadmap.read(Roadmap.joined(answers.done()), fit, candidates, resources, f.offers());
        List<ProfileQuestions.Ask> asks = made.questions().isEmpty() ? usual(fit, questions.asked(userId)) : made.questions();
        tx.executeWithoutResult(s -> {
            repo.status(userId, id, "chosen");
            repo.deleteTodo(userId, id);
            Set<String> keys = new LinkedHashSet<>();
            repo.steps(userId, id).forEach(k -> keys.add(key(k.kind(), k.ref(), k.title())));
            int position = 0;
            for (Roadmap.Step step : made.steps()) {
                if (keys.add(key(step.kind(), step.ref(), step.title()))) {
                    repo.insert(userId, id, position++, step);
                }
            }
            repo.planned(userId, id);
            questions.add(userId, id, asks);
        });
        return detail(userId, me, repo.path(userId, id).orElseThrow());
    }

    /** Without the AI's questions: one about each indispensable skill the profile does not show and nobody asked about. */
    private static List<ProfileQuestions.Ask> usual(Readiness.Result fit, List<String> asked) {
        return fit.missing().stream().filter(Readiness.Row::core)
                .filter(n -> asked.stream().noneMatch(q -> Evidence.names(n.name()).stream().anyMatch(x -> Facts.has(q, x)))).limit(3)
                .map(n -> new ProfileQuestions.Ask(cut("skill_" + Analysis.key(n.name()).replace('-', '_'), 40),
                        "Avez-vous déjà utilisé " + n.name() + ", même dans un projet d’études ?",
                        "Cette compétence est demandée pour ce métier et votre profil n’en parle pas.", "skill")).toList();
    }

    private static String key(String kind, String ref, String title) {
        return kind + "|" + (ref != null ? ref : Facts.norm(title));
    }

    /** A step's status, or one piece of a project ticked. « Fait » offers to enter the profile: nothing is added yet. */
    public Detail step(UUID userId, UUID id, UUID stepId, String status, Integer piece, Boolean done) {
        PathRepository.StepRow s = repo.step(userId, id, stepId).orElseThrow(ApiException::notFound);
        ObjectNode detail = (ObjectNode) s.detail().deepCopy();
        String next = status == null ? s.status() : status;
        if (!List.of("todo", "doing", "done").contains(next)) {
            throw ApiException.badRequest("bad_status", "Statut inconnu : à faire, en cours ou fait.");
        }
        if (piece != null) {
            JsonNode part = detail.path("build").path(piece);
            if (!part.isObject()) {
                throw ApiException.notFound();
            }
            ((ObjectNode) part).put("done", Boolean.TRUE.equals(done));
            if (status == null && "todo".equals(s.status()) && Boolean.TRUE.equals(done)) {
                next = "doing";
            }
        }
        String profileStatus = s.profileStatus();
        boolean teaches = List.of("learn", "certification", "project").contains(s.kind());
        if ("done".equals(next) && profileStatus == null && teaches) {
            profileStatus = "offered";
        } else if (!"done".equals(next) && "offered".equals(profileStatus)) {
            profileStatus = null;
        }
        repo.step(userId, stepId, next, profileStatus, detail);
        return detail(userId, id);
    }

    /** The person's yes or no to what a finished step adds to their profile. */
    public Detail answer(UUID userId, UUID id, UUID stepId, boolean accept, GrowthService.Proposal edited) {
        PathRepository.StepRow s = repo.step(userId, id, stepId).orElseThrow(ApiException::notFound);
        if (!"done".equals(s.status()) || !"offered".equals(s.profileStatus())) {
            throw ApiException.conflict("not_offered", "Marquez d’abord cette étape comme faite.");
        }
        if (!accept) {
            repo.profileStatus(userId, stepId, "declined");
            return detail(userId, id);
        }
        ObjectNode added = GrowthService.toProfile(proposal(s), edited, json);
        tx.executeWithoutResult(t -> {
            profiles.add(userId, ProfileDoc.cleanProposal(added), "growth");
            repo.profileStatus(userId, stepId, "added");
        });
        return detail(userId, id);
    }

    private StepView view(PathRepository.StepRow s) {
        List<Resources.Entry> links = s.detail().path("resources").valueStream()
                .flatMap(r -> resources.find(r.asString("")).stream()).toList();
        return new StepView(s.id(), s.stage(), s.kind(), s.title(), s.essential(), s.status(), s.profileStatus(), s.doneAt(), s.detail(),
                links, "certification".equals(s.kind()) ? catalog.find(s.ref()).orElse(null) : null,
                "offered".equals(s.profileStatus()) ? proposal(s) : null);
    }

    private GrowthService.Proposal proposal(PathRepository.StepRow s) {
        List<String> skills = s.detail().path("skills").valueStream().map(x -> x.asString("")).filter(x -> !x.isEmpty()).toList();
        return switch (s.kind()) {
            case "certification" -> {
                Catalog.Entry e = catalog.find(s.ref()).orElse(null);
                yield new GrowthService.Proposal("education", s.title(), e == null ? "" : e.issuer(),
                        e == null ? "" : e.kindLabel(), skills);
            }
            case "project" -> new GrowthService.Proposal("project", s.title(), "", s.detail().path("result").asString(""), skills);
            default -> new GrowthService.Proposal("skill", "Appris et pratiqué : " + s.title(), "", "", skills);
        };
    }

    // ---------------------------------------------------------------- the interview of the job

    public Detail interview(UUID userId, UUID id) {
        PathRepository.PathRow p = repo.path(userId, id).orElseThrow(ApiException::notFound);
        limits.check("path-interview:" + userId, 10, Duration.ofHours(1));
        Me me = me(userId);
        Figures f = figures(p);
        Readiness.Result fit = fit(me, p, f);
        List<String> known = p.interview() == null ? List.of() : p.interview().path("questions").valueStream()
                .map(q -> cut(q.path("question").asString(""), 140)).toList();
        List<String> lines = offerLines(f, fit);
        List<String> names = account.nameParts(userId);
        Together.Answers<JsonNode> answers = Together.ask(InterviewPrep.PARTS.stream().<Supplier<JsonNode>>map(part -> () -> ai.chat(
                "career.interview", List.of(new AiClient.Message("system", InterviewPrep.SYSTEM), new AiClient.Message("user",
                        InterviewPrep.prompt(p.title(), fit, me.background(), lines, known, part))),
                2400, 0.5, true, names).data()).toList());
        ObjectNode made = InterviewPrep.read(answers.done(), fit, me.facts(), me.vocabulary());
        if (made == null) {
            throw answers.silent() != null ? answers.silent() : ApiException.unavailable("ai_empty", "L’IA n’a pas écrit de questions utilisables. Réessayez dans quelques minutes.");
        }
        repo.interview(userId, id, made);
        return detail(userId, id);
    }

    /** « Je sais » or « à revoir » on one question: the weak points follow. */
    public Detail mark(UUID userId, UUID id, int question, String mark) {
        PathRepository.PathRow p = repo.path(userId, id).orElseThrow(ApiException::notFound);
        ObjectNode interview = p.interview() == null ? null : (ObjectNode) p.interview().deepCopy();
        if (interview == null || !InterviewPrep.mark(interview, question, mark)) {
            throw ApiException.notFound();
        }
        repo.interview(userId, id, interview);
        return detail(userId, id);
    }

    /** The job written as an offer, for a session of the practice room: what it asks for and what will be tested. */
    public String asOffer(UUID userId, UUID id) {
        PathRepository.PathRow p = repo.path(userId, id).orElseThrow(ApiException::notFound);
        Readiness.Result fit = fit(me(userId), p, figures(p));
        StringBuilder b = new StringBuilder("Métier visé par le candidat (ce n'est pas une offre d'une entreprise).\n");
        b.append("Compétences indispensables : ")
                .append(String.join(", ", fit.needs().stream().filter(Readiness.Row::core).map(Readiness.Row::name).toList())).append('\n');
        b.append("Compétences utiles : ")
                .append(String.join(", ", fit.needs().stream().filter(n -> !n.core()).map(Readiness.Row::name).toList())).append('\n');
        List<String> weak = InterviewPrep.weak(p.interview(), fit);
        if (!weak.isEmpty()) {
            b.append("À travailler en priorité avec ce candidat : ").append(String.join(", ", weak)).append('\n');
        }
        return b.toString();
    }

    public String title(UUID userId, UUID id) {
        return repo.path(userId, id).orElseThrow(ApiException::notFound).title();
    }

    /** What three real offers of this job ask for, without their text. */
    private static List<String> offerLines(Figures f, Readiness.Result fit) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(3, f.examples().size()); i++) {
            String text = f.texts().get(i);
            List<String> asked = fit.needs().stream().map(Readiness.Row::name)
                    .filter(n -> Evidence.names(n).stream().anyMatch(x -> Facts.hasIn(text, x))).limit(8).toList();
            out.add(f.examples().get(i).title() + (asked.isEmpty() ? "" : " : " + String.join(", ", asked)));
        }
        return out;
    }

    // ---------------------------------------------------------------- what is read

    private Me me(UUID userId) {
        JsonNode profile = profiles.doc(userId);
        JsonNode cv = cvs.primary(userId).map(CvLibrary.Cv::tree).orElse(null);
        CandidateContext.Context context = CandidateContext.build(profile, cv, List.of(), "fr");
        String facts = ProfileQuestions.facts(cv, profile);
        String headline = cv == null ? "" : CvTree.pick(cv.path("header").get("title"), "fr");
        List<String> named = Analysis.titles(profile.path("target").asString(""), profile.path("alsoOpen").asString(""), headline)
                .stream().limit(5).toList();
        return new Me(profile, cv, facts, context.background(), context.goals(), Experience.total(cv, profile, YearMonth.now(TUNIS)),
                Evidence.of(facts, repo.learnt(userId)), ProfileQuestions.vocabulary(cv, profile), named,
                facts.length() + "-" + Integer.toHexString((facts + context.goals()).hashCode()));
    }

    private PathCard card(UUID userId, Me me, PathRepository.PathRow p) {
        Figures f = figures(p);
        Readiness.Result fit = fit(me, p, f);
        boolean chosen = "chosen".equals(p.status());
        if (chosen) {
            repo.score(userId, p.id(), LocalDate.now(TUNIS), fit.score(), fit.level().name());
        }
        JsonNode a = p.analysis();
        boolean idea = "ai".equals(p.source()) && !me.named().isEmpty() && !MarketOffers.names(p.title(), me.named());
        int weeks = fit.missing().isEmpty() ? 0 : a.path("weeks").asInt(0);
        return new PathCard(p.id(), p.title(), p.source(), p.status(), idea, a.path("why").asString(""), keywords(p), fit, f.offers(),
                f.examples(), a.path("experience").asString(""), a.path("next").valueStream().map(x -> x.asString("")).toList(), weeks,
                p.plannedAt() != null, p.plannedAt() == null && p.interview() == null ? null : progress(userId, p));
    }

    private Progress progress(UUID userId, PathRepository.PathRow p) {
        int[] n = new int[6];
        for (PathRepository.StepRow s : repo.steps(userId, p.id())) {
            int i = switch (s.kind()) {
                case "learn" -> 0;
                case "certification" -> 2;
                case "project" -> 4;
                default -> -1;
            };
            if (i >= 0) {
                n[i + 1]++;
                n[i] += "done".equals(s.status()) ? 1 : 0;
            }
        }
        int known = InterviewPrep.count(p.interview(), "known");
        int asked = InterviewPrep.count(p.interview(), null);
        int total = n[1] + n[3] + n[5] + (asked > 0 ? 1 : 0);
        double done = n[0] + n[2] + n[4] + (asked > 0 ? (double) known / asked : 0);
        return new Progress(n[0], n[1], n[2], n[3], n[4], n[5], known, asked, total == 0 ? 0 : (int) Math.round(done * 100 / total));
    }

    private static Readiness.Result fit(Me me, PathRepository.PathRow p, Figures f) {
        return Readiness.of(needs(p), me.evidence(), me.years(), p.analysis().path("years").asDouble(0), f.needs());
    }

    private static List<Readiness.Need> needs(PathRepository.PathRow p) {
        return p.analysis().path("needs").valueStream()
                .map(n -> new Readiness.Need(n.path("name").asString(""), n.path("core").asBoolean(false))).toList();
    }

    private static List<String> keywords(PathRepository.PathRow p) {
        List<String> out = p.analysis().path("keywords").valueStream().map(k -> k.asString("")).filter(k -> !k.isBlank()).toList();
        return out.isEmpty() ? List.of(p.title()) : out;
    }

    /** What the indexed offers of this job say: how many, a few of them, and how often each need is asked for. */
    private Figures figures(PathRepository.PathRow p) {
        String key = p.id() + "|" + p.analysis().path("needs").size();
        Cached c = figures.get(key);
        Instant now = Instant.now();
        if (c != null && c.at().isAfter(now.minus(Duration.ofMinutes(10)))) {
            return c.figures();
        }
        // The same title can be another job: « Responsable technique » of a quarry names none of this job's skills
        List<String> words = needs(p).stream().flatMap(n -> Evidence.names(n.name()).stream()).distinct().toList();
        List<MarketOffers.Offer> found = new ArrayList<>(offers.precise(keywords(p), Market.DAYS).stream()
                .filter(o -> o.facts().text().length() < SHORT_TEXT || words.stream().anyMatch(w -> Facts.hasIn(o.facts().text(), w))).toList());
        found.sort(Comparator.comparing(MarketOffers.Offer::day).reversed());
        List<String> texts = found.stream().map(o -> o.facts().text()).toList();
        Map<String, Integer> needs = new LinkedHashMap<>();
        for (Readiness.Need n : needs(p)) {
            List<String> names = Evidence.names(n.name());
            needs.put(n.name(), (int) texts.stream().filter(t -> names.stream().anyMatch(x -> Facts.hasIn(t, x))).count());
        }
        Figures f = new Figures(found.size(), found.stream().limit(3).map(o -> new Market.OfferRef(o.id().toString(), o.title(),
                o.company() == null ? "" : o.company(), o.source(), o.url())).toList(), needs, texts);
        if (figures.size() > 3000) {
            figures.clear();
        }
        figures.put(key, new Cached(now, f));
        return f;
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
