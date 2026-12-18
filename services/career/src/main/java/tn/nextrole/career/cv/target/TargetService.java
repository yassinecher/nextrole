package tn.nextrole.career.cv.target;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.apply.OfferCv;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.career.clients.AiClient;
import tn.nextrole.career.cv.CvLibrary;
import tn.nextrole.career.cv.CvTree;
import tn.nextrole.career.profile.ProfileDoc;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.career.search.JobRepository;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * « CV par objectif » (lot CV-5): a new CV of « Mes CV » aimed at a role and a sector, made from the
 * profile or one of the candidate's CVs, with the AI choosing, ordering and rewording only their facts
 * (checked by {@link TargetCv}). The AI's questions on what is missing are asked one at a time, can be
 * skipped, and an answer enters the profile only once the candidate accepts it; the CV is then made
 * again. The AI calls run outside any transaction and never read a name or contact detail.
 */
@Service
public class TargetService {

    /** What the wizard sends: the source of the facts and the goal (a role, an offer, a pasted text, own words). */
    record NewTarget(String source, UUID sourceCvId, String goal, String role, String sector, UUID jobId, UUID applicationId,
                     String text, String name, String language) {
    }

    public record QuestionView(UUID id, String question, String why, String kind, String status, String answer,
                               JsonNode proposal) {
    }

    public record TargetView(UUID cvId, String name, String role, String sector, String sectorLabel, String template,
                             String source, String goal, String offerTitle, JsonNode view, JsonNode compare,
                             QuestionView question, int questionsLeft, String aiError, OffsetDateTime updatedAt) {
    }

    public record SectorView(String id, String label, String template) {
    }

    record Options(List<SectorView> sectors, List<TargetRepository.OfferText> applications) {
    }

    static final String AI_DOWN = "L’IA ne répond pas : le CV reprend vos informations, rangées par des règles simples. "
            + "Vous pourrez le refaire avec l’IA plus tard.";
    static final String ANSWERED_SOURCE = "cv-target";

    private static final Logger log = LoggerFactory.getLogger(TargetService.class);

    private final TargetRepository repo;
    private final CvLibrary library;
    private final ProfileService profiles;
    private final JobRepository jobs;
    private final AiClient ai;
    private final AccountClient account;
    private final RateLimiter limits;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    TargetService(TargetRepository repo, CvLibrary library, ProfileService profiles, JobRepository jobs, AiClient ai,
                  AccountClient account, RateLimiter limits, TransactionTemplate tx, JsonMapper json) {
        this.repo = repo;
        this.library = library;
        this.profiles = profiles;
        this.jobs = jobs;
        this.ai = ai;
        this.account = account;
        this.limits = limits;
        this.tx = tx;
        this.json = json;
    }

    Options options(UUID userId) {
        return new Options(Sectors.ALL.stream().map(s -> new SectorView(s.id(), s.label(), s.template())).toList(),
                repo.applications(userId));
    }

    // ---------------------------------------------------------------- a new CV

