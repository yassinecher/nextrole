package tn.nextrole.career.cv.review;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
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
 * « Chat RH » (lot CV-4): the candidate talks with an AI that acts as a demanding recruiter about one
 * CV. Each answer may carry changes in the review's format (original, suggestion, reason) and, for the
 * summary, two or three short versions; every one is checked like the review's corrections and
 * dropped when it brings a fact absent from the CV and the profile. When a fact is missing, the AI
 * asks for it. Accepted changes make one new version of the CV through {@link CvService}. The AI never
 * reads the name or the contact details; it runs outside any transaction.
 */
@Service
class ChatService {

    record Applied(CvView cv, int applied, int rejected, UUID before) {
    }

    /** Length of a message of the candidate, and messages per hour. */
    static final int MAX_TEXT = 1000;
    static final int PER_HOUR = 30;
    /** Messages of the conversation the AI reads again. */
    static final int CONTEXT = 8;
    static final int MAX_EDITS = 12;
    static final int MAX_SUMMARY_WORDS = 90;
    static final int MAX_BOLD = 4;

    private static final Pattern BOLD = Pattern.compile("\\*\\*([^*]+)\\*\\*");

    private static final String SYSTEM = """
            Tu es une recruteuse exigeante en Tunisie. Tu aides le candidat à rendre son CV 100 %% professionnel et net, en %s.
            Règle d’or : rien d’inventé. Une modification change les mots, jamais les faits : aucune compétence, entreprise, école,
            lieu, date, chiffre, résultat ni certification qui ne soit pas déjà dans le CV. Si un fait manque (un résultat chiffré,
            une date, un outil), demande-le au candidat dans "questions" au lieu de l’inventer.
            Tu reçois le CV (sans nom ni coordonnées), le poste visé, les points déjà trouvés par le code, puis la conversation.
            Quand on te demande de tout vérifier, passe chaque détail en revue : résumé, titres, verbe d’action au début de chaque
            ligne, même temps des verbes partout, majuscules, ponctuation (même fin de ligne partout), dates au même format,
            répétitions, longueur des lignes, mots-clés du poste visé déjà prouvés par le CV.
            - message : ta réponse, courte, claire et polie, en phrases simples.
            - edits : les textes à changer, par id des "texts" ; "suggestion" est le texte entier corrigé, "reason" est court.
              12 au plus.
            - summaries : seulement si on parle du résumé ou s’il est faible : 2 ou 3 versions de 3 ou 4 lignes, adaptées au poste
              visé, avec 2 à 4 faits clés du CV en **gras**.
            - questions : 3 au plus, ce que tu dois savoir du candidat pour aller plus loin.
            Réponds seulement avec ce JSON :
            {"message":"","edits":[{"id":"t0","suggestion":"","reason":""}],"summaries":[{"text":"","reason":""}],"questions":[""]}
            """;

    static final String AI_DOWN = "L’IA ne répond pas pour le moment. Réessayez dans quelques minutes.";

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private final CvService cvs;
    private final ProfileService profiles;
    private final ChatRepository repo;
    private final ReviewRepository reviews;
    private final AiClient ai;
    private final AccountClient account;
    private final RateLimiter limits;
    private final JsonMapper json;

    ChatService(CvService cvs, ProfileService profiles, ChatRepository repo, ReviewRepository reviews, AiClient ai,
                AccountClient account, RateLimiter limits, JsonMapper json) {
        this.cvs = cvs;
        this.profiles = profiles;
        this.repo = repo;
        this.reviews = reviews;
        this.ai = ai;
        this.account = account;
        this.limits = limits;
        this.json = json;
    }

    List<ObjectNode> history(UUID userId, UUID cvId) {
        cvs.get(userId, cvId);
        return repo.list(userId, cvId).stream().map(this::view).toList();
    }

    void clear(UUID userId, UUID cvId) {
        cvs.get(userId, cvId);
        repo.clear(userId, cvId);
    }

