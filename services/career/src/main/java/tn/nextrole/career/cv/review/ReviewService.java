package tn.nextrole.career.cv.review;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.career.clients.AiClient;
import tn.nextrole.career.cv.CvService;
import tn.nextrole.career.cv.CvService.CvView;
import tn.nextrole.career.cv.CvTree;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Lot CV-4 « Revue et corrections ». The review of one CV: the code checks what it can (contact,
 * sections, titles, dates, length, template), the AI (task cv.review) judges the wording and proposes
 * corrections; each correction is checked here and dropped when it brings a fact absent from the CV
 * and the profile. A review is kept per CV version and request: asked again, it is read back without
 * a second AI call. Applying the chosen corrections saves one new version of the CV through
 * {@link CvService}: nothing is overwritten, the version before stays restorable. The AI never reads
 * the name or the contact details, and runs outside any transaction.
 */
@Service
class ReviewService {

    record Request(String lang, String targetRole, String jobDescription) {
    }

    record Applied(CvView cv, int applied, int rejected, UUID before) {
    }

    static final Set<String> TOPICS = Set.of("summary", "experience", "education", "skills", "certifications", "projects",
            "languages", "achievements", "relevance");
    static final Set<String> PRIORITIES = Set.of("high", "medium", "low");
    static final int MAX_JOB = 6000;
    static final int MAX_CORRECTIONS = 20;
    static final String AI_DOWN = "L’IA ne répond pas : voici les contrôles faits sans elle. Relancez la revue plus tard pour l’avis sur le texte.";
    static final String ESTIMATE = "Ces scores sont des estimations pour vous aider à améliorer le CV. Ils ne prédisent jamais une embauche.";

    private static final String SYSTEM = """
            Tu relis le CV d’un candidat en Tunisie et tu proposes des corrections du texte, en %s.
            Règle d’or : rien d’inventé. Une correction change les mots, jamais les faits : aucun chiffre, outil, compétence,
            entreprise, école, lieu, date ou résultat qui ne soit pas déjà dans le CV. Si une phrase gagnerait à avoir un chiffre
            absent du CV, dis-le dans "weaknesses", sans l’écrire toi-même.
            Tu reçois le CV en JSON (sans nom ni coordonnées), le poste visé et parfois une offre. Les "texts" ont un id :
            tu ne corriges que ceux-là.
            - scores.content : de 0 à 100, la qualité du contenu (clarté, verbes d’action, résultats, fautes).
            - scores.relevance : de 0 à 100, l’adéquation au poste visé ou à l’offre ; null s’il n’y en a pas.
            - strengths : 3 points forts au plus, courts.
            - weaknesses : 8 au plus ; topic parmi summary, experience, education, skills, certifications, projects, languages,
              achievements, relevance ; "why" dit pourquoi cela compte pour le recruteur ; priority parmi high, medium, low.
            - corrections : 12 au plus, une par id ; "suggestion" est le texte entier corrigé, dans la même langue ; "reason" est
              court. N’ajoute pas de compétence demandée par l’offre si le CV ne l’a pas : cite-la dans weaknesses.
            Phrases courtes et simples. Réponds seulement avec ce JSON :
            {"scores":{"content":0,"relevance":null},"strengths":[""],
             "weaknesses":[{"topic":"","text":"","why":"","priority":""}],
             "corrections":[{"id":"t0","suggestion":"","reason":"","priority":""}]}
            """;

    private static final Logger log = LoggerFactory.getLogger(ReviewService.class);

    private final CvService cvs;
    private final ProfileService profiles;
    private final ReviewRepository repo;
    private final AiClient ai;
    private final AccountClient account;
    private final RateLimiter limits;
    private final JsonMapper json;

    ReviewService(CvService cvs, ProfileService profiles, ReviewRepository repo, AiClient ai, AccountClient account,
                  RateLimiter limits, JsonMapper json) {
        this.cvs = cvs;
        this.profiles = profiles;
        this.repo = repo;
        this.ai = ai;
        this.account = account;
        this.limits = limits;
        this.json = json;
    }

    /** The last review of the CV, if any, with whether it is still about the CV as it is now. */
    ObjectNode latest(UUID userId, UUID cvId) {
        CvView cv = cvs.get(userId, cvId);
        return repo.latest(userId, cvId).map(r -> view(r, cv, false)).orElse(null);
    }

