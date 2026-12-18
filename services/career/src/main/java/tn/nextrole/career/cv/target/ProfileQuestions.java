package tn.nextrole.career.cv.target;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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
import tn.nextrole.career.growth.GithubProject;
import tn.nextrole.career.growth.GithubService;
import tn.nextrole.career.profile.ProfileDoc;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.career.profile.Work;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What the profile does not say yet, asked as simple questions: the same list for « CV par objectif », « Mes métiers » and
 * « Candidatures automatiques », so nothing is asked twice. The AI may tidy an answer; it enters the profile only once the
 * person has read it and said yes, and only with what they said themselves.
 */
@Service
public class ProfileQuestions {

    /** One question to ask; key: a short stable word, one per person; need: the words of the offer it is about, or null. */
    public record Ask(String key, String question, String why, String kind, String need) {

        public Ask(String key, String question, String why, String kind) {
            this(key, question, why, kind, null);
        }
    }

    /** One follow-up already settled, or the one waiting: kind type, company, repo, part or detail; choices: buttons, or none. */
    public record Step(String kind, String question, List<Answer.Choice> choices, String answer, boolean skipped) {
    }

    /**
     * What the repository given as proof shows.
     *
     * @param share the person's part of the commits, 0 to 100, or null when nextrole cannot say
     */
    public record Repo(String url, String name, String owner, boolean mine, int contributors, Integer share, boolean fork, String architecture,
                       List<String> technologies, JsonNode features, List<String> planned, List<String> practices, String note) {
    }

    /** What « oui » did. inCv: the main CV has a new version with it; it never changes without the person asking. */
    public record Kept(List<View> questions, boolean inCv, String title) {
    }

    /** The questions of one offer. asked: they were looked for; stale: an answer entered the profile after its CV was made. */
    public record OfOffer(boolean asked, boolean stale, List<View> questions) {
    }

    /**
     * @param need     the words of the offer it is about, or null
     * @param improved the answer tidied by the AI, null when it added something the person did not say (their words stay)
     * @param adds     what « oui » would put in the profile: entries, skills, languages, or their own words
     * @param ask      the follow-up that waits, or empty
     * @param steps    the follow-ups, the one that waits last
     * @param note     why the AI has not read the last words (the day's limit, no answer), or null
     */
    public record View(UUID id, UUID pathId, UUID applicationId, String need, String question, String why, String kind, String status, String answer,
                       String improved, JsonNode adds, String ask, List<Step> steps, Repo repo, String note) {
    }

    private static final Logger log = LoggerFactory.getLogger(ProfileQuestions.class);
    private static final String AI_SILENT = "L’IA ne répond pas pour le moment. Vos mots sont gardés : réessayez dans quelques minutes.";

    private final TargetRepository repo;
    private final ProfileService profiles;
    private final CvLibrary cvs;
    private final GithubService github;
    private final AiClient ai;
    private final AccountClient account;
    private final RateLimiter limits;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    ProfileQuestions(TargetRepository repo, ProfileService profiles, CvLibrary cvs, GithubService github, AiClient ai, AccountClient account,
                     RateLimiter limits, TransactionTemplate tx, JsonMapper json) {
        this.repo = repo;
        this.profiles = profiles;
        this.cvs = cvs;
        this.github = github;
        this.ai = ai;
        this.account = account;
        this.limits = limits;
        this.tx = tx;
        this.json = json;
    }

    // ---------------------------------------------------------------- what other packages read

    /** Every word the CV and the profile say: what a text about the person may repeat. */
    public static String facts(JsonNode tree, JsonNode profile) {
        return tree == null ? TargetCv.profileText(profile) : TargetCv.source(tree, profile);
    }

    /** The common skills with the person's own ones. */
    public static List<String> vocabulary(JsonNode tree, JsonNode profile) {
        return TargetCv.vocabulary(tree == null ? ProfileDoc.empty() : tree, profile);
    }

    /** What {@code text} states about a person that {@code facts} never says ({@link TargetCv#invented}). */
    public static List<String> invented(String text, String facts, List<String> vocabulary) {
        return TargetCv.invented(text, facts, vocabulary);
    }

    /** The questions of an AI answer (an array), cleaned: at most five, each with a key and a « ? ». */
    public static List<Ask> read(JsonNode questions) {
        ObjectNode plan = JsonMapper.builder().build().createObjectNode();
        plan.set("questions", questions == null ? plan.arrayNode() : questions);
        return TargetCv.questions(plan).stream().filter(q -> !"type".equals(q.kind())).map(q -> new Ask(q.key(), q.question(), q.why(), q.kind())).toList();
    }