    TargetView create(UUID userId, NewTarget r) {
        limits.check("cv-target:" + userId, 12, Duration.ofHours(1));
        String lang = "en".equals(r.language()) ? "en" : "fr";
        String source = "cv".equals(r.source()) ? "cv" : "profile";
        JsonNode profile = profiles.doc(userId);

        // The goal: an offer of the search, one of the candidate's applications, a pasted text or their own words.
        String offerTitle = null;
        String offerCompany = null;
        String offerText = null;
        UUID jobId = null;
        UUID applicationId = null;
        if (r.jobId() != null) {
            JobRepository.Job job = jobs.find(r.jobId()).orElseThrow(ApiException::notFound);
            jobId = job.id();
            offerTitle = job.title();
            offerCompany = job.company();
            offerText = job.description();
        } else if (r.applicationId() != null) {
            TargetRepository.OfferText a = repo.application(userId, r.applicationId()).orElseThrow(ApiException::notFound);
            applicationId = a.id();
            offerTitle = a.title();
            offerCompany = a.company();
            offerText = a.text();
        } else if (!blank(r.text())) {
            offerText = r.text().strip();
            if (offerText.length() < 60) {
                throw ApiException.badRequest("offer_too_short", "Collez tout le texte de l’offre : il est trop court.");
            }
            offerTitle = firstLine(offerText);
        }
        String goal = blank(r.goal()) ? null : cut(r.goal().strip(), 300);
        String role = !blank(r.role()) ? r.role().strip() : !blank(offerTitle) && blank(goal) ? offerTitle.strip() : goal;
        if (blank(role)) {
            throw ApiException.badRequest("no_role", "Dites le poste visé, ou choisissez une offre.");
        }
        role = cut(role, 120);
        String said = String.join("\n", role, nullToEmpty(goal), nullToEmpty(offerTitle));
        String sector = Sectors.find(r.sector()).map(Sectors.Sector::id).orElseGet(() -> Sectors.guess(said));
        TargetCv.Goal target = new TargetCv.Goal(role, sector, goal, offerTitle, offerCompany, offerText);

        UUID sourceCvId = "cv".equals(source) ? r.sourceCvId() : null;
        if ("cv".equals(source) && sourceCvId == null) {
            throw ApiException.badRequest("no_source", "Choisissez le CV de départ.");
        }
        ObjectNode base = base(userId, source, sourceCvId, null, profile, lang);
        Made made = make(userId, base, profile, target, lang, null);

        String name = blank(r.name()) ? cut("CV " + role, 80) : cut(r.name().strip(), 80);
        Sectors.Sector s = Sectors.of(sector);
        UUID finalJob = jobId;
        UUID finalApplication = applicationId;
        String finalOfferTitle = offerTitle;
        String finalOfferCompany = offerCompany;
        String finalOfferText = offerText;
        String finalRole = role;
        UUID cvId = tx.execute(st -> {
            UUID id = library.create(userId, name, finalRole, s.label(), finalJob, made.built().tree(), cut("Créé pour : " + finalRole, 120));
            repo.insert(userId, new TargetRepository.Target(id, source, sourceCvId, goal, finalRole, sector, finalJob, finalApplication,
                    cut(finalOfferTitle, 200), cut(finalOfferCompany, 160), cut(finalOfferText, 20000), lang, made.view(), null));
            repo.add(userId, id, made.questions());
            return id;
        });
        return get(userId, cvId, made.aiError());
    }

    TargetView get(UUID userId, UUID cvId) {
        return get(userId, cvId, null);
    }

    /** The CV made again from its source and target (after an answer added to the profile): a new version. */
    TargetView remake(UUID userId, UUID cvId) {
        limits.check("cv-target:" + userId, 12, Duration.ofHours(1));
        return remake(userId, cvId, "Refait pour : ");
    }

    // ---------------------------------------------------------------- questions

    TargetView skip(UUID userId, UUID cvId, UUID questionId) {
        question(userId, questionId);
        repo.status(userId, questionId, "open", "skipped");
        return get(userId, cvId);
    }