    /** Reviews the CV as it is now; the same version and request read the review already made. */
    ObjectNode review(UUID userId, UUID cvId, Request request) {
        CvView cv = cvs.get(userId, cvId);
        String lang = "en".equals(request.lang()) ? "en" : "fr";
        String role = blankToNull(request.targetRole());
        role = role != null ? cut(role, 120) : cv.targetRole();
        String job = blankToNull(request.jobDescription());
        job = job == null ? null : cut(job, MAX_JOB);
        String key = sha256(lang + "\n" + (role == null ? "" : role) + "\n" + (job == null ? "" : job));
        var cached = repo.find(userId, cvId, cv.version(), key);
        if (cached.isPresent() && cached.get().aiOk()) {
            return view(cached.get(), cv, true);
        }
        limits.check("cv-review:" + userId, 15, Duration.ofHours(1));

        ObjectNode tree = CvTree.clean(cv.tree());
        ReviewChecks.Result checks = ReviewChecks.run(tree, lang, role);
        List<ReviewText.Text> texts = ReviewText.texts(tree, lang);
        Invented facts = Invented.of(tree, profiles.doc(userId));

        JsonNode reply = null;
        String aiError = null;
        try {
            AiClient.Result result = ai.chat("cv.review", List.of(
                            new AiClient.Message("system", SYSTEM.formatted("en".equals(lang) ? "anglais" : "français")),
                            new AiClient.Message("user", prompt(tree, texts, lang, role, job, checks))),
                    3500, 0.2, true, account.nameParts(userId));
            reply = result.data();
            if (reply == null || !reply.isObject()) {
                log.warn("Unusable CV review from the AI");
                aiError = AI_DOWN;
                reply = null;
            }
        } catch (ApiException e) {
            log.warn("No CV review from the AI: {} {}", e.status(), e.code());
            aiError = e.status().value() == 429 ? e.getMessage() : AI_DOWN;
        }

        ObjectNode result = build(checks, texts, facts, reply, role, job != null, lang);
        if (aiError != null) {
            result.put("aiError", aiError);
        }
        UUID id = repo.save(userId, cvId, cv.version(), key, lang, role, job == null ? null : cut(job, 200), reply != null, result);
        return view(repo.get(userId, cvId, id).orElseThrow(), cv, false);
    }

    /**
     * Applies the corrections accepted or edited by the candidate: one new version of the CV. Refused
     * ones are only noted. The CV changed since the review, nothing is applied (409).
     */
    Applied apply(UUID userId, UUID cvId, UUID reviewId, int version, List<Edits.Decision> decisions) {
        ReviewRepository.Row review = repo.get(userId, cvId, reviewId).orElseThrow(ApiException::notFound);
        CvView cv = cvs.get(userId, cvId);
        if (cv.version() != review.cvVersion() || version != cv.version()) {
            throw ApiException.conflict("cv_changed", "Le CV a changé depuis la revue. Relancez la revue pour avoir des corrections à jour.");
        }
        ObjectNode tree = CvTree.clean(cv.tree());
        Edits.Outcome done = Edits.apply(tree, review.lang(), review.result().path("corrections"), decisions);
        int applied = done.applied();
        int rejected = done.rejected();
        ObjectNode recorded = done.recorded();
        if (applied == 0) {
            if (rejected > 0) {
                repo.applied(userId, reviewId, recorded);
                return new Applied(cv, 0, rejected, null);
            }
            throw ApiException.badRequest("nothing_to_apply", "Choisissez au moins une correction.");
        }
        UUID before = repo.lastVersion(userId, cvId).orElse(null);
        String note = "Revue : " + applied + (applied == 1 ? " correction appliquée" : " corrections appliquées");
        CvView saved = cvs.save(userId, cvId, tree, version, note);
        repo.applied(userId, reviewId, recorded);
        return new Applied(saved, applied, rejected, before);
    }

    // ---------------------------------------------------------------- the AI's part, checked

    private String prompt(JsonNode tree, List<ReviewText.Text> texts, String lang, String role, String job, ReviewChecks.Result checks) {
        ObjectNode in = Edits.outline(tree, texts, lang);
        in.put("targetRole", role == null ? "" : role);
        if (job != null) {
            in.put("jobOffer", job);
        }
        ArrayNode found = in.putArray("alreadyFoundByTheCode");
        checks.findings().forEach(f -> found.add(f.text()));
        return json.writeValueAsString(in);
    }

