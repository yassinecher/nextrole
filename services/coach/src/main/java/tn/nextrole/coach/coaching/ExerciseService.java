package tn.nextrole.coach.coaching;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.coach.clients.AccountClient;
import tn.nextrole.coach.clients.AiClient;
import tn.nextrole.coach.coaching.CoachingRepository.BookingRow;
import tn.nextrole.coach.coaching.CoachingRepository.ExerciseInput;
import tn.nextrole.coach.coaching.CoachingRepository.ExerciseRow;
import tn.nextrole.coach.coaching.CoachingRepository.ShareRow;
import tn.nextrole.coach.practice.PracticeService;
import tn.nextrole.coach.practice.PracticeService.ExerciseQuestion;
import tn.nextrole.coach.practice.Prompts;
import tn.nextrole.platform.events.Outbox;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The exercises a coach prepares for one client (S59): the AI proposes real interview questions from
 * the coach's notes and the client's shared weak points, the coach corrects them, then sends the
 * exercise to the client's practice room. Also the AI draft of a session report (S55).
 */
@Service
public class ExerciseService {

    public record ExerciseView(UUID id, UUID coachId, String coachName, UUID candidateId, String candidateName,
                               String title, String instructions, String companyNotes, String language,
                               int thinkSeconds, JsonNode questions, boolean requiresVideo, LocalDate dueOn,
                               String status, OffsetDateTime sentAt, UUID sessionId, OffsetDateTime updatedAt,
                               int questionCount) {
    }

    static final Set<String> ORIGINS = Set.of("notes", "weakness", "general", "bank", "own");

    private static final Logger log = LoggerFactory.getLogger(ExerciseService.class);

    private final CoachingRepository repo;
    private final AccountClient account;
    private final AiClient ai;
    private final PracticeService practice;
    private final ClientService clients;
    private final Outbox outbox;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    ExerciseService(CoachingRepository repo, AccountClient account, AiClient ai, PracticeService practice,
                    ClientService clients, Outbox outbox, TransactionTemplate tx, JsonMapper json) {
        this.repo = repo;
        this.account = account;
        this.ai = ai;
        this.practice = practice;
        this.clients = clients;
        this.outbox = outbox;
        this.tx = tx;
        this.json = json;
    }

