package tn.nextrole.career.interview;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.career.clients.AiClient;
import tn.nextrole.career.context.CandidateContext;
import tn.nextrole.career.interview.InterviewRepository.InterviewRow;
import tn.nextrole.career.interview.InterviewRepository.TurnRow;
import tn.nextrole.career.profile.ProfileDoc;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The onboarding interview (S23, S24). One question at a time; after each answer the AI proposes
 * what to add to the profile and, when something important is missing, one follow-up. Nothing goes
 * into the profile before the candidate accepts it. The AI call runs outside any transaction, and
 * when the AI does not answer the answer is kept and the interview goes on to the next theme. A theme
 * the profile or the CV already answers is not asked ({@link Themes#known}), and the AI reads the
 * shared {@link CandidateContext}, so it does not ask again for what is known.
 */
@Service
class InterviewService {

    record ThemeView(int n, String label, String state) {
    }

    /** @param read the AI read the answer ({@code proposal} stays null when nothing was new) */
    record TurnView(UUID id, int n, int theme, String question, String answer, boolean skipped, boolean read,
                    JsonNode proposal, String proposalStatus, OffsetDateTime answeredAt) {

        static TurnView of(TurnRow t) {
            boolean read = t.answeredAt() != null && t.proposal() != null;
            JsonNode proposal = t.proposal() == null || t.proposal().isEmpty() ? null : t.proposal();
            return new TurnView(t.id(), t.n(), t.theme(), t.question(), t.answer(), t.skipped(), read, proposal,
                    t.proposalStatus(), t.answeredAt());
        }
    }

    record InterviewView(UUID id, String language, String status, OffsetDateTime createdAt, OffsetDateTime finishedAt,
                         List<ThemeView> themes, List<TurnView> turns, UUID currentTurnId, boolean complete, int pending,
                         String aiError) {
    }

    record Decision(TurnView turn, ProfileService.ProfileView profile) {
    }

    static final String AI_DOWN = "L’IA n’a pas pu lire cette réponse. Elle est gardée : relancez la lecture plus tard. On passe à la suite.";
    /** A turn answered longer ago than the AI can take has lost its next question (a restart): it is added back. */
    private static final Duration STUCK = Duration.ofMinutes(3);
    private static final Logger log = LoggerFactory.getLogger(InterviewService.class);

    private final InterviewRepository repo;
    private final ProfileService profiles;
    private final AiClient ai;
    private final AccountClient account;
    private final TransactionTemplate tx;
    private final RateLimiter limits;
    private final CandidateContext context;

    InterviewService(InterviewRepository repo, ProfileService profiles, AiClient ai, AccountClient account,
                     TransactionTemplate tx, RateLimiter limits, CandidateContext context) {
        this.repo = repo;
        this.profiles = profiles;
        this.ai = ai;
        this.account = account;
        this.tx = tx;
        this.limits = limits;
        this.context = context;
    }

    InterviewView current(UUID userId) {
        InterviewRow row = repo.active(userId).or(() -> repo.latest(userId))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "no_interview", "Pas encore d’entretien de départ."));
        return view(row, null);
    }

    InterviewView start(UUID userId, String language) {
        var active = repo.active(userId);
        if (active.isPresent()) {
            return view(active.get(), null);
        }
        String lang = "en".equals(language) || "ar".equals(language) ? language : "fr";
        CandidateContext.Known known = context.known(userId);
        int first = Themes.next(-1, known);
        try {
            tx.executeWithoutResult(s -> {
                UUID id = repo.create(userId, lang);
                // Nothing to ask when the profile and the CV already answer every theme: the interview is complete
                if (first >= 0) {
                    repo.addTurn(id, userId, 1, first, Themes.firstQuestion(first, known, lang));
                }
            });
        } catch (DuplicateKeyException e) {
            log.debug("Interview started twice at once");
        }
        return view(repo.active(userId).orElseThrow(), null);
    }

    /** A new interview from the first theme; what the profile already has stays. */
    InterviewView restart(UUID userId, String language) {
        repo.active(userId).ifPresent(i -> repo.finish(i.id()));
        return start(userId, language);
    }

    InterviewView finish(UUID userId) {
        InterviewRow interview = repo.active(userId)
                .orElseThrow(() -> ApiException.conflict("no_active_interview", "Aucun entretien en cours."));
        tx.executeWithoutResult(s -> {
            repo.finish(interview.id());
            profiles.onboardingDone(userId);
        });
        return view(repo.find(interview.id()).orElseThrow(), null);
    }

    InterviewView answer(UUID userId, UUID turnId, String text) {
        limits.check("interview:" + userId, 40, Duration.ofMinutes(10));
        String answer = text.strip();
        TurnRow turn = repo.turn(turnId).orElseThrow(ApiException::notFound);
        InterviewRow interview = activeOf(turn);
        List<TurnRow> turns = repo.turns(interview.id());
        TurnRow last = requireCurrent(turns, turnId);
        if (!repo.answer(turnId, answer)) {
            throw alreadyAnswered();
        }
        Themes.Theme theme = Themes.ALL.get(turn.theme());
        List<String[]> exchange = new ArrayList<>();
        for (TurnRow t : turns) {
            if (t.theme() == turn.theme()) {
                exchange.add(new String[] {t.question(), t.id().equals(turnId) ? answer : t.answer()});
            }
        }
        int followUpsLeft = Math.max(0, theme.followUps() - (exchange.size() - 1));
        Read read = read(userId, interview.language(), theme, exchange, followUpsLeft);
        String next = followUpsLeft > 0 ? read.followUp() : null;
        try {
            tx.executeWithoutResult(s -> {
                if (read.ok()) {
                    repo.proposal(turnId, read.proposal());
                }
                addNext(interview, userId, last, next);
            });
        } catch (DuplicateKeyException e) {
            log.debug("Next question already added");
        }
        return view(interview, read.ok() ? null : AI_DOWN);
    }

    /** Asks the AI again for an answer it could not read; no follow-up this time. */
    TurnView retry(UUID userId, UUID turnId) {
        limits.check("interview:" + userId, 40, Duration.ofMinutes(10));
        TurnRow turn = repo.turn(turnId).orElseThrow(ApiException::notFound);
        if (turn.answeredAt() == null || turn.proposal() != null) {
            throw ApiException.conflict("already_read", "Cette réponse a déjà été lue.");
        }
        InterviewRow interview = repo.find(turn.interviewId()).orElseThrow(ApiException::notFound);
        Themes.Theme theme = Themes.ALL.get(turn.theme());
        Read read = read(userId, interview.language(), theme, List.<String[]>of(new String[] {turn.question(), turn.answer()}), 0);
        if (!read.ok()) {
            throw ApiException.unavailable("ai_unavailable", "L’IA ne répond pas pour le moment. Réessayez dans quelques minutes.");
        }
        repo.proposal(turnId, read.proposal());
        return TurnView.of(repo.turn(turnId).orElseThrow());
    }

    InterviewView skip(UUID userId, UUID turnId) {
        TurnRow turn = repo.turn(turnId).orElseThrow(ApiException::notFound);
        InterviewRow interview = activeOf(turn);
        TurnRow last = requireCurrent(repo.turns(interview.id()), turnId);
        try {
            tx.executeWithoutResult(s -> {
                if (!repo.skip(turnId)) {
                    throw alreadyAnswered();
                }
                addNext(interview, userId, last, null);
            });
        } catch (DuplicateKeyException e) {
            log.debug("Next question already added");
        }
        return view(interview, null);
    }

    /** Adds (possibly as the candidate edited it) or rejects what the AI proposed. */
    Decision decide(UUID userId, UUID turnId, String action, JsonNode edited) {
        TurnRow turn = repo.turn(turnId).orElseThrow(ApiException::notFound);
        if (!"pending".equals(turn.proposalStatus())) {
            throw ApiException.conflict("already_decided", "Vous avez déjà choisi pour cette proposition.");
        }
        boolean add = "add".equals(action);
        ObjectNode proposal = ProfileDoc.cleanProposal(edited != null && edited.isObject() ? edited : turn.proposal());
        if (add && proposal == null) {
            throw ApiException.badRequest("empty_proposal", "Rien à ajouter.");
        }
        JsonNode kept = proposal == null ? turn.proposal() : proposal;
        return tx.execute(s -> {
            if (!repo.decide(turnId, add ? "added" : "rejected", kept)) {
                throw ApiException.conflict("already_decided", "Vous avez déjà choisi pour cette proposition.");
            }
            ProfileService.ProfileView profile = add ? profiles.add(userId, proposal, "interview") : profiles.get(userId);
            return new Decision(TurnView.of(repo.turn(turnId).orElseThrow()), profile);
        });
    }

    // ---------------------------------------------------------------- helpers

    private record Read(boolean ok, ObjectNode proposal, String followUp) {
    }

    private Read read(UUID userId, String language, Themes.Theme theme, List<String[]> exchange, int followUpsLeft) {
        try {
            AiClient.Result result = ai.chat("onboarding.interview", List.of(
                            new AiClient.Message("system", Themes.system(language)),
                            new AiClient.Message("user", Themes.user(theme,
                                    context.of(userId, "fr").text(CandidateContext.PROFILE), exchange, followUpsLeft))),
                    900, 0.3, true, account.nameParts(userId));
            JsonNode data = result.data();
            if (data == null || !data.isObject()) {
                log.warn("Unusable reply from the AI for the interview");
                return new Read(false, null, null);
            }
            return new Read(true, ProfileDoc.cleanProposal(data.get("proposal")), followUp(data.get("followUp")));
        } catch (ApiException e) {
            // Whatever the AI says (down, daily limit reached), the answer is kept and the interview goes on.
            log.warn("No reading of the answer by the AI: {} {}", e.status(), e.code());
            return new Read(false, null, null);
        }
    }

    private static String followUp(JsonNode node) {
        if (node == null || !node.isString()) {
            return null;
        }
        String q = node.asString().strip();
        return q.length() < 5 || q.length() > 300 ? null : q;
    }

    /**
     * The follow-up in the same theme, else the first question of the next theme the profile and the
     * CV do not answer yet, else nothing: the end.
     */
    private void addNext(InterviewRow interview, UUID userId, TurnRow last, String followUp) {
        if (followUp != null) {
            repo.addTurn(interview.id(), userId, last.n() + 1, last.theme(), followUp);
            return;
        }
        CandidateContext.Known known = context.known(userId);
        int next = Themes.next(last.theme(), known);
        if (next >= 0) {
            repo.addTurn(interview.id(), userId, last.n() + 1, next, Themes.firstQuestion(next, known, interview.language()));
        } else {
            repo.touch(interview.id());
        }
    }

    private InterviewRow activeOf(TurnRow turn) {
        InterviewRow interview = repo.find(turn.interviewId()).orElseThrow(ApiException::notFound);
        if (!"active".equals(interview.status())) {
            throw ApiException.conflict("interview_done", "Cet entretien est terminé.");
        }
        return interview;
    }

    private static TurnRow requireCurrent(List<TurnRow> turns, UUID turnId) {
        TurnRow last = turns.getLast();
        if (!last.id().equals(turnId) || !last.open()) {
            throw alreadyAnswered();
        }
        return last;
    }

    private static ApiException alreadyAnswered() {
        return ApiException.conflict("not_current", "Cette question a déjà une réponse.");
    }

    private InterviewView view(InterviewRow row, String aiError) {
        List<TurnRow> turns = repo.turns(row.id());
        CandidateContext.Known known = context.known(row.userId());
        if ("active".equals(row.status()) && !turns.isEmpty()) {
            TurnRow last = turns.getLast();
            OffsetDateTime closedAt = last.answeredAt() != null ? last.answeredAt() : last.createdAt();
            if (!last.open() && Themes.next(last.theme(), known) >= 0 && closedAt.isBefore(OffsetDateTime.now().minus(STUCK))) {
                try {
                    addNext(row, row.userId(), last, null);
                } catch (DuplicateKeyException e) {
                    log.debug("Next question already added");
                }
                turns = repo.turns(row.id());
            }
        }
        TurnRow last = turns.isEmpty() ? null : turns.getLast();
        UUID current = last != null && last.open() && "active".equals(row.status()) ? last.id() : null;
        List<ThemeView> themes = new ArrayList<>();
        for (Themes.Theme theme : Themes.ALL) {
            List<TurnRow> of = turns.stream().filter(t -> t.theme() == theme.n()).toList();
            String state;
            if (current != null && last.theme() == theme.n()) {
                state = "current";
            } else if (of.isEmpty()) {
                state = Themes.known(theme.n(), known) ? "known" : "todo";
            } else if (of.stream().allMatch(TurnRow::skipped)) {
                state = "skipped";
            } else {
                state = "done";
            }
            themes.add(new ThemeView(theme.n(), theme.label(), state));
        }
        boolean complete = (last == null || !last.open()) && Themes.next(last == null ? -1 : last.theme(), known) < 0;
        int pending = (int) turns.stream().filter(t -> "pending".equals(t.proposalStatus())).count();
        return new InterviewView(row.id(), row.language(), row.status(), row.createdAt(), row.finishedAt(), themes,
                turns.stream().map(TurnView::of).toList(), current, complete, pending, aiError);
    }
}