    /** The candidate's message and the recruiter's answer, both kept. Nothing is kept when the AI does not answer. */
    List<ObjectNode> send(UUID userId, UUID cvId, String text, String language) {
        CvView cv = cvs.get(userId, cvId);
        String said = text == null ? "" : text.strip();
        if (said.isEmpty()) {
            throw ApiException.badRequest("empty_message", "Écrivez votre message.");
        }
        if (said.length() > MAX_TEXT) {
            throw ApiException.badRequest("long_message", "Votre message est trop long (" + MAX_TEXT + " caractères au plus).");
        }
        limits.check("cv-chat:" + userId, PER_HOUR, Duration.ofHours(1));
        String lang = "en".equals(language) ? "en" : "fr";

        ObjectNode tree = CvTree.clean(cv.tree());
        List<ReviewText.Text> texts = ReviewText.texts(tree, lang);
        Invented facts = Invented.of(tree, profiles.doc(userId));
        ReviewChecks.Result checks = ReviewChecks.run(tree, lang, cv.targetRole());

        ObjectNode in = Edits.outline(tree, texts, lang);
        in.put("targetRole", cv.targetRole() == null ? "" : cv.targetRole());
        ArrayNode found = in.putArray("alreadyFoundByTheCode");
        checks.findings().forEach(f -> found.add(f.text()));
        List<AiClient.Message> messages = new ArrayList<>();
        messages.add(new AiClient.Message("system", SYSTEM.formatted("en".equals(lang) ? "anglais" : "français")));
        messages.add(new AiClient.Message("user", "Le CV :\n" + json.writeValueAsString(in)));
        List<ChatRepository.Message> before = repo.list(userId, cvId);
        for (ChatRepository.Message m : before.subList(Math.max(0, before.size() - CONTEXT), before.size())) {
            messages.add(new AiClient.Message(m.role(), m.text()));
        }
        messages.add(new AiClient.Message("user", said));

        JsonNode reply;
        try {
            reply = ai.chat("cv.chat", messages, 3500, 0.3, true, account.nameParts(userId)).data();
        } catch (ApiException e) {
            log.warn("No chat answer from the AI: {} {}", e.status(), e.code());
            throw e.status().value() == 429 ? e : ApiException.unavailable("ai_unavailable", AI_DOWN);
        }
        String answer = reply == null ? "" : reply.path("message").asString("").strip();
        if (reply == null || !reply.isObject() || answer.isEmpty()) {
            log.warn("Unusable chat answer from the AI");
            throw ApiException.unavailable("ai_bad_reply", "L’IA a mal répondu. Reformulez ou réessayez.");
        }
        Checked checked = check(reply, texts, facts, tree, lang);
        UUID mine = repo.add(userId, cvId, "user", said, lang, json.createArrayNode(), json.createArrayNode(), 0, cv.version());
        UUID theirs = repo.add(userId, cvId, "assistant", cut(answer, 3000), lang, checked.edits(), checked.questions(),
                checked.refused(), cv.version());
        return List.of(view(repo.get(userId, cvId, mine).orElseThrow()), view(repo.get(userId, cvId, theirs).orElseThrow()));
    }

    /** The candidate's choices on one answer: the accepted and edited changes make one new version of the CV. */
    Applied apply(UUID userId, UUID cvId, UUID messageId, int version, List<Edits.Decision> decisions) {
        ChatRepository.Message m = repo.get(userId, cvId, messageId).orElseThrow(ApiException::notFound);
        CvView cv = cvs.get(userId, cvId);
        if (version != cv.version()) {
            throw ApiException.conflict("cv_changed", "Le CV a changé ailleurs, peut-être dans un autre onglet. Rechargez la page.");
        }
        ObjectNode tree = CvTree.clean(cv.tree());
        Edits.Outcome done = Edits.apply(tree, m.lang(), m.edits(), decisions);
        if (done.applied() == 0) {
            if (done.rejected() == 0) {
                throw ApiException.badRequest("nothing_to_apply", "Choisissez au moins une modification.");
            }
            repo.decided(userId, messageId, done.recorded());
            return new Applied(cv, 0, done.rejected(), null);
        }
        UUID before = reviews.lastVersion(userId, cvId).orElse(null);
        String note = "Chat RH : " + done.applied() + (done.applied() == 1 ? " modification appliquée" : " modifications appliquées");
        CvView saved = cvs.save(userId, cvId, tree, version, note);
        repo.decided(userId, messageId, done.recorded());
        return new Applied(saved, done.applied(), done.rejected(), before);
    }