    // ---------------------------------------------------------------- the list

    /** The questions waiting: an answer to confirm first, then the open ones, those of {@code pathId} before the others. */
    public List<View> waiting(UUID userId, UUID pathId) {
        return repo.waiting(userId, pathId).stream().map(this::view).toList();
    }

    /** The words of every question already asked, with what was answered: given to the AI so that it asks something else. */
    public List<String> asked(UUID userId) {
        return repo.asked(userId).stream().map(q -> q.question() + switch (q.status()) {
            case "skipped" -> " (passée)";
            case "open" -> " (en attente)";
            default -> q.answer() == null ? "" : " → " + OfferCv.cut(q.answer(), 120);
        }).toList();
    }

    public void add(UUID userId, UUID pathId, List<Ask> questions) {
        List<TargetRepository.QuestionRow> asked = repo.asked(userId);
        List<TargetCv.Question> fresh = TargetCv.fresh(
                questions.stream().map(q -> new TargetCv.Question(q.key(), q.question(), q.why(), q.kind())).toList(),
                asked.stream().map(TargetRepository.QuestionRow::key).toList(),
                asked.stream().map(TargetRepository.QuestionRow::question).toList());
        repo.addForPath(userId, pathId, fresh);
    }

    /** The questions of one offer, settled ones included. */
    public OfOffer ofOffer(UUID userId, UUID applicationId) {
        boolean[] state = repo.offerState(userId, applicationId);
        return new OfOffer(state[0], state[1], repo.ofApplication(userId, applicationId).stream().map(this::view).toList());
    }

    /** Questions drawn from one offer: those already asked for another one are not asked again. */
    public void addForOffer(UUID userId, UUID applicationId, List<Ask> questions) {
        List<TargetRepository.QuestionRow> asked = repo.asked(userId);
        List<TargetCv.Question> fresh = TargetCv.fresh(
                questions.stream().map(q -> new TargetCv.Question(q.key(), q.question(), q.why(), q.kind())).toList(),
                asked.stream().map(TargetRepository.QuestionRow::key).toList(),
                asked.stream().map(TargetRepository.QuestionRow::question).toList());
        repo.addForOffer(userId, applicationId, fresh, fresh.stream().map(f -> questions.stream().filter(q -> q.key().equals(f.key()))
                .map(Ask::need).findFirst().orElse(null)).toList());
    }

    // ---------------------------------------------------------------- an answer

    /**
     * The answer is read as a recruiter would: what it is (a client's project, a personal one, more about a known job…), the lines it
     * is worth in a CV, and what is worth asking back. Nothing is saved in the profile yet. A text that says more than the person did
     * is refused; without the AI, their own words are proposed as they are. A changed answer starts the exchange again.
     */
    public View improve(UUID userId, UUID id, String answer) {
        TargetRepository.QuestionRow q = repo.question(userId, id).orElseThrow(ApiException::notFound);
        if (!List.of("open", "answered", "skipped").contains(q.status())) {
            throw ApiException.conflict("question_closed", "Cette question a déjà une réponse.");
        }
        String said = OfferCv.cut(answer == null ? "" : answer.strip(), 2000);
        if (said.length() < 2) {
            throw ApiException.badRequest("no_answer", "Écrivez d’abord votre réponse.");
        }
        limits.check("profile-answer:" + userId, 60, Duration.ofHours(1));
        if ("type".equals(q.kind())) {
            return typeOf(userId, q, said);
        }
        // An address pasted in the answer itself is read at once
        GithubProject.Proof proof = null;
        if (GithubProject.named(said)) {
            try {
                proof = github.prove(userId, said);
                proof = Answer.another(said, proof) ? null : proof;
            } catch (ApiException e) {
                log.info("The repository named in an answer was not read: {}", e.code());
            }
        }
        return settle(userId, q, said, new ArrayList<>(), proof, null);
    }

