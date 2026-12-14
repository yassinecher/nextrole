package tn.nextrole.coach.practice;

import java.text.Normalizer;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.coach.CoachApplication.CoachProperties;
import tn.nextrole.coach.clients.AccountClient;
import tn.nextrole.coach.clients.AiClient;
import tn.nextrole.coach.clients.CareerClient;
import tn.nextrole.coach.practice.PracticeRepository.NewQuestion;
import tn.nextrole.coach.practice.PracticeRepository.QuestionRow;
import tn.nextrole.coach.practice.PracticeRepository.SessionRow;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The practice room. The AI calls run outside any transaction: a slow model never holds a database
 * connection. A candidate without a Pass Coach has a few free sessions a week.
 *
 * <p>A general or offer session starts with its first two questions; each next one is written while the
 * candidate answers ({@link #next}), from the shared context of career (real experiences, skills, target
 * role), the answers already given, the weak points of past sessions and every question already asked:
 * the same question never comes twice. One question is written at a time per session and the database
 * refuses a duplicate, so going back and forth never creates a question or an answer twice.
 */
@Service
public class PracticeService {

    static final List<String> CRITERIA = List.of("answers", "structure", "examples");

    /** The order of the kinds in a session: behavioural, technical, situational and experience-based, mixed. */
    static final List<String> GENERAL_PLAN = List.of("behavioral", "technical", "situational", "project", "motivation",
            "technical", "behavioral", "situational", "weakness", "project", "technical", "strength");
    static final List<String> OFFER_PLAN = List.of("technical", "behavioral", "situational", "project", "motivation",
            "technical", "situational", "behavioral", "strength", "technical", "weakness", "project");
    /** Questions written when the session is created; the others come while the candidate answers. */
    static final int FIRST = 2;

    record SessionView(UUID id, String source, String title, UUID offerId, UUID exerciseId, String language,
                       int thinkSeconds, String mode, String status, JsonNode summary, OffsetDateTime createdAt,
                       OffsetDateTime finishedAt, int planned, List<QuestionView> questions, String style) {
    }

    record QuestionView(UUID id, int position, String kind, String text, String expects, String answer,
                        OffsetDateTime answeredAt, JsonNode feedback, OffsetDateTime feedbackAt, String feedbackError,
                        JsonNode metrics, int takes) {

        static QuestionView of(QuestionRow q, String feedbackError) {
            return new QuestionView(q.id(), q.position(), q.kind(), q.text(), q.expects(), q.answer(), q.answeredAt(),
                    q.feedback(), q.feedbackAt(), feedbackError, q.metrics(), q.takes());
        }
    }

    /**
     * @param freePerWeek the limit of the period (the name stays for the pages that read it)
     * @param period      month: the plan's interviews (ai); week: the former rule, when ai does not answer
     * @param open        sessions started this month and not finished: they keep their place
     */
    record Allowance(PracticeRepository.PassRow pass, int freePerWeek, Integer freeLeft, String period, int open) {
    }

    /** What the candidate asked for (S14, S34, S37). */
    record NewSession(String source, Integer count, String language, Integer thinkSeconds, UUID offerId,
                      List<UUID> questionIds, List<UUID> bankIds, String mode, String focus, String style) {

        NewSession(String source, Integer count, String language, Integer thinkSeconds, UUID offerId, List<UUID> questionIds,
                   List<UUID> bankIds, String mode, String focus) {
            this(source, count, language, thinkSeconds, offerId, questionIds, bankIds, mode, focus, "guided");
        }
    }

    /** done: the answer sounds over; say: a short sentence that picks up what was said (may be empty). */
    record Heard(Boolean done, String say) {
    }

    /** The weak points of past sessions: a short text for the model, and the weakest kind of question. */
    record Weak(String text, String kind, String criterion) {
    }

    /** One question written at a time per session, one feedback at a time per question. */
    private final Map<UUID, CompletableFuture<Void>> running = new ConcurrentHashMap<>();

    private static final Logger log = LoggerFactory.getLogger(PracticeService.class);

    private final PracticeRepository repo;
    private final AiClient ai;
    private final AccountClient account;
    private final CoachProperties properties;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final Rls rls;
    private final CareerClient career;
    private final RateLimiter limits;

    PracticeService(PracticeRepository repo, AiClient ai, AccountClient account, CoachProperties properties,
                    TransactionTemplate tx, JsonMapper json, Rls rls, CareerClient career, RateLimiter limits) {
        this.career = career;
        this.limits = limits;
        this.repo = repo;
        this.ai = ai;
        this.account = account;
        this.properties = properties;
        this.tx = tx;
        this.json = json;
        this.rls = rls;
    }

    /** A question of a coach's exercise. */
    public record ExerciseQuestion(String kind, String text, String expects) {
    }

    /** The session of a coach's exercise: it does not count in the free sessions of the week. */
    public UUID startExerciseSession(UUID candidateId, UUID exerciseId, String title, String language, int thinkSeconds,
                                     boolean video, List<ExerciseQuestion> questions) {
        List<NewQuestion> list = questions.stream().limit(12)
                .map(q -> new NewQuestion(q.kind(), q.text(), q.expects())).toList();
        return repo.createSession(candidateId, "exercise", title, null, exerciseId, language, thinkSeconds,
                video ? "video" : "text", list);
    }

    /** What a coach reads when the candidate shares their progress: figures and feedback, never the answers. */
    public Map<String, Object> sharedProgress(UUID candidateId) {
        return rls.asSystem(() -> progress(candidateId));
    }

    /** The result of an exercise for the coach, under the same share: per question, the score and the feedback. */
    public List<Map<String, Object>> sharedSession(UUID sessionId) {
        return rls.asSystem(() -> repo.questions(sessionId).stream().map(q -> {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("position", q.position());
            line.put("kind", q.kind());
            line.put("text", q.text());
            line.put("answered", q.answeredAt() != null);
            line.put("feedback", withoutAnswers(q.feedback()));
            line.put("score", score(q.feedback()));
            return line;
        }).toList());
    }

    /** The corrected answer says what the candidate said: the coach reads the notes and the advice only. */
    private static JsonNode withoutAnswers(JsonNode feedback) {
        return feedback instanceof ObjectNode f ? f.deepCopy().without(List.of("better", "other")) : feedback;
    }

    private static Double score(JsonNode feedback) {
        if (feedback == null) {
            return null;
        }
        double sum = 0;
        for (String c : CRITERIA) {
            sum += feedback.path(c).path("score").asInt(0);
        }
        return round(sum / CRITERIA.size());
    }

    Allowance allowance(UUID userId) {
        Optional<PracticeRepository.PassRow> pass = repo.activePass(userId);
        int free = properties.freeSessionsPerWeek();
        if (pass.isPresent()) {
            return new Allowance(pass.get(), free, null, "week", 0);
        }
        // The plan's interviews per month (ai): a completed one counts, and one started and not finished keeps its place.
        Optional<AiClient.InterviewQuota> quota = ai.interviewQuota();
        if (quota.isPresent()) {
            AiClient.InterviewQuota q = quota.get();
            if (q.limit() == null) {
                return new Allowance(null, 0, null, "month", 0);
            }
            int open = repo.openSessionsSince(userId, monthStart());
            return new Allowance(null, q.limit(), (int) Math.max(0, q.limit() - q.completed() - open), "month", open);
        }
        // ai does not answer: the former rule, sessions started in 7 days.
        int used = repo.freeSessionsSince(userId, OffsetDateTime.now().minusDays(7));
        return new Allowance(null, free, Math.max(0, free - used), "week", 0);
    }

    private static OffsetDateTime monthStart() {
        return java.time.ZonedDateTime.now(java.time.ZoneId.of("Africa/Tunis")).truncatedTo(java.time.temporal.ChronoUnit.DAYS)
                .withDayOfMonth(1).toOffsetDateTime();
    }

    SessionView create(UUID userId, NewSession request) {
        requireAllowance(userId);
        String language = Prompts.language(request.language());
        int think = request.thinkSeconds() == null ? 0 : request.thinkSeconds();
        String mode = request.mode() == null ? "text" : request.mode();
        String style = "real".equals(request.style()) ? "real" : "guided";
        if ("bank".equals(request.source())) {
            List<NewQuestion> questions = repo.picked(nullToEmpty(request.questionIds()), nullToEmpty(request.bankIds()));
            if (questions.isEmpty()) {
                throw ApiException.badRequest("nothing_picked", "Choisissez au moins une question.");
            }
            List<NewQuestion> picked = questions.stream().limit(12).toList();
            UUID id = tx.execute(status -> {
                UUID created = repo.createSession(userId, "bank", "Mes questions", null, null, language, think, mode, picked);
                repo.setStyle(created, style);
                return created;
            });
            return view(id);
        }
        String title;
        String offerText = null;
        int count;
        switch (request.source()) {
            case "general" -> {
                count = request.count() == null ? 5 : Math.max(1, Math.min(request.count(), 8));
                title = request.focus() == null ? "Entretien général"
                        : "Séance ciblée : " + Prompts.KIND_LABELS.getOrDefault(request.focus(), request.focus()).toLowerCase();
            }
            case "offer" -> {
                if (request.offerId() == null) {
                    throw ApiException.badRequest("no_offer", "Choisissez une offre de vos candidatures.");
                }
                CareerClient.Offer offer = career.offer(request.offerId());
                count = request.count() == null ? 6 : Math.max(1, Math.min(request.count(), 8));
                String where = offer.company() == null || offer.company().isBlank() ? "" : " · " + offer.company();
                offerText = offerText(offer);
                title = cut((Boolean.TRUE.equals(offer.job()) ? "Métier : " : "Offre : ") + offer.title() + where, 200);
            }
            default -> throw ApiException.badRequest("unknown_source", "Type de séance inconnu.");
        }
        Weak weak = weak(userId);
        List<String> plan = plan(request.source(), count, request.focus() != null ? request.focus() : weak.kind(),
                request.focus() != null);
        // In a call the next question comes from the answer just given: only the first one is written now.
        int now = "audio".equals(mode) ? 1 : FIRST;
        // The id is chosen first: the AI's work on the first questions already counts for this session (§8).
        UUID sessionId = UUID.randomUUID();
        String finalOfferText = offerText;
        List<NewQuestion> first = ai.tagged(sessionId, language,
                () -> write(userId, language, finalOfferText, List.of(), weak, plan.subList(0, Math.min(now, count)), false));
        UUID id = tx.execute(status -> {
            UUID created = repo.createSession(sessionId, userId, request.source(), title, request.offerId(), null, language, think,
                    mode, first, count);
            repo.setPlan(created, plan);
            repo.setStyle(created, style);
            return created;
        });
        return view(id);
    }

    /**
     * The kinds of a session's questions, in order: the plan of the source, with the focus (or the weakest
     * kind of past sessions) brought forward to the second question; a focused session asks it twice.
     */
    static List<String> plan(String source, int count, String focus, boolean twice) {
        List<String> plan = new ArrayList<>("offer".equals(source) ? OFFER_PLAN : GENERAL_PLAN);
        if (focus != null && Prompts.KINDS.contains(focus)) {
            plan.remove(focus);
            plan.add(1, focus);
            if (twice && !focus.equals(plan.get(3))) {
                plan.add(3, focus);
            }
        }
        return List.copyOf(plan.subList(0, Math.min(count, plan.size())));
    }

    SessionView view(UUID sessionId) {
        SessionRow s = repo.session(sessionId).orElseThrow(ApiException::notFound);
        List<QuestionView> questions = repo.questions(sessionId).stream().map(q -> hidden(s, QuestionView.of(q, null))).toList();
        return new SessionView(s.id(), s.source(), s.title(), s.offerId(), s.exerciseId(), s.language(), s.thinkSeconds(),
                s.mode(), s.status(), s.summary(), s.createdAt(), s.finishedAt(), Math.max(s.planned(), questions.size()),
                questions, s.style());
    }

    /**
     * A real interview gives no hint while it runs: what the recruiter expects and the feedback stay on the server until
     * the end, then they are in the report.
     */
    private static QuestionView hidden(SessionRow s, QuestionView q) {
        if (!"real".equals(s.style()) || "done".equals(s.status())) {
            return q;
        }
        return new QuestionView(q.id(), q.position(), q.kind(), q.text(), null, q.answer(), q.answeredAt(), null, null,
                q.feedbackError(), q.metrics(), q.takes());
    }

    private QuestionView hidden(UUID sessionId, QuestionView q) {
        return repo.session(sessionId).map(s -> hidden(s, q)).orElse(q);
    }

    /**
     * Writes the next question of the session if it has fewer than planned, from everything said so far.
     * Called while the candidate answers: when they go on, the question is already there. A second call
     * during the writing waits for it instead of writing another one.
     */
    SessionView next(UUID userId, UUID sessionId) {
        SessionRow s = repo.session(sessionId).orElseThrow(ApiException::notFound);
        if (repo.questions(sessionId).size() >= s.planned()) {
            return view(sessionId);
        }
        once(sessionId, () -> {
            List<QuestionRow> questions = repo.questions(sessionId);
            if (questions.size() >= s.planned()) {
                return;
            }
            String kind = kind(s, questions);
            // Two candidates of the kind wanted: the first one never asked goes in.
            List<NewQuestion> written = ai.tagged(sessionId, s.language(),
                    () -> write(userId, s.language(), offerOf(s), exchanges(questions), weak(userId), List.of(kind, kind),
                            "real".equals(s.style())));
            int position = questions.isEmpty() ? 1 : questions.getLast().position() + 1;
            if (!repo.addQuestion(sessionId, userId, position, written.getFirst())) {
                log.debug("Question {} of session {} already there", position, sessionId);
            }
        });
        return view(sessionId);
    }

    /** The question the voice of the call has just asked: it is now the next one of the session. */
    SessionView asked(UUID userId, UUID sessionId, String text) {
        SessionRow s = repo.session(sessionId).orElseThrow(ApiException::notFound);
        List<QuestionRow> questions = repo.questions(sessionId);
        if (questions.size() < s.planned()) {
            int position = questions.isEmpty() ? 1 : questions.getLast().position() + 1;
            repo.addQuestion(sessionId, userId, position, new NewQuestion(kind(s, questions), text, null));
        }
        return view(sessionId);
    }

    /**
     * The voice call with Gemini Live: the recruiter's instructions (who the candidate is, the kinds of questions, what was
     * already said), and where the browser connects. Asked again when the connection is old: the voice then knows it all.
     */
    AiClient.Door call(UUID userId, UUID sessionId) {
        SessionRow s = repo.session(sessionId).orElseThrow(ApiException::notFound);
        List<QuestionRow> questions = repo.questions(sessionId);
        List<String> plan = s.plan().isEmpty() ? plan(s.source(), s.planned(), null, false) : s.plan();
        return ai.tagged(sessionId, s.language(), () -> ai.live(s.language(), Prompts.callSystem(career.context(s.language()), offerOf(s),
                repo.askedTexts(userId, 30), exchanges(questions), weak(userId).text(), plan, s.language()), account.nameParts(userId)));
    }

    /** The kind of the next question, from the plan of the session. */
    private static String kind(SessionRow s, List<QuestionRow> questions) {
        List<String> plan = s.plan().isEmpty() ? plan(s.source(), s.planned(), null, false) : s.plan();
        return questions.size() < plan.size() ? plan.get(questions.size()) : "behavioral";
    }

    private static List<Prompts.Exchange> exchanges(List<QuestionRow> questions) {
        return questions.stream().map(q -> new Prompts.Exchange(q.kind(), q.text(), q.answer(), score(q.feedback()))).toList();
    }

    private String offerOf(SessionRow s) {
        if (s.offerId() == null) {
            return null;
        }
        try {
            return offerText(career.offer(s.offerId()));
        } catch (ApiException e) {
            log.info("The offer of session {} is gone: {}", s.id(), e.code());
            return null;
        }
    }

    /** Saves the answer; with {@code wait}, also asks for the feedback. The answer stays even when the AI does not answer. */
    QuestionView answer(UUID userId, UUID sessionId, UUID questionId, String answer, JsonNode metrics, boolean wait, boolean more) {
        repo.session(sessionId).orElseThrow(ApiException::notFound);
        repo.question(sessionId, questionId).orElseThrow(ApiException::notFound);
        repo.saveAnswer(questionId, answer.strip(), Spoken.clean(metrics, json), more);
        return wait ? feedback(userId, sessionId, questionId, true)
                : hidden(sessionId, QuestionView.of(repo.question(sessionId, questionId).orElseThrow(), null));
    }

    /**
     * The voice call, at a pause of the candidate: does the answer sound over, and what did the recruiter
     * understand? Nothing is kept. Without an answer of the AI, the call goes on with its own rules.
     */
    Heard listen(UUID userId, UUID sessionId, UUID questionId, String text) {
        limits.check("listen:" + userId, 300, Duration.ofHours(1));
        SessionRow s = repo.session(sessionId).orElseThrow(ApiException::notFound);
        QuestionRow q = repo.question(sessionId, questionId).orElseThrow(ApiException::notFound);
        JsonNode data = ai.tagged(sessionId, s.language(), () -> ai.chat("practice.listen", List.of(
                        new AiClient.Message("system", Prompts.listenSystem(s.language(), q.position())),
                        new AiClient.Message("user", Prompts.listenUser(q.text(), text))),
                140, 0.3, true, account.nameParts(userId))).data();
        if (data == null || !data.path("done").isBoolean()) {
            return new Heard(null, "");
        }
        String say = data.path("say").asString("").strip();
        // Only a short sentence is said: a question here would start another subject.
        boolean fits = say.length() <= 160 && !say.contains("?") && !say.contains("؟") && !say.contains("[");
        return new Heard(data.path("done").asBoolean(), fits ? say : "");
    }

    /**
     * The feedback on the current answer. Without {@code again}, a feedback already there is returned as
     * it is (a second click or a second tab do not ask the AI twice). A feedback written for an answer
     * that changed meanwhile is not kept.
     */
    QuestionView feedback(UUID userId, UUID sessionId, UUID questionId, boolean again) {
        QuestionRow q = repo.question(sessionId, questionId).orElseThrow(ApiException::notFound);
        String language = repo.session(sessionId).map(SessionRow::language).orElse("fr");
        if (q.answer() == null || q.answer().isBlank()) {
            throw ApiException.badRequest("no_answer", "Répondez d’abord à la question.");
        }
        if (q.feedback() != null && !again) {
            return hidden(sessionId, QuestionView.of(q, null));
        }
        try {
            String[] error = {null};
            once(questionId, () -> {
                try {
                    if (!repo.saveFeedback(questionId, q.answeredAt(), read(userId, q, language))) {
                        log.debug("Answer {} changed while the AI read it", questionId);
                    }
                } catch (IllegalArgumentException e) {
                    log.warn("Unusable feedback from the AI: {}", e.getMessage());
                    error[0] = "L’avis n’a pas pu être fait. Redemandez l’avis dans un instant.";
                }
            });
            return hidden(sessionId, QuestionView.of(repo.question(sessionId, questionId).orElseThrow(), error[0]));
        } catch (ApiException e) {
            if (e.status() == HttpStatus.TOO_MANY_REQUESTS || e.status().is5xxServerError()) {
                return QuestionView.of(q, e.getMessage());
            }
            throw e;
        } catch (IllegalArgumentException e) {
            log.warn("Unusable feedback from the AI: {}", e.getMessage());
            return QuestionView.of(q, "L’avis n’a pas pu être fait. Redemandez l’avis dans un instant.");
        }
    }

    /** The AI reads an answer. A reply of another shape, or with a story the candidate never told, is asked once more. */
    private JsonNode read(UUID userId, QuestionRow q, String language) {
        List<AiClient.Message> messages = List.of(
                new AiClient.Message("system", Prompts.feedbackSystem(language, q.kind())),
                new AiClient.Message("user", Prompts.feedbackUser(q.kind(), q.text(), q.expects(), q.answer(),
                        q.metrics() != null, career.context(language))));
        JsonNode best = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                JsonNode next = normalizeFeedback(ai.tagged(q.sessionId(), language, () -> ai.chat("practice.feedback", messages, 1800,
                        0.2, true, Prompts.FEEDBACK_SHAPE, account.nameParts(userId))).data());
                if (Prompts.honest(next, q.kind())) {
                    return next;
                }
                if (best == null || next.size() > best.size()) {
                    best = next;
                }
            } catch (ApiException | IllegalArgumentException e) {
                if (best == null && (attempt == 2 || e instanceof ApiException)) {
                    throw e;
                }
            }
        }
        return best;
    }

    QuestionView clearAnswer(UUID sessionId, UUID questionId) {
        repo.question(sessionId, questionId).orElseThrow(ApiException::notFound);
        repo.clearAnswer(questionId);
        return QuestionView.of(repo.question(sessionId, questionId).orElseThrow(), null);
    }

    /** The session's figures: answers with feedback, mean of each criterion. */
    SessionView finish(UUID sessionId) {
        return finish(null, sessionId);
    }

    /**
     * The session's figures: answers with feedback, mean of each criterion; then the detailed report, written by the AI in
     * the interview's language. A real interview first gets the feedback of every answer it does not have yet. Without the
     * AI, the figures are there and the report is not.
     */
    SessionView finish(UUID userId, UUID sessionId) {
        SessionRow session = repo.session(sessionId).orElseThrow(ApiException::notFound);
        if (session.exerciseId() != null) {
            repo.exerciseDone(session.exerciseId());
        }
        if (userId != null && "real".equals(session.style())) {
            for (QuestionRow q : repo.questions(sessionId)) {
                if (q.answer() != null && !q.answer().isBlank() && q.feedback() == null) {
                    try {
                        feedback(userId, sessionId, q.id(), false);
                    } catch (ApiException e) {
                        log.info("No feedback for question {} at the end: {}", q.id(), e.code());
                    }
                }
            }
        }
        List<QuestionRow> questions = repo.questions(sessionId);
        ObjectNode summary = json.createObjectNode();
        summary.put("total", questions.size());
        summary.put("answered", questions.stream().filter(q -> q.answeredAt() != null).count());
        ObjectNode scores = summary.putObject("scores");
        double overall = 0;
        int withFeedback = 0;
        for (String criterion : CRITERIA) {
            double sum = 0;
            int n = 0;
            for (QuestionRow q : questions) {
                if (q.feedback() != null && q.feedback().path(criterion).has("score")) {
                    sum += q.feedback().path(criterion).path("score").asInt();
                    n++;
                }
            }
            if (n > 0) {
                scores.put(criterion, round(sum / n));
                overall += sum / n;
                withFeedback = n;
            }
        }
        if (withFeedback > 0) {
            summary.put("score", round(overall / CRITERIA.size()));
        }
        JsonNode spoken = Spoken.summary(questions.stream().map(QuestionRow::metrics).toList(), json);
        if (spoken != null) {
            summary.set("spoken", spoken);
        }
        summary.put("style", session.style());
        // The report once every answer has its feedback; kept while they stay the same (the report page counts again).
        long answers = questions.stream().filter(q -> q.answer() != null && !q.answer().isBlank()).count();
        long read = questions.stream().filter(q -> q.answer() != null && !q.answer().isBlank() && q.feedback() != null).count();
        JsonNode before = session.summary() == null ? null : session.summary().get("report");
        if (before != null && session.summary().path("reportFor").asLong(-1) == read) {
            summary.set("report", before);
            summary.put("reportFor", read);
        } else if (userId != null && answers > 0 && read == answers) {
            JsonNode report = report(userId, session, questions);
            if (report != null) {
                summary.set("report", report);
                summary.put("reportFor", read);
            }
        }
        repo.finish(sessionId, summary);
        return view(sessionId);
    }

    static final java.util.Set<String> REPORT_LISTS = java.util.Set.of("strengths", "improve", "next");

    /** The detailed report: verdict, strengths, what to work on, what the recruiter expected, the next trainings. */
    private JsonNode report(UUID userId, SessionRow s, List<QuestionRow> questions) {
        try {
            JsonNode data = ai.tagged(s.id(), s.language(), () -> ai.chat("practice.report", List.of(
                    new AiClient.Message("system", Prompts.reportSystem(s.language())),
                    new AiClient.Message("user", Prompts.reportUser(exchanges(questions)))), 1200, 0.3, true,
                    account.nameParts(userId))).data();
            if (data == null || data.path("verdict").asString("").isBlank()) {
                return null;
            }
            ObjectNode out = json.createObjectNode();
            out.put("verdict", cut(data.path("verdict").asString("").strip(), 800));
            out.put("recruiter", cut(data.path("recruiter").asString("").strip(), 600));
            for (String list : REPORT_LISTS) {
                ArrayNode items = out.putArray(list);
                data.path(list).valueStream().map(v -> v.asString("").strip()).filter(v -> !v.isEmpty()).limit(4)
                        .forEach(v -> items.add(cut(v, 300)));
            }
            return out;
        } catch (ApiException | IllegalArgumentException e) {
            log.info("No report for session {}: {}", s.id(), e.getMessage());
            return null;
        }
    }

    /** The same questions again, in a new session. */
    SessionView retry(UUID userId, UUID sessionId) {
        SessionRow s = repo.session(sessionId).orElseThrow(ApiException::notFound);
        if (!"exercise".equals(s.source())) {
            requireAllowance(userId);
        }
        List<NewQuestion> questions = repo.questions(sessionId).stream()
                .map(q -> new NewQuestion(q.kind(), q.text(), q.expects())).toList();
        UUID id = tx.execute(status -> {
            UUID created = repo.createSession(userId, s.source(), s.title(), s.offerId(), s.exerciseId(), s.language(),
                    s.thinkSeconds(), s.mode(), questions);
            repo.setStyle(created, s.style());
            return created;
        });
        return view(id);
    }

    /** Écrit, audio or vidéo, at any time; a coach's exercise that asks for the video stays in video. */
    SessionView setMode(UUID sessionId, String mode) {
        SessionRow s = repo.session(sessionId).orElseThrow(ApiException::notFound);
        if (s.exerciseId() != null && "video".equals(s.mode()) && !"video".equals(mode)) {
            throw ApiException.conflict("video_required", "Votre coach demande cet exercice en vidéo.");
        }
        repo.setMode(sessionId, mode);
        return view(sessionId);
    }

    void delete(UUID sessionId) {
        if (!repo.deleteSession(sessionId)) {
            throw ApiException.notFound();
        }
    }

    /** Progress (S36): the trend by session, the three criteria, each kind of question, the advice that comes back. */
    Map<String, Object> progress(UUID userId) {
        List<PracticeRepository.Answered> answered = repo.answered(userId);
        Map<String, double[]> criteria = new LinkedHashMap<>();
        CRITERIA.forEach(c -> criteria.put(c, new double[2]));
        Map<String, Map<String, double[]>> byKind = new LinkedHashMap<>();
        List<String> advice = new ArrayList<>();
        for (PracticeRepository.Answered a : answered) {
            Map<String, double[]> kind = byKind.computeIfAbsent(a.kind(), k -> {
                Map<String, double[]> m = new LinkedHashMap<>();
                CRITERIA.forEach(c -> m.put(c, new double[2]));
                return m;
            });
            for (String c : CRITERIA) {
                int score = a.feedback().path(c).path("score").asInt(0);
                if (score > 0) {
                    criteria.get(c)[0] += score;
                    criteria.get(c)[1]++;
                    kind.get(c)[0] += score;
                    kind.get(c)[1]++;
                }
            }
            a.feedback().path("improve").forEach(i -> advice.add(i.asString("")));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("answers", answered.size());
        Map<String, Double> criteriaMeans = new LinkedHashMap<>();
        criteria.forEach((c, v) -> criteriaMeans.put(c, v[1] == 0 ? null : round(v[0] / v[1])));
        result.put("criteria", criteriaMeans);
        List<Map<String, Object>> kinds = new ArrayList<>();
        byKind.forEach((kind, values) -> {
            String weakest = null;
            double weakestMean = Double.MAX_VALUE;
            double total = 0;
            int parts = 0;
            for (String c : CRITERIA) {
                double[] v = values.get(c);
                if (v[1] > 0) {
                    double mean = v[0] / v[1];
                    total += mean;
                    parts++;
                    if (mean < weakestMean) {
                        weakestMean = mean;
                        weakest = c;
                    }
                }
            }
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("kind", kind);
            line.put("answers", (int) values.get("answers")[1]);
            line.put("score", parts == 0 ? null : round(total / parts));
            line.put("weakest", weakest);
            kinds.add(line);
        });
        kinds.sort((x, y) -> Double.compare(score(y), score(x)));
        result.put("kinds", kinds);
        LinkedHashSet<String> recent = new LinkedHashSet<>();
        for (int i = advice.size() - 1; i >= 0 && recent.size() < 5; i--) {
            if (!advice.get(i).isBlank()) {
                recent.add(advice.get(i));
            }
        }
        result.put("advice", List.copyOf(recent));
        // The way travelled: the first five answers against the last five; then what to work on next.
        List<Double> scores = answered.stream().map(a -> score(a.feedback())).filter(java.util.Objects::nonNull).toList();
        if (!scores.isEmpty()) {
            List<Double> last = scores.subList(Math.max(0, scores.size() - 5), scores.size());
            result.put("recent", round(last.stream().mapToDouble(Double::doubleValue).average().orElse(0)));
            result.put("first", scores.size() < 6 ? null
                    : round(scores.subList(0, 5).stream().mapToDouble(Double::doubleValue).average().orElse(0)));
        }
        Weak weak = weak(userId);
        result.put("focus", weak.kind());
        result.put("weakest", weak.criterion());
        // The last 10 spoken answers against the 10 before: is the pace steadier, are there fewer « euh »?
        List<JsonNode> spoken = repo.spoken(userId, 20);
        if (!spoken.isEmpty()) {
            Map<String, Object> voice = new LinkedHashMap<>();
            voice.put("recent", Spoken.summary(spoken.subList(0, Math.min(10, spoken.size())), json));
            voice.put("before", spoken.size() > 10 ? Spoken.summary(spoken.subList(10, spoken.size()), json) : null);
            result.put("spoken", voice);
        }
        result.put("sessions", repo.sessions(userId));
        return result;
    }

    List<PracticeRepository.SessionItem> progressSessions(UUID userId) {
        return repo.sessions(userId);
    }

    Map<String, Object> bank(UUID userId) {
        return Map.of("asked", repo.askedQuestions(userId), "mine", repo.bank(userId));
    }

    UUID addToBank(UUID userId, String kind, String text, String expects) {
        try {
            return repo.addToBank(userId, kind, text.strip(), expects == null || expects.isBlank() ? null : expects.strip());
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw ApiException.conflict("already_there", "Cette question est déjà dans votre banque.");
        }
    }

    void deleteFromBank(UUID id) {
        if (!repo.deleteFromBank(id)) {
            throw ApiException.notFound();
        }
    }

    private void requireAllowance(UUID userId) {
        Allowance allowance = allowance(userId);
        if (allowance.freeLeft() != null && allowance.freeLeft() <= 0) {
            if ("month".equals(allowance.period())) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "quota_reached", allowance.open() > 0
                        ? "Terminez ou supprimez la séance déjà commencée : votre forfait permet " + allowance.freePerWeek()
                        + " entretiens par mois."
                        : "Vous avez fait vos " + allowance.freePerWeek() + " entretiens du mois. Ils reviennent le 1er du mois.");
            }
            throw new ApiException(HttpStatus.PAYMENT_REQUIRED, "pass_required",
                    "Vous avez fait vos " + allowance.freePerWeek() + " séances de la semaine. "
                            + "Revenez dans quelques jours pour une nouvelle séance.");
        }
    }

    /**
     * Questions from the AI for the given kinds, from the candidate's context: a bad item is dropped, and
     * so is a question the candidate was already asked (same words, case, accents and punctuation aside).
     * A reply without any question is asked once more; when the AI only finds questions already asked (a candidate
     * who trained a lot), one of them comes back rather than an error. Nothing at all is an error.
     */
    List<NewQuestion> write(UUID userId, String language, String offerText, List<Prompts.Exchange> exchanges, Weak weak,
                            List<String> kinds) {
        return write(userId, language, offerText, exchanges, weak, kinds, false);
    }

    List<NewQuestion> write(UUID userId, String language, String offerText, List<Prompts.Exchange> exchanges, Weak weak,
                            List<String> kinds, boolean real) {
        List<String> asked = repo.askedTexts(userId, 300);
        String context = career.context(language);
        List<AiClient.Message> messages = List.of(
                new AiClient.Message("system", Prompts.questionsSystem(kinds.size(), language)),
                new AiClient.Message("user", Prompts.questionsUser(context, offerText, asked, exchanges, weak.text(), kinds, language, real)));
        List<NewQuestion> proposed = List.of();
        for (int attempt = 0; attempt < 2 && proposed.isEmpty(); attempt++) {
            AiClient.Result result = ai.chat("practice.questions", messages, 250 * kinds.size() + 300, attempt == 0 ? 0.7 : 0.9, true,
                    account.nameParts(userId));
            proposed = readQuestions(result.data(), kinds.size() + 2);
        }
        Set<String> seen = new HashSet<>();
        asked.forEach(a -> seen.add(same(a)));
        List<NewQuestion> fresh = proposed.stream().filter(q -> seen.add(same(q.text()))).toList();
        List<NewQuestion> questions = new ArrayList<>();
        for (NewQuestion q : fresh.isEmpty() ? proposed : fresh) {
            if (questions.size() < kinds.size()) {
                String kind = Prompts.KINDS.contains(q.kind()) ? q.kind() : kinds.get(Math.min(questions.size(), kinds.size() - 1));
                questions.add(new NewQuestion(kind, q.text(), q.expects()));
            }
        }
        if (questions.isEmpty()) {
            throw ApiException.unavailable("ai_bad_reply", "L’IA n’a pas proposé de nouvelle question. Réessayez dans un instant.");
        }
        return questions;
    }

    /** The text that tells two questions apart: no case, no accents, no punctuation. */
    static String same(String text) {
        String plain = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return plain.toLowerCase().replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }

    /**
     * The weak points of the last 30 answers with feedback: the criteria under 3.5 out of 5, the weakest
     * kind of question (two answers at least) and the last advice. Nothing before two answers.
     */
    Weak weak(UUID userId) {
        List<PracticeRepository.Answered> all = repo.answered(userId);
        List<PracticeRepository.Answered> recent = all.subList(Math.max(0, all.size() - 30), all.size());
        if (recent.size() < 2) {
            return new Weak("", null, null);
        }
        List<String> lines = new ArrayList<>();
        String weakestCriterion = null;
        double weakestMean = 3.5;
        for (String c : CRITERIA) {
            double mean = recent.stream().mapToInt(a -> a.feedback().path(c).path("score").asInt(0)).filter(v -> v > 0)
                    .average().orElse(5);
            if (mean < 3.5) {
                lines.add("- " + CRITERION_LABELS.get(c) + " : " + round(mean) + "/5");
            }
            if (mean < weakestMean) {
                weakestMean = mean;
                weakestCriterion = c;
            }
        }
        Map<String, double[]> kinds = new LinkedHashMap<>();
        for (PracticeRepository.Answered a : recent) {
            Double s = score(a.feedback());
            if (s != null) {
                double[] v = kinds.computeIfAbsent(a.kind(), k -> new double[2]);
                v[0] += s;
                v[1]++;
            }
        }
        String weakKind = null;
        double weakKindMean = 3.5;
        for (Map.Entry<String, double[]> e : kinds.entrySet()) {
            double mean = e.getValue()[0] / e.getValue()[1];
            if (e.getValue()[1] >= 2 && mean < weakKindMean) {
                weakKindMean = mean;
                weakKind = e.getKey();
            }
        }
        if (weakKind != null) {
            lines.add("- Questions « " + Prompts.KIND_LABELS.getOrDefault(weakKind, weakKind).toLowerCase() + " » : "
                    + round(weakKindMean) + "/5");
        }
        LinkedHashSet<String> advice = new LinkedHashSet<>();
        for (int i = recent.size() - 1; i >= 0 && advice.size() < 3; i--) {
            recent.get(i).feedback().path("improve").forEach(x -> {
                if (advice.size() < 3 && !x.asString("").isBlank()) {
                    advice.add(cut(x.asString(""), 160));
                }
            });
        }
        advice.forEach(a -> lines.add("- Conseil déjà donné : " + a));
        return new Weak(String.join("\n", lines), weakKind, weakestCriterion);
    }

    static final Map<String, String> CRITERION_LABELS = Map.of("answers", "Répondre à la question",
            "structure", "Structure (situation, action, résultat)", "examples", "Exemples concrets et chiffres");

    private static String offerText(CareerClient.Offer offer) {
        String where = offer.company() == null || offer.company().isBlank() ? "" : " · " + offer.company();
        return "Poste : " + offer.title() + where + "\n" + cut(offer.text() == null ? "" : offer.text(), 3000);
    }

    /**
     * Runs {@code work} once per key at a time: a call that arrives during the work waits for it (at most
     * the AI's timeout) instead of doing it again. The first caller gets the work's errors.
     */
    private void once(UUID key, Runnable work) {
        CompletableFuture<Void> mine = new CompletableFuture<>();
        CompletableFuture<Void> other = running.putIfAbsent(key, mine);
        if (other != null) {
            try {
                other.get(properties.aiTimeout().toSeconds() + 5, TimeUnit.SECONDS);
            } catch (Exception e) {
                log.debug("The other call on {} ended badly: {}", key, e.getMessage());
            }
            return;
        }
        try {
            work.run();
            mine.complete(null);
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            running.remove(key, mine);
        }
    }

    static List<NewQuestion> readQuestions(JsonNode data, int count) {
        JsonNode list = data == null ? null : (data.isArray() ? data : data.path("questions"));
        List<NewQuestion> questions = new ArrayList<>();
        if (list == null || !list.isArray()) {
            return questions;
        }
        for (JsonNode item : list) {
            String kind = item.path("kind").asString("").strip().toLowerCase();
            // The quick model often writes « Que avez-vous… » (seen 2026-12-05).
            String text = item.path("text").asString("").strip()
                    .replaceAll("\\b([Qq])ue (?=[aeéêiou]\\p{L}*-(?:vous|t-|il|elle))", "$1u’");
            String expects = item.path("expects").asString("").strip();
            if (text.length() < 5 || text.length() > 600) {
                continue;
            }
            questions.add(new NewQuestion(Prompts.KINDS.contains(kind) ? kind : "", text,
                    expects.isEmpty() ? null : cut(expects, 600)));
            if (questions.size() == count) {
                break;
            }
        }
        return questions;
    }

    /** Keeps the expected shape only; a missing note makes the reply unusable. */
    JsonNode normalizeFeedback(JsonNode data) {
        if (data == null || !data.isObject()) {
            throw new IllegalArgumentException("not an object");
        }
        ObjectNode out = json.createObjectNode();
        for (String criterion : CRITERIA) {
            JsonNode c = data.path(criterion);
            int score = c.path("score").asInt(0);
            if (score < 1 || score > 5) {
                throw new IllegalArgumentException("score of " + criterion + " out of range");
            }
            out.putObject(criterion).put("score", score).put("comment", cut(c.path("comment").asString("").strip(), 300));
        }
        String verdict = data.path("verdict").asString("").strip();
        if (!verdict.isEmpty()) {
            out.put("verdict", cut(verdict, 300));
        }
        for (String list : List.of("strengths", "improve")) {
            ArrayNode items = out.putArray(list);
            int max = "improve".equals(list) ? 3 : 2;
            for (JsonNode item : data.path(list)) {
                String text = item.asString("").strip();
                if (!text.isEmpty() && items.size() < max) {
                    items.add(cut(text, 300));
                }
            }
        }
        for (String answer : List.of("better", "other")) {
            String text = data.path(answer).asString("").strip();
            if (!text.isEmpty()) {
                out.put(answer, cut(text, 1500));
            }
        }
        return out;
    }

    private static double score(Map<String, Object> line) {
        Object s = line.get("score");
        return s == null ? -1 : (Double) s;
    }

    private static double round(double v) {
        return Math.round(v * 10) / 10.0;
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}