    // ---------------------------------------------------------------- the AI's answer, checked

    record Checked(ArrayNode edits, ArrayNode questions, int refused) {
    }

    /** Keeps the changes on known texts that bring no new fact, and at most three summaries with at most four bold facts. */
    Checked check(JsonNode reply, List<ReviewText.Text> texts, Invented facts, JsonNode tree, String lang) {
        Map<String, ReviewText.Text> byId = texts.stream().collect(Collectors.toMap(ReviewText.Text::id, Function.identity()));
        ArrayNode edits = json.createArrayNode();
        Set<String> done = new HashSet<>();
        int refused = 0;
        for (JsonNode e : reply.path("edits")) {
            ReviewText.Text t = byId.get(e.path("id").asString(""));
            String suggestion = e.path("suggestion").asString("").strip();
            if (t == null || "summary".equals(t.kind()) && reply.path("summaries").size() > 0 || suggestion.isEmpty()
                    || !done.add(t.id()) || edits.size() >= MAX_EDITS || same(suggestion, t.text()) || suggestion.length() > t.max()) {
                continue;
            }
            if (!facts.unknown(suggestion).isEmpty()) {
                refused++;
                continue;
            }
            edits.add(Edits.of("e" + t.id().substring(1), t, suggestion, cut(e.path("reason").asString("").strip(), 300), "medium"));
        }
        // The summary: two or three versions, the current summary (maybe empty) as the original
        String current = CvTree.pick(tree.get("summary"), lang).strip();
        ReviewText.Text summary = new ReviewText.Text("summary", "summary", "Résumé", "summary", current);
        int n = 0;
        for (JsonNode s : reply.path("summaries")) {
            String text = s.path("text").asString("").strip();
            if (text.isEmpty() || n >= 3 || same(text, current) || text.length() > summary.max()
                    || ReviewChecks.words(text.replace("*", "")) > MAX_SUMMARY_WORDS || bold(text) > MAX_BOLD) {
                continue;
            }
            if (!facts.unknown(text).isEmpty()) {
                refused++;
                continue;
            }
            n++;
            edits.add(Edits.of("s" + n, summary, text, cut(s.path("reason").asString("").strip(), 300), "high"));
        }
        ArrayNode questions = json.createArrayNode();
        for (JsonNode q : reply.path("questions")) {
            String v = q.asString("").strip();
            if (!v.isEmpty() && questions.size() < 3) {
                questions.add(cut(v, 300));
            }
        }
        if (refused > 0) {
            log.info("Chat changes refused, new facts: {}", refused);
        }
        return new Checked(edits, questions, refused);
    }

    private ObjectNode view(ChatRepository.Message m) {
        ObjectNode o = json.createObjectNode();
        o.put("id", m.id().toString());
        o.put("role", m.role());
        o.put("text", m.text());
        o.put("lang", m.lang());
        o.set("edits", m.edits());
        o.set("questions", m.questions());
        o.set("decisions", m.decisions());
        o.put("refused", m.refused());
        o.put("cvVersion", m.cvVersion());
        o.put("createdAt", m.createdAt().toString());
        return o;
    }

    static int bold(String text) {
        Matcher m = BOLD.matcher(text);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    private static boolean same(String a, String b) {
        return a.replaceAll("\\s+", " ").strip().equalsIgnoreCase(b.replaceAll("\\s+", " ").strip());
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