    /** The follow-up that waits gets its answer: a button, a repository or words. Null or empty: « Passer ». */
    public View follow(UUID userId, UUID id, String answer) {
        TargetRepository.QuestionRow q = repo.question(userId, id).orElseThrow(ApiException::notFound);
        List<Answer.Turn> thread = thread(q);
        if (!"answered".equals(q.status()) || thread.isEmpty() || !thread.getLast().open()) {
            throw ApiException.conflict("nothing_asked", "Il n’y a plus de précision à donner ici.");
        }
        limits.check("profile-answer:" + userId, 60, Duration.ofHours(1));
        Answer.Turn turn = thread.getLast();
        String said = OfferCv.cut(answer == null ? "" : answer.strip(), 1000);
        GithubProject.Proof proof = proof(q);
        boolean words = false;
        if (said.isEmpty() || !"type".equals(turn.kind()) && Answer.no(said)) {
            thread.set(thread.size() - 1, turn.skip());
        } else if ("type".equals(turn.kind())) {
            if (turn.choices().stream().noneMatch(c -> c.value().equals(said))) {
                throw ApiException.badRequest("unknown_choice", "Choisissez une des réponses.");
            }
            thread.set(thread.size() - 1, turn.said(said));
        } else if ("repo".equals(turn.kind())) {
            proof = sameProject(Answer.said(q.answer(), thread), github.prove(userId, said));
            thread.set(thread.size() - 1, turn.said(proof.url()));
        } else {
            thread.set(thread.size() - 1, turn.said(said));
            words = true;
        }
        return settle(userId, q, q.answer(), thread, proof, words ? null : q);
    }

    /** « Ajouter un dépôt GitHub », whatever was asked: the project of this answer gets its proof. */
    public View prove(UUID userId, UUID id, String address) {
        TargetRepository.QuestionRow q = repo.question(userId, id).orElseThrow(ApiException::notFound);
        if (!"answered".equals(q.status())) {
            throw ApiException.conflict("no_answer", "Répondez d’abord à la question.");
        }
        limits.check("profile-answer:" + userId, 60, Duration.ofHours(1));
        List<Answer.Turn> thread = thread(q);
        GithubProject.Proof proof = sameProject(Answer.said(q.answer(), thread), github.prove(userId, address));
        if (!thread.isEmpty() && "repo".equals(thread.getLast().kind()) && thread.getLast().open()) {
            thread.set(thread.size() - 1, thread.getLast().said(proof.url()));
        }
        return settle(userId, q, q.answer(), thread, proof, q);
    }

    /** Another project's repository proves nothing of this one: the question waits for the right address. */
    private static GithubProject.Proof sameProject(String said, GithubProject.Proof proof) {
        if (Answer.another(said, proof)) {
            throw ApiException.conflict("other_project", "Ce dépôt montre " + String.join(", ", proof.technologies().stream().limit(3).toList())
                    + " : ce n’est pas le projet que vous décrivez. Donnez l’adresse de ce projet-là, ou passez.");
        }
        return proof;
    }

    /**
     * Reads the whole exchange and keeps the proposal it is worth, with the next follow-up.
     *
     * @param kept the row whose reading still holds (a button or a repository changes no word), or null to read again
     */
    private View settle(UUID userId, TargetRepository.QuestionRow q, String said, List<Answer.Turn> thread, GithubProject.Proof proof,
                        TargetRepository.QuestionRow kept) {
        JsonNode profile = profiles.doc(userId);
        List<JsonNode> entries = entries(profile);
        Answer.Read read;
        String note = null;
        if (kept != null) {
            read = before(kept);
        } else {
            JsonNode data = null;
            try {
                data = ai.chat("career.answer", List.of(new AiClient.Message("system", Answer.SYSTEM),
                        new AiClient.Message("user", Answer.prompt(q.question(), q.need(), said, thread, entries))), 1300, 0.2, true,
                        account.nameParts(userId)).data();
            } catch (ApiException e) {
                log.warn("Answer not read by the AI: {} {}", e.status(), e.code());
                note = "quota_reached".equals(e.code()) ? e.getMessage() + " Vos mots sont gardés." : AI_SILENT;
            }
            // The AI is silent on a follow-up: what it had already found stays
            read = data == null && !thread.isEmpty() && Answer.first(q.proposal()) != null ? before(q)
                    : Answer.read(data != null && data.isObject() ? data : null, q.question(), said, thread, entries, Facts.vocabulary(skillNames(profile)));
        }
        ObjectNode adds = Answer.settle(read.adds(), thread, proof, entries);
        known(adds, profile);
        Answer.Turn next = Answer.next(adds, thread, read.ask(), proof, entries);
        if (next != null) {
            thread.add(next);
        }
        if (adds != null && !read.ask().isEmpty()) {
            // Kept beside the proposal so that a button does not lose it; never shown twice
            adds.put("ask", read.ask());
        }
        if (adds != null) {
            adds.remove("note");
            if (note != null) {
                adds.put("note", note);
            }
        }
        repo.improved(userId, q.id(), said, read.improved(), adds, json.valueToTree(thread), proof == null ? null : json.valueToTree(proof));
        return view(repo.question(userId, q.id()).orElseThrow());
    }