    /** Reads the answer (with the AI) into a proposal for the profile; the profile does not change yet. */
    TargetView answer(UUID userId, UUID cvId, UUID questionId, String answer) {
        limits.check("cv-target-answer:" + userId, 40, Duration.ofHours(1));
        target(userId, cvId);
        TargetRepository.QuestionRow q = question(userId, questionId);
        if (!"open".equals(q.status())) {
            throw ApiException.conflict("question_closed", "Cette question a déjà une réponse.");
        }
        String text = answer == null ? "" : answer.strip();
        if (text.isEmpty()) {
            throw ApiException.badRequest("no_answer", "Écrivez votre réponse, ou passez la question.");
        }
        JsonNode profile = profiles.doc(userId);
        List<String> vocabulary = Facts.vocabulary(skillNames(profile));
        JsonNode read = null;
        try {
            AiClient.Result result = ai.chat("cv.target", List.of(new AiClient.Message("system", TargetCv.ANSWER_SYSTEM),
                            new AiClient.Message("user", "QUESTION : " + q.question() + "\nRÉPONSE : " + cut(text, 2000))),
                    800, 0.1, true, account.nameParts(userId));
            read = result.data() != null && result.data().isObject() ? result.data() : null;
        } catch (ApiException e) {
            log.warn("Answer not read by the AI: {} {}", e.status(), e.code());
        }
        ObjectNode proposal = TargetCv.proposal(read, q.question(), text, vocabulary);
        if (!repo.answer(userId, questionId, cut(text, 2000), proposal)) {
            throw ApiException.conflict("question_closed", "Cette question a déjà une réponse.");
        }
        return get(userId, cvId);
    }

    /**
     * The candidate's yes or no to what an answer adds. Yes: it enters the profile (as they edited it)
     * and the CV is made again. No: nothing changes.
     */
    TargetView accept(UUID userId, UUID cvId, UUID questionId, boolean accept, JsonNode edited) {
        target(userId, cvId);
        TargetRepository.QuestionRow q = question(userId, questionId);
        if (!"answered".equals(q.status()) || q.proposal() == null) {
            throw ApiException.conflict("nothing_to_add", "Il n’y a rien à ajouter pour cette question.");
        }
        if (!accept) {
            repo.status(userId, questionId, "answered", "declined");
            return get(userId, cvId);
        }
        JsonNode proposal = edited != null && edited.isObject() ? ProfileDoc.cleanProposal(edited) : q.proposal();
        if (proposal == null) {
            throw ApiException.badRequest("empty_proposal", "Il ne reste rien à ajouter.");
        }
        tx.executeWithoutResult(s -> {
            if (!repo.status(userId, questionId, "answered", "added")) {
                throw ApiException.conflict("question_closed", "Cette réponse a déjà été traitée.");
            }
            profiles.add(userId, proposal, ANSWERED_SOURCE);
        });
        return remake(userId, cvId, "Refait avec votre réponse, pour : ");
    }

    // ---------------------------------------------------------------- comparison

    /** One of the candidate's CVs against a job description: what matches, what is missing, what is not met. */
    ObjectNode compare(UUID userId, UUID cvId, UUID jobId, UUID applicationId, String text) {
        CvLibrary.Cv cv = library.find(userId, cvId).orElseThrow(ApiException::notFound);
        String title;
        String body;
        if (jobId != null) {
            JobRepository.Job job = jobs.find(jobId).orElseThrow(ApiException::notFound);
            title = job.title();
            body = job.description();
        } else if (applicationId != null) {
            TargetRepository.OfferText a = repo.application(userId, applicationId).orElseThrow(ApiException::notFound);
            title = a.title();
            body = a.text();
        } else {
            body = text == null ? "" : text.strip();
            if (body.length() < 60) {
                throw ApiException.badRequest("offer_too_short", "Collez tout le texte de l’offre : il est trop court.");
            }
            title = firstLine(body);
        }
        JsonNode profile = profiles.doc(userId);
        JsonNode tree = visibleOnly(cv.tree());
        return TargetCv.compare(tree, profile, title, body, TargetCv.vocabulary(tree, profile));
    }

    // ---------------------------------------------------------------- helpers

    private record Made(TargetCv.Built built, ObjectNode view, List<TargetCv.Question> questions, String aiError) {
    }