    static Map<String, Object> summary(ExerciseRow e) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("id", e.id());
        s.put("title", e.title());
        s.put("status", e.status());
        s.put("sentAt", e.sentAt());
        s.put("dueOn", e.dueOn());
        s.put("questionCount", e.questions() == null ? 0 : e.questions().size());
        s.put("sessionId", e.sessionId());
        s.put("updatedAt", e.updatedAt());
        return s;
    }

    // ---------------------------------------------------------------- the coach

    public ExerciseView create(UUID coach, UUID candidate, String title) {
        clients.requireClient(coach, candidate);
        String t = title == null || title.isBlank() ? "Exercice d’entretien" : title.strip();
        UUID id = repo.createExercise(coach, candidate, t);
        return coachView(repo.exercise(id).orElseThrow());
    }

    public List<ExerciseView> ofCoach(UUID coach) {
        List<ExerciseRow> rows = repo.exercisesOfCoach(coach);
        Map<UUID, String> names = account.namesOrUnknown(rows.stream().map(ExerciseRow::candidateId).distinct().toList());
        return rows.stream().map(e -> view(e, null, names.get(e.candidateId()), true)).toList();
    }

    /** The exercise, its sources (what the client shares) and, under the same share, the result. */
    public Map<String, Object> forCoach(UUID coach, UUID id) {
        ExerciseRow e = own(coach, id);
        ShareRow share = repo.share(coach, e.candidateId());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("exercise", coachView(e));
        result.put("shares", share);
        Map<String, Object> progress = share.progress() ? practice.sharedProgress(e.candidateId()) : null;
        result.put("weaknesses", progress == null ? null : weaknesses(progress));
        result.put("result", share.progress() && e.sessionId() != null ? practice.sharedSession(e.sessionId()) : null);
        return result;
    }

    public ExerciseView update(UUID coach, UUID id, ExerciseInput in) {
        ExerciseRow e = own(coach, id);
        if (!"draft".equals(e.status())) {
            throw ApiException.conflict("already_sent", "Cet exercice est déjà envoyé : il ne change plus.");
        }
        ExerciseInput clean = new ExerciseInput(in.title().strip(), CoachDirectory.blankToNull(in.instructions()),
                CoachDirectory.blankToNull(in.companyNotes()), tn.nextrole.coach.practice.Prompts.language(in.language()),
                in.thinkSeconds(), questions(in.questions()), in.requiresVideo(), in.dueOn());
        repo.updateExercise(id, clean);
        return coachView(repo.exercise(id).orElseThrow());
    }

    /** Questions from the AI; nothing is saved until the coach keeps them. */
    public List<JsonNode> suggest(UUID coach, UUID id, List<String> kinds, int count, String language,
                                  String companyNotes, String instructions) {
        ExerciseRow e = own(coach, id);
        List<String> types = kinds == null || kinds.isEmpty() ? List.of("technical", "behavioral", "motivation")
                : kinds.stream().filter(Prompts.KINDS::contains).distinct().toList();
        if (types.isEmpty()) {
            throw ApiException.badRequest("unknown_kind", "Choisissez au moins un type de question.");
        }
        ShareRow share = repo.share(coach, e.candidateId());
        String weak = share.progress() ? weaknesses(practice.sharedProgress(e.candidateId())) : null;
        List<String> redact = new ArrayList<>(account.nameParts(e.candidateId()));
        redact.addAll(account.nameParts(coach));
        int n = Math.max(1, Math.min(count, 8));
        AiClient.Result result = ai.chat("exercise.questions", List.of(
                        new AiClient.Message("system", CoachPrompts.exerciseSystem(n, language, types)),
                        new AiClient.Message("user", CoachPrompts.exerciseUser(
                                companyNotes != null ? companyNotes : e.companyNotes(),
                                instructions != null ? instructions : e.instructions(), weak, language))),
                1800, 0.6, true, redact);
        JsonNode list = result.data() == null ? null : (result.data().isArray() ? result.data() : result.data().path("questions"));
        List<JsonNode> out = new ArrayList<>();
        if (list != null && list.isArray()) {
            for (JsonNode item : list) {
                String text = item.path("text").asString("").strip();
                if (text.length() < 5 || text.length() > 600) {
                    continue;
                }
                String kind = item.path("kind").asString("").strip().toLowerCase();
                String origin = item.path("origin").asString("general").strip().toLowerCase();
                ObjectNode q = json.createObjectNode();
                q.put("kind", Prompts.KINDS.contains(kind) ? kind : types.getFirst());
                q.put("text", text);
                String expects = item.path("expects").asString("").strip();
                q.put("expects", expects.isEmpty() ? null : cut(expects, 600));
                q.put("origin", Set.of("notes", "weakness", "general").contains(origin) ? origin : "general");
                out.add(q);
                if (out.size() == n) {
                    break;
                }
            }
        }
        if (out.isEmpty()) {
            log.warn("No usable exercise question from the AI");
            throw ApiException.unavailable("ai_bad_reply", "L’IA n’a pas proposé de questions. Réessayez dans un instant.");
        }
        return out;
    }

    public ExerciseView send(UUID coach, UUID id) {
        ExerciseRow e = own(coach, id);
        if (e.questions() == null || e.questions().isEmpty()) {
            throw ApiException.badRequest("no_questions", "Ajoutez au moins une question avant d’envoyer.");
        }
        tx.executeWithoutResult(status -> {
            if (repo.sendExercise(id) == 0) {
                throw ApiException.conflict("already_sent", "Cet exercice est déjà envoyé.");
            }
            repo.send(coach, e.candidateId(), coach, "Je vous ai envoyé un exercice : « " + e.title()
                    + " ». Il vous attend dans votre salle d’entraînement.");
            outbox.audit("coach.exercise_sent", "exercise", id, Map.of("questions", e.questions().size(),
                    "requiresVideo", e.requiresVideo()));
        });
        return coachView(repo.exercise(id).orElseThrow());
    }

    public void delete(UUID coach, UUID id) {
        if (repo.deleteExercise(coach, id) == 0) {
            throw ApiException.conflict("not_deletable", "Un exercice commencé reste dans la salle d’entraînement du client.");
        }
    }

    // ---------------------------------------------------------------- the candidate

    public List<ExerciseView> ofCandidate(UUID me) {
        List<ExerciseRow> rows = repo.exercisesOfCandidate(me);
        Map<UUID, String> names = account.namesOrUnknown(rows.stream().map(ExerciseRow::coachId).distinct().toList());
        return rows.stream().map(e -> view(e, names.get(e.coachId()), null, false)).toList();
    }

    /** A practice session with the exercise's questions; once started, the same session comes back. */
    public Map<String, UUID> start(UUID me, UUID id) {
        ExerciseRow e = repo.exercise(id).filter(x -> x.candidateId().equals(me)).orElseThrow(ApiException::notFound);
        if (e.sessionId() != null) {
            return Map.of("sessionId", e.sessionId());
        }
        if (!"sent".equals(e.status())) {
            throw ApiException.conflict("not_available", "Cet exercice n’est plus disponible.");
        }
        List<ExerciseQuestion> questions = new ArrayList<>();
        for (JsonNode q : e.questions()) {
            questions.add(new ExerciseQuestion(q.path("kind").asString("behavioral"), q.path("text").asString(),
                    q.path("expects").isNull() ? null : CoachDirectory.blankToNull(q.path("expects").asString(""))));
        }
        UUID sessionId = tx.execute(status -> {
            UUID session = practice.startExerciseSession(me, e.id(), e.title(), e.language(), e.thinkSeconds(), e.requiresVideo(), questions);
            if (repo.startExercise(e.id(), session) == 0) {
                throw ApiException.conflict("not_available", "Cet exercice n’est plus disponible.");
            }
            return session;
        });
        return Map.of("sessionId", sessionId);
    }

    public ExerciseView decline(UUID me, UUID id) {
        ExerciseRow e = repo.exercise(id).filter(x -> x.candidateId().equals(me)).orElseThrow(ApiException::notFound);
        if (repo.declineExercise(e.id()) == 0) {
            throw ApiException.conflict("not_available", "Cet exercice est déjà commencé.");
        }
        return view(repo.exercise(id).orElseThrow(), account.namesOrUnknown(List.of(e.coachId())).get(e.coachId()), null, false);
    }

    // ---------------------------------------------------------------- the report draft (S55)

    public JsonNode suggestReport(UUID coach, BookingRow booking, JsonNode grid, String notes) {
        StringBuilder lines = new StringBuilder();
        if (grid != null && grid.isArray()) {
            for (JsonNode row : grid) {
                lines.append("- ").append(cut(row.path("question").asString(""), 200))
                        .append(" : répond ").append(row.path("answers").asInt(0))
                        .append(", structure ").append(row.path("structure").asInt(0))
                        .append(", exemples ").append(row.path("examples").asInt(0));
                String note = row.path("note").asString("").strip();
                if (!note.isEmpty()) {
                    lines.append(". Note : ").append(cut(note, 300));
                }
                lines.append('\n');
            }
        }
        if (lines.isEmpty() && (notes == null || notes.isBlank())) {
            throw ApiException.badRequest("empty_grid", "Remplissez d’abord la grille ou vos notes.");
        }
        List<String> redact = new ArrayList<>(account.nameParts(booking.candidateId()));
        redact.addAll(account.nameParts(coach));
        AiClient.Result result = ai.chat("report.write", List.of(
                        new AiClient.Message("system", CoachPrompts.REPORT_SYSTEM),
                        new AiClient.Message("user", CoachPrompts.reportUser(lines.toString(), notes))),
                900, 0.3, true, redact);
        JsonNode data = result.data();
        ObjectNode out = json.createObjectNode();
        for (String key : List.of("acquired", "toWork", "next", "message")) {
            out.put(key, data == null ? "" : cut(data.path(key).asString("").strip(), 800));
        }
        if (out.path("acquired").asString("").isEmpty() && out.path("message").asString("").isEmpty()) {
            throw ApiException.unavailable("ai_bad_reply", "L’IA n’a pas pu écrire le compte rendu. Réessayez dans un instant.");
        }
        return out;
    }

    // ---------------------------------------------------------------- helpers

    private ExerciseRow own(UUID coach, UUID id) {
        return repo.exercise(id).filter(x -> x.coachId().equals(coach)).orElseThrow(ApiException::notFound);
    }

    private ExerciseView coachView(ExerciseRow e) {
        return view(e, null, account.namesOrUnknown(List.of(e.candidateId())).get(e.candidateId()), true);
    }

    private static ExerciseView view(ExerciseRow e, String coachName, String candidateName, boolean forCoach) {
        return new ExerciseView(e.id(), e.coachId(), coachName, e.candidateId(), candidateName, e.title(), e.instructions(),
                forCoach ? e.companyNotes() : null, e.language(), e.thinkSeconds(),
                forCoach ? e.questions() : null, e.requiresVideo(), e.dueOn(), e.status(),
                e.sentAt(), e.sessionId(), e.updatedAt(), e.questions() == null ? 0 : e.questions().size());
    }

    /** The questions as the coach wrote them, checked one by one. */
    private ArrayNode questions(JsonNode in) {
        ArrayNode out = json.createArrayNode();
        if (in == null || in.isNull()) {
            return out;
        }
        if (!in.isArray() || in.size() > 12) {
            throw ApiException.badRequest("bad_questions", "12 questions au plus.");
        }
        for (JsonNode q : in) {
            String kind = q.path("kind").asString("");
            String text = q.path("text").asString("").strip();
            String expects = q.path("expects").isNull() ? "" : q.path("expects").asString("").strip();
            String origin = q.path("origin").asString("own");
            if (!Prompts.KINDS.contains(kind)) {
                throw ApiException.badRequest("bad_questions", "Type de question inconnu.");
            }
            if (text.length() < 5 || text.length() > 600 || expects.length() > 600) {
                throw ApiException.badRequest("bad_questions", "Chaque question fait entre 5 et 600 caractères.");
            }
            ObjectNode item = out.addObject();
            item.put("kind", kind);
            item.put("text", text);
            item.put("expects", expects.isEmpty() ? null : expects);
            item.put("origin", ORIGINS.contains(origin) ? origin : "own");
        }
        return out;
    }

    /** The client's weak points as the AI reads them: the weakest kinds and the advice that comes back. */
    @SuppressWarnings("unchecked")
    static String weaknesses(Map<String, Object> progress) {
        StringBuilder out = new StringBuilder();
        Object kinds = progress.get("kinds");
        if (kinds instanceof List<?> list) {
            List<Map<String, Object>> lines = (List<Map<String, Object>>) list;
            for (int i = lines.size() - 1, shown = 0; i >= 0 && shown < 2; i--) {
                Map<String, Object> k = lines.get(i);
                if (k.get("score") != null) {
                    out.append("- Type « ").append(Prompts.KIND_LABELS.getOrDefault((String) k.get("kind"), (String) k.get("kind")))
                            .append(" » : ").append(k.get("score")).append(" sur 5");
                    if (k.get("weakest") != null) {
                        out.append(", critère le plus faible : ").append(criterion((String) k.get("weakest")));
                    }
                    out.append('\n');
                    shown++;
                }
            }
        }
        Object advice = progress.get("advice");
        if (advice instanceof List<?> list && !list.isEmpty()) {
            out.append("- Conseils qui reviennent : ");
            out.append(String.join(" ; ", list.stream().limit(3).map(String::valueOf).toList()));
            out.append('\n');
        }
        return out.isEmpty() ? null : out.toString().strip();
    }

    private static String criterion(String c) {
        return switch (c) {
            case "answers" -> "répond à la question";
            case "structure" -> "structure";
            case "examples" -> "exemples concrets";
            default -> c;
        };
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