    /** The reading this question already has. */
    private static Answer.Read before(TargetRepository.QuestionRow q) {
        return new Answer.Read(q.improved(), q.proposal() == null ? null : (ObjectNode) q.proposal().deepCopy(),
                q.proposal() == null ? "" : q.proposal().path("ask").asString(""));
    }

    /** « Emploi, stage ou freelance ? » on one line of the profile: the person's word settles it, without the AI. */
    private View typeOf(UUID userId, TargetRepository.QuestionRow q, String type) {
        ObjectNode doc = (ObjectNode) profiles.doc(userId);
        ObjectNode entry = doc.path("entries").valueStream().filter(e -> TYPE_KEY.concat(e.path("id").asString("")).startsWith(q.key()))
                .map(e -> (ObjectNode) e).findFirst().orElse(null);
        if (entry == null) {
            repo.status(userId, q.id(), q.status(), "skipped");
            throw ApiException.conflict("entry_gone", "Cette expérience n’est plus dans votre profil.");
        }
        if (!Work.known(entry.path("kind").asString(""), type)) {
            throw ApiException.badRequest("unknown_choice", "Choisissez une des réponses.");
        }
        entry.put("type", type).put("typeSure", true).put("confirmed", true);
        tx.executeWithoutResult(s -> {
            profiles.save(userId, doc);
            repo.improved(userId, q.id(), Work.LABELS.get(type), null, null, json.createArrayNode(), null);
            repo.status(userId, q.id(), "answered", "added");
        });
        return view(repo.question(userId, q.id()).orElseThrow());
    }

    private static final String TYPE_KEY = "type_";

    /** The question about the first dated line of the profile nobody has said the nature of, or null. */
    public static Ask typeQuestion(JsonNode profile) {
        for (JsonNode e : profile.path("entries")) {
            if ("job".equals(e.path("kind").asString("")) && !e.path("typeSure").asBoolean(false) && !e.path("dates").asString("").isBlank()) {
                String name = e.path("title").asString("") + (e.path("org").asString("").isBlank() ? "" : " · " + e.path("org").asString(""));
                return new Ask(OfferCv.cut(TYPE_KEY + e.path("id").asString(""), 40), "« " + OfferCv.cut(name, 120) + " » : était-ce un emploi, un stage ou du freelance ?",
                        "Les recruteurs comptent à part les années en entreprise et les années en freelance.", "type");
            }
        }
        return null;
    }

    /**
     * The person's yes: what they read, edited or not, and the skills they kept enter the profile; what the profile said before stays
     * with the entry. With {@code toCv} the main CV gets a new version that has it too.
     */
    public Kept keep(UUID userId, UUID id, String text, List<String> skills, JsonNode entry, boolean toCv) {
        TargetRepository.QuestionRow q = repo.question(userId, id).orElseThrow(ApiException::notFound);
        if (!"answered".equals(q.status()) || q.proposal() == null) {
            throw ApiException.conflict("nothing_to_add", "Il n’y a rien à ajouter pour cette question.");
        }
        ObjectNode clean = Answer.edited((ObjectNode) q.proposal(), text, skills, entry);
        if (clean == null) {
            throw ApiException.badRequest("empty_proposal", "Il ne reste rien à ajouter.");
        }
        CvLibrary.Cv cv = toCv ? cvs.primary(userId).orElse(null) : null;
        String title = clean.path("entries").path(0).path("title").asString("");
        Boolean inCv = tx.execute(s -> {
            if (!repo.status(userId, id, "answered", "added")) {
                throw ApiException.conflict("question_closed", "Cette réponse a déjà été traitée.");
            }
            profiles.add(userId, clean, TargetService.ANSWERED_SOURCE);
            return cv != null && toCv(userId, cv, clean, title.isEmpty() ? q.question() : title);
        });
        return new Kept(waiting(userId, q.pathId()), Boolean.TRUE.equals(inCv), title);
    }