    /** Calls the AI (outside any transaction) and checks its plan; without the AI, the rules. */
    private Made make(UUID userId, ObjectNode base, JsonNode profile, TargetCv.Goal goal, String lang, UUID cvId) {
        String sourceSector = TargetCv.sectorOf(base, profile);
        boolean change = TargetCv.changes(sourceSector, goal.sector());
        List<String> vocabulary = TargetCv.vocabulary(base, profile);
        List<TargetRepository.QuestionRow> asked = repo.asked(userId);
        List<String> askedTexts = new ArrayList<>();
        for (TargetRepository.QuestionRow q : asked) {
            askedTexts.add(q.question() + switch (q.status()) {
                case "skipped" -> " (passée)";
                case "open" -> " (en attente)";
                default -> q.answer() == null ? "" : " → " + cut(q.answer(), 160);
            });
        }
        JsonNode plan = null;
        String aiError = null;
        try {
            AiClient.Result result = ai.chat("cv.target", List.of(new AiClient.Message("system", TargetCv.SYSTEM),
                            new AiClient.Message("user", TargetCv.user(base, lang, profile, goal, change, sourceSector, askedTexts))),
                    3000, 0.2, true, account.nameParts(userId));
            plan = result.data() != null && result.data().isObject() ? result.data() : null;
            if (plan == null) {
                aiError = AI_DOWN;
            }
        } catch (ApiException e) {
            log.warn("No CV plan from the AI: {} {}", e.status(), e.code());
            aiError = AI_DOWN;
        }
        TargetCv.Built built = TargetCv.build(base, lang, profile, goal, sourceSector, plan, vocabulary);
        List<TargetCv.Question> fresh = TargetCv.fresh(built.questions(), asked.stream().map(TargetRepository.QuestionRow::key).toList(),
                asked.stream().map(TargetRepository.QuestionRow::question).toList());
        ObjectNode view = built.view();
        if (aiError != null) {
            view.put("aiError", aiError);
        }
        return new Made(built, view, fresh, aiError);
    }

    private TargetView remake(UUID userId, UUID cvId, String note) {
        TargetRepository.Target t = target(userId, cvId);
        CvLibrary.Cv now = library.find(userId, cvId).orElseThrow(ApiException::notFound);
        JsonNode profile = profiles.doc(userId);
        ObjectNode base = base(userId, t.source(), t.sourceCvId(), now, profile, t.lang());
        TargetCv.Goal goal = new TargetCv.Goal(t.role(), t.sector(), t.goal(), t.offerTitle(), t.offerCompany(), t.offerText());
        Made made = make(userId, base, profile, goal, t.lang(), cvId);
        ObjectNode tree = made.built().tree();
        // What the candidate chose on this CV stays: the design and the contact details.
        JsonNode before = CvLibrary.clean(now.tree());
        tree.set("design", before.get("design"));
        ObjectNode header = (ObjectNode) before.get("header").deepCopy();
        header.set("title", tree.path("header").get("title"));
        tree.set("header", header);
        tx.executeWithoutResult(s -> {
            if (!library.replace(userId, cvId, tree, cut(note + t.role(), 120))) {
                throw ApiException.notFound();
            }
            repo.view(userId, cvId, made.view());
            repo.add(userId, cvId, made.questions());
        });
        return get(userId, cvId, made.aiError());
    }

    /**
     * The facts as a CV: the profile in its own words, or the source CV with what the candidate added
     * from their answers. A source CV deleted since: this CV itself, without what the target added.
     */
    private ObjectNode base(UUID userId, String source, UUID sourceCvId, CvLibrary.Cv current, JsonNode profile, String lang) {
        if ("profile".equals(source)) {
            if (profile.path("entries").isEmpty() && profile.path("skills").isEmpty()) {
                throw ApiException.conflict("profile_empty",
                        "Votre profil est vide : faites d’abord l’entretien de départ, ou remplissez votre profil.");
            }
            return library.fromProfile(userId, profile, lang);
        }
        CvLibrary.Cv cv = sourceCvId == null ? null : library.find(userId, sourceCvId).orElse(null);
        ObjectNode tree;
        if (cv != null) {
            tree = CvLibrary.clean(cv.tree());
            // A CV made for another goal: its facts, without what that goal added or set aside.
            if (repo.find(userId, cv.id()).isPresent()) {
                withoutTarget(tree);
            }
        } else if (current != null) {
            tree = CvLibrary.clean(current.tree());
            withoutTarget(tree);
        } else {
            throw ApiException.notFound();
        }
        addAnswered(tree, profile, lang);
        return CvLibrary.clean(tree);
    }