    /** The review: the code's checks and findings, the AI's checked opinion and corrections, ranked by priority. */
    ObjectNode build(ReviewChecks.Result checks, List<ReviewText.Text> texts, Invented facts, JsonNode reply, String role,
                     boolean hasJob, String lang) {
        ObjectNode out = json.createObjectNode();
        out.put("lang", lang);
        out.put("targetRole", role);
        out.put("hasJob", hasJob);
        out.put("estimate", ESTIMATE);
        out.put("words", checks.words());
        JsonNode r = reply == null ? json.createObjectNode() : reply;

        ObjectNode scores = out.putObject("scores");
        Integer content = score(r.path("scores").get("content"));
        Integer relevance = role == null && !hasJob ? null : score(r.path("scores").get("relevance"));
        scores.set("content", score(content != null ? content : checks.score("content"), content != null ? "ai" : "code"));
        scores.set("presentation", score(checks.score("presentation"), "code"));
        scores.set("ats", score(checks.score("ats"), "code"));
        if (relevance != null) {
            scores.set("relevance", score(relevance, "ai"));
        } else {
            scores.putNull("relevance");
        }

        ArrayNode strengths = out.putArray("strengths");
        for (JsonNode s : r.path("strengths")) {
            String v = s.asString("").strip();
            if (!v.isEmpty() && strengths.size() < 3 && facts.unknown(v).isEmpty()) {
                strengths.add(cut(v, 200));
            }
        }

        List<ObjectNode> weaknesses = new ArrayList<>();
        for (ReviewChecks.Finding f : checks.findings()) {
            weaknesses.add(json.createObjectNode().put("id", f.id()).put("area", f.area()).put("topic", f.topic())
                    .put("priority", f.priority()).put("text", f.text()).put("why", f.why()).put("by", "code"));
        }
        int n = 0;
        for (JsonNode w : r.path("weaknesses")) {
            String text = w.path("text").asString("").strip();
            String why = w.path("why").asString("").strip();
            String topic = w.path("topic").asString("");
            if (text.isEmpty() || why.isEmpty() || !TOPICS.contains(topic) || n >= 8) {
                continue;
            }
            n++;
            weaknesses.add(json.createObjectNode().put("id", "ai." + n).put("area", "relevance".equals(topic) ? "relevance" : "content")
                    .put("topic", topic).put("priority", priority(w.path("priority").asString(""))).put("text", cut(text, 300))
                    .put("why", cut(why, 300)).put("by", "ai"));
        }
        weaknesses.sort(Comparator.comparingInt(w -> rank(w.path("priority").asString(""))));
        out.putArray("weaknesses").addAll(weaknesses);

        ArrayNode checkList = out.putArray("checks");
        checks.checks().forEach(c -> checkList.addObject().put("id", c.id()).put("area", c.area()).put("label", c.label()).put("ok", c.ok()));

        Map<String, ReviewText.Text> byId = new HashMap<>();
        texts.forEach(t -> byId.put(t.id(), t));
        List<ObjectNode> corrections = new ArrayList<>();
        Set<String> done = new HashSet<>();
        int refused = 0;
        for (JsonNode c : r.path("corrections")) {
            ReviewText.Text t = byId.get(c.path("id").asString(""));
            String suggestion = c.path("suggestion").asString("").strip();
            if (t == null || suggestion.isEmpty() || !done.add(t.id()) || corrections.size() >= MAX_CORRECTIONS
                    || same(suggestion, t.text()) || suggestion.length() > t.max()) {
                continue;
            }
            List<String> unknown = facts.unknown(suggestion);
            if (!unknown.isEmpty()) {
                log.info("Correction refused, new facts: {}", unknown.size());
                refused++;
                continue;
            }
            corrections.add(Edits.of("c" + t.id().substring(1), t, suggestion, cut(c.path("reason").asString("").strip(), 300),
                    priority(c.path("priority").asString(""))));
        }
        corrections.sort(Comparator.comparingInt(c -> rank(c.path("priority").asString(""))));
        out.putArray("corrections").addAll(corrections);
        out.put("refused", refused);
        return out;
    }

    private ObjectNode view(ReviewRepository.Row r, CvView cv, boolean cached) {
        ObjectNode out = (ObjectNode) r.result().deepCopy();
        out.put("id", r.id().toString());
        out.put("cvId", r.cvId().toString());
        out.put("cvVersion", r.cvVersion());
        out.put("current", r.cvVersion() == cv.version());
        out.put("cached", cached);
        out.put("jobExcerpt", r.jobExcerpt());
        out.set("decisions", r.decisions());
        out.put("appliedAt", r.appliedAt() == null ? null : r.appliedAt().toString());
        out.put("createdAt", r.createdAt().toString());
        return out;
    }

    private ObjectNode score(int value, String by) {
        return json.createObjectNode().put("value", value).put("by", by);
    }

    private static Integer score(JsonNode node) {
        return node != null && node.isNumber() && node.asInt() >= 0 && node.asInt() <= 100 ? node.asInt() : null;
    }

    private static String priority(String p) {
        return PRIORITIES.contains(p) ? p : "medium";
    }

    private static int rank(String p) {
        return switch (p) {
            case "high" -> 0;
            case "medium" -> 1;
            default -> 2;
        };
    }

    private static boolean same(String a, String b) {
        return a.replaceAll("\\s+", " ").strip().equalsIgnoreCase(b.replaceAll("\\s+", " ").strip());
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