    /** The entry as the profile now has it, and the new skills, in the main CV: a new version, nothing it says is replaced. */
    private boolean toCv(UUID userId, CvLibrary.Cv cv, JsonNode clean, String note) {
        JsonNode profile = profiles.doc(userId);
        ObjectNode few = json.createObjectNode();
        ArrayNode entries = few.putArray("entries");
        for (JsonNode added : clean.path("entries")) {
            profile.path("entries").valueStream().filter(e -> added.has("into") ? added.path("into").asString("").equals(e.path("id").asString(""))
                    : added.path("title").asString("").equalsIgnoreCase(e.path("title").asString("")) && added.path("kind").asString("").equals(e.path("kind").asString("")))
                    .reduce((a, b) -> b).ifPresent(entries::add);
        }
        ArrayNode skills = few.putArray("skills");
        clean.path("skills").forEach(skills::add);
        if (entries.isEmpty() && skills.isEmpty()) {
            return false;
        }
        ObjectNode tree = CvLibrary.clean(cv.tree());
        CvLibrary.add(tree, few, "fr");
        return cvs.replace(userId, cv.id(), tree, OfferCv.cut("Votre réponse : " + note, 120));
    }

    /** « Passer », or « ne rien ajouter » after an answer. */
    public void skip(UUID userId, UUID id) {
        repo.question(userId, id).orElseThrow(ApiException::notFound);
        if (!repo.status(userId, id, "open", "skipped")) {
            repo.status(userId, id, "answered", "declined");
        }
    }

    private View view(TargetRepository.QuestionRow q) {
        List<Answer.Turn> thread = thread(q);
        GithubProject.Proof p = proof(q);
        JsonNode adds = q.proposal();
        String note = adds == null ? null : adds.path("note").asString(null);
        if (adds != null && (adds.has("ask") || adds.has("note"))) {
            ObjectNode shown = (ObjectNode) adds.deepCopy();
            shown.remove(List.of("ask", "note"));
            adds = shown;
        }
        return new View(q.id(), q.pathId(), q.applicationId(), q.need(), q.question(), q.why(), q.kind(), q.status(), q.answer(), q.improved(), adds,
                "answered".equals(q.status()) && !thread.isEmpty() && thread.getLast().open() ? thread.getLast().question() : "",
                thread.stream().map(t -> new Step(t.kind(), t.question(), t.choices(), t.answer(), t.skipped())).toList(),
                p == null ? null : new Repo(p.url(), p.name(), p.owner(), p.mine(), p.contributors(), p.share(), p.fork(), p.architecture(), p.technologies(),
                        json.valueToTree(p.features()), p.planned(), p.practices(), p.note()), note);
    }

    private List<Answer.Turn> thread(TargetRepository.QuestionRow q) {
        List<Answer.Turn> out = new ArrayList<>();
        q.thread().forEach(t -> out.add(json.treeToValue(t, Answer.Turn.class)));
        return out;
    }

    private GithubProject.Proof proof(TargetRepository.QuestionRow q) {
        return q.repo() == null ? null : json.treeToValue(q.repo(), GithubProject.Proof.class);
    }

    /** The jobs and the projects of the profile an answer may tell more about. */
    private static List<JsonNode> entries(JsonNode profile) {
        return profile.path("entries").valueStream().filter(e -> !"education".equals(e.path("kind").asString(""))).limit(15).toList();
    }

    /** A skill the profile already has is not proposed again. */
    private static void known(ObjectNode adds, JsonNode profile) {
        if (adds == null || !adds.path("skills").isArray()) {
            return;
        }
        Set<String> have = new HashSet<>(skillNames(profile).stream().map(ProfileQuestions::plain).toList());
        ArrayNode left = adds.arrayNode();
        adds.path("skills").forEach(s -> {
            if (!have.contains(plain(s.path("name").asString("")))) {
                left.add(s);
            }
        });
        if (left.isEmpty() && !adds.path("entries").isEmpty()) {
            adds.remove("skills");
        } else if (!left.isEmpty()) {
            adds.set("skills", left);
        }
    }

    /** « .NET 8 » is « .NET ». */
    private static String plain(String skill) {
        return Facts.norm(skill).strip().replaceAll("\\s+v?\\d[\\d.]*$", "");
    }

    private static List<String> skillNames(JsonNode profile) {
        List<String> out = new ArrayList<>();
        profile.path("skills").forEach(s -> out.add(s.path("name").asString("")));
        return out;
    }
}