    /** Takes out the transferable skills section and shows again what a target set aside. */
    private void withoutTarget(ObjectNode tree) {
        ArrayNode kept = json.createArrayNode();
        tree.path("sections").forEach(sec -> {
            if (!"key-skills".equals(sec.path("id").asString(""))) {
                kept.add(sec);
            }
        });
        tree.set("sections", kept);
        tree.putObject("hidden");
    }

    /** The entries and skills the candidate added from their answers, put into a CV made from another CV. */
    private void addAnswered(ObjectNode tree, JsonNode profile, String lang) {
        ObjectNode mini = json.createObjectNode();
        ArrayNode entries = mini.putArray("entries");
        ArrayNode skills = mini.putArray("skills");
        ProfileDoc.clean(profile).path("entries").forEach(e -> {
            if (ANSWERED_SOURCE.equals(e.path("source").asString(""))) {
                entries.add(e);
            }
        });
        ProfileDoc.clean(profile).path("skills").forEach(s -> {
            if (ANSWERED_SOURCE.equals(s.path("source").asString(""))) {
                skills.add(s);
            }
        });
        if (entries.isEmpty() && skills.isEmpty()) {
            return;
        }
        CvLibrary.add(tree, mini, lang);
    }

    private TargetView get(UUID userId, UUID cvId, String aiError) {
        TargetRepository.Target t = target(userId, cvId);
        CvLibrary.Cv cv = library.find(userId, cvId).orElseThrow(ApiException::notFound);
        JsonNode compare = null;
        if (!blank(t.offerText())) {
            JsonNode profile = profiles.doc(userId);
            JsonNode tree = visibleOnly(cv.tree());
            compare = TargetCv.compare(tree, profile, t.offerTitle(), t.offerText(), TargetCv.vocabulary(tree, profile));
        }
        QuestionView question = repo.current(userId, cvId)
                .map(q -> new QuestionView(q.id(), q.question(), q.why(), q.kind(), q.status(), q.answer(), q.proposal()))
                .orElse(null);
        Sectors.Sector s = Sectors.of(t.sector());
        String template = CvLibrary.clean(cv.tree()).path("design").path("template").asString(s.template());
        return new TargetView(cvId, cv.name(), t.role(), s.id(), s.label(), template, t.source(), t.goal(), t.offerTitle(), t.view(),
                compare, question, repo.open(userId), aiError, cv.updatedAt());
    }

    /** The CV without what the candidate hid: a hidden item does not count as shown. */
    private JsonNode visibleOnly(JsonNode cv) {
        ObjectNode tree = CvLibrary.clean(cv);
        JsonNode hidden = tree.path("hidden");
        for (JsonNode s : tree.path("sections")) {
            ArrayNode kept = json.createArrayNode();
            for (JsonNode i : s.path("items")) {
                if (!hidden.path(i.path("id").asString("")).asBoolean(false)) {
                    kept.add(i);
                }
            }
            ((ObjectNode) s).set("items", kept);
        }
        return tree;
    }

    private TargetRepository.Target target(UUID userId, UUID cvId) {
        return repo.find(userId, cvId).orElseThrow(ApiException::notFound);
    }

    private TargetRepository.QuestionRow question(UUID userId, UUID id) {
        return repo.question(userId, id).orElseThrow(ApiException::notFound);
    }

    private static List<String> skillNames(JsonNode profile) {
        List<String> out = new ArrayList<>();
        profile.path("skills").forEach(s -> out.add(s.path("name").asString("")));
        return out;
    }

    private static String firstLine(String text) {
        for (String line : text.split("\\R")) {
            if (!line.isBlank()) {
                return cut(line.strip(), 200);
            }
        }
        return "";
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
