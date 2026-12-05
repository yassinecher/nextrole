package tn.nextrole.coach.coaching;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.coach.clients.AccountClient;
import tn.nextrole.coach.coaching.CoachingRepository.BookingRow;
import tn.nextrole.coach.coaching.CoachingRepository.Busy;
import tn.nextrole.coach.coaching.CoachingRepository.CoachRow;
import tn.nextrole.coach.coaching.CoachingRepository.FormatRow;
import tn.nextrole.coach.coaching.CoachingRepository.NewBooking;
import tn.nextrole.coach.coaching.CoachingRepository.ReviewRow;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.Outbox;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Sessions with a coach. A booking holds its slot while it waits for the payment (30 minutes); once
 * paid, the coach confirms within 24 hours, otherwise the candidate is refunded. The candidate cancels
 * for free until 24 hours before. A program is paid with its first session; the next ones follow it.
 */
@Service
public class BookingService {

    public record BookingView(UUID id, UUID coachId, String coachName, UUID candidateId, String candidateName,
                              String formatTitle, int minutes, int priceMillimes, UUID programId, int sessionNumber,
                              int sessions, OffsetDateTime startsAt, String goal, String status, OffsetDateTime paidAt,
                              OffsetDateTime confirmBefore, OffsetDateTime confirmedAt, String meetingUrl, JsonNode report,
                              OffsetDateTime reportSharedAt, boolean canCancel, boolean canReview, boolean canBookNext,
                              Integer reviewStars, UUID formatId) {
    }

    public record NewBookingInput(UUID coachId, UUID formatId, OffsetDateTime startsAt, String goal,
                                  boolean shareProgress, boolean shareCv, List<UUID> offerIds) {
    }

    static final Duration PAYMENT_WINDOW = Duration.ofMinutes(30);
    static final Duration CONFIRM_WINDOW = Duration.ofHours(24);
    static final Duration FREE_CANCEL = Duration.ofHours(24);
    private static final Set<String> GONE = Set.of("cancelled", "declined", "expired");

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    private final CoachingRepository repo;
    private final AccountClient account;
    private final Rls rls;
    private final Outbox outbox;
    private final TransactionTemplate tx;

    BookingService(CoachingRepository repo, AccountClient account, Rls rls, Outbox outbox, TransactionTemplate tx) {
        this.repo = repo;
        this.account = account;
        this.rls = rls;
        this.outbox = outbox;
        this.tx = tx;
    }

    // ---------------------------------------------------------------- the candidate

    public BookingView book(UUID me, NewBookingInput in) {
        if (me.equals(in.coachId())) {
            throw ApiException.badRequest("own_profile", "Vous ne pouvez pas réserver une séance avec vous-même.");
        }
        CoachRow coach = repo.coach(in.coachId()).filter(c -> "approved".equals(c.status()))
                .orElseThrow(ApiException::notFound);
        FormatRow format = repo.format(in.formatId()).filter(f -> f.coachId().equals(coach.userId()) && f.active())
                .orElseThrow(() -> ApiException.badRequest("unknown_format", "Ce programme n’est plus proposé."));
        UUID id = tx.execute(status -> {
            repo.lockCoach(coach.userId());
            requireFree(coach.userId(), format.minutes(), in.startsAt());
            UUID bookingId = repo.insertBooking(new NewBooking(coach.userId(), me, format, in.startsAt(),
                    CoachDirectory.blankToNull(in.goal())));
            repo.saveShare(coach.userId(), me, in.shareProgress(), in.offerIds() == null ? List.of() : in.offerIds(),
                    in.shareCv());
            return bookingId;
        });
        return candidateView(me, repo.booking(id).orElseThrow());
    }

    public List<BookingView> mine(UUID me) {
        List<BookingRow> rows = repo.bookingsOfCandidate(me).stream()
                .filter(b -> b.paidAt() != null || !GONE.contains(b.status())).toList();
        Map<UUID, String> coaches = account.namesOrUnknown(rows.stream().map(BookingRow::coachId).distinct().toList());
        Map<UUID, Integer> stars = new LinkedHashMap<>();
        for (ReviewRow r : repo.reviewsByCandidate(me)) {
            stars.put(r.bookingId(), r.stars());
        }
        return rows.stream().map(b -> view(b, coaches.get(b.coachId()), null, true, stars.get(b.id()))).toList();
    }

    public BookingView mineOne(UUID me, UUID id) {
        BookingRow b = repo.booking(id).filter(x -> x.candidateId().equals(me)).orElseThrow(ApiException::notFound);
        return candidateView(me, b);
    }

    public BookingView cancel(UUID me, UUID id) {
        BookingRow b = repo.booking(id).filter(x -> x.candidateId().equals(me)).orElseThrow(ApiException::notFound);
        switch (b.status()) {
            case "awaiting_payment" -> repo.cancel(id);
            case "requested", "confirmed" -> {
                if (b.startsAt().toInstant().isBefore(Instant.now().plus(FREE_CANCEL))) {
                    throw ApiException.conflict("too_late",
                            "Moins de 24 h avant la séance : l’annulation n’est plus possible. Écrivez à votre coach.");
                }
                tx.executeWithoutResult(status -> {
                    repo.cancel(id);
                    if (b.programId() == null) {
                        rls.asSystem(() -> repo.cancelFollowUps(b.id()));
                    }
                    refundIfPaid(b, "cancelled_by_candidate");
                });
            }
            default -> throw ApiException.conflict("not_cancellable", "Cette séance ne peut plus être annulée.");
        }
        return candidateView(me, repo.booking(id).orElseThrow());
    }

    public BookingView review(UUID me, UUID id, int stars, String text) {
        BookingRow b = repo.booking(id).filter(x -> x.candidateId().equals(me)).orElseThrow(ApiException::notFound);
        if (!"done".equals(b.status())) {
            throw ApiException.conflict("not_done", "Vous pourrez laisser un avis une fois la séance terminée.");
        }
        if (repo.review(id).isPresent()) {
            throw ApiException.conflict("already_reviewed", "Vous avez déjà laissé un avis pour cette séance.");
        }
        tx.executeWithoutResult(status -> {
            repo.addReview(b, stars, CoachDirectory.blankToNull(text));
            outbox.audit("coach.review_added", "booking", id, Map.of("stars", stars));
        });
        return candidateView(me, b);
    }

    /** The next session of a paid program. */
    public BookingView bookNext(UUID me, UUID id, OffsetDateTime startsAt) {
        BookingRow any = repo.booking(id).filter(x -> x.candidateId().equals(me)).orElseThrow(ApiException::notFound);
        BookingRow root = any.programId() == null ? any : repo.booking(any.programId()).orElseThrow(ApiException::notFound);
        if (root.paidAt() == null || GONE.contains(root.status()) || "awaiting_payment".equals(root.status())) {
            throw ApiException.conflict("not_paid", "La première séance du programme n’est pas encore payée.");
        }
        List<BookingRow> program = repo.program(root.id());
        long used = program.stream().filter(x -> !GONE.contains(x.status())).count();
        if (used >= root.sessions()) {
            throw ApiException.conflict("program_full", "Toutes les séances du programme sont déjà réservées.");
        }
        int number = program.stream().mapToInt(BookingRow::sessionNumber).max().orElse(1) + 1;
        UUID next = tx.execute(status -> {
            repo.lockCoach(root.coachId());
            requireFree(root.coachId(), root.minutes(), startsAt);
            return rls.asSystem(() -> repo.insertProgramSession(root, Math.min(number, 10), startsAt));
        });
        return candidateView(me, repo.booking(next).orElseThrow());
    }

    // ---------------------------------------------------------------- the coach

    public List<BookingView> agenda(UUID coach, OffsetDateTime from, OffsetDateTime to) {
        List<BookingRow> rows = repo.bookingsOfCoach(coach, from, to);
        Map<UUID, String> names = account.namesOrUnknown(rows.stream().map(BookingRow::candidateId).distinct().toList());
        return rows.stream().map(b -> view(b, null, names.get(b.candidateId()), false, null)).toList();
    }

    public List<BookingView> requests(UUID coach) {
        List<BookingRow> rows = repo.bookingsOfCoachByStatus(coach, "requested");
        Map<UUID, String> names = account.namesOrUnknown(rows.stream().map(BookingRow::candidateId).distinct().toList());
        return rows.stream().map(b -> view(b, null, names.get(b.candidateId()), false, null)).toList();
    }

    public BookingRow coachBooking(UUID coach, UUID id) {
        return repo.booking(id).filter(x -> x.coachId().equals(coach) && x.paidAt() != null)
                .orElseThrow(ApiException::notFound);
    }

    public BookingView coachView(UUID coach, UUID id) {
        BookingRow b = coachBooking(coach, id);
        return view(b, null, account.namesOrUnknown(List.of(b.candidateId())).get(b.candidateId()), false, null);
    }

    public BookingView confirm(UUID coach, UUID id, String meetingUrl) {
        BookingRow b = coachBooking(coach, id);
        if (repo.confirm(b.id(), CoachDirectory.blankToNull(meetingUrl)) == 0) {
            throw ApiException.conflict("not_requested", "Cette demande n’attend plus de réponse.");
        }
        return coachView(coach, id);
    }

    public BookingView setMeetingUrl(UUID coach, UUID id, String meetingUrl) {
        BookingRow b = coachBooking(coach, id);
        if (repo.setMeetingUrl(b.id(), CoachDirectory.blankToNull(meetingUrl)) == 0) {
            throw ApiException.conflict("not_confirmed", "Confirmez d’abord la séance.");
        }
        return coachView(coach, id);
    }

    public BookingView decline(UUID coach, UUID id) {
        BookingRow b = coachBooking(coach, id);
        tx.executeWithoutResult(status -> {
            if (repo.decline(b.id()) == 0) {
                throw ApiException.conflict("not_declinable", "Cette séance ne peut plus être refusée.");
            }
            if (b.programId() == null) {
                rls.asSystem(() -> repo.cancelFollowUps(b.id()));
            }
            refundIfPaid(b, "declined_by_coach");
        });
        return coachView(coach, id);
    }

    public BookingView done(UUID coach, UUID id) {
        BookingRow b = coachBooking(coach, id);
        if (repo.done(b.id()) == 0) {
            throw ApiException.conflict("not_finished", "La séance n’a pas encore eu lieu, ou n’est pas confirmée.");
        }
        return coachView(coach, id);
    }

    public BookingView saveReport(UUID coach, UUID id, JsonNode report) {
        BookingRow b = coachBooking(coach, id);
        if (repo.saveReport(b.id(), report) == 0) {
            throw ApiException.conflict("no_report", "Le compte rendu s’écrit après la confirmation de la séance.");
        }
        return coachView(coach, id);
    }

    public BookingView shareReport(UUID coach, UUID id) {
        BookingRow b = coachBooking(coach, id);
        if (repo.shareReport(b.id()) == 0) {
            throw ApiException.conflict("no_report", "Enregistrez d’abord le compte rendu.");
        }
        return coachView(coach, id);
    }

    // ---------------------------------------------------------------- payments and time

    /** account says the order is paid (event {@code account.coach_session_paid}); runs as the system. */
    public void paid(UUID bookingId, UUID orderId, OffsetDateTime paidAt) {
        if (repo.markPaid(bookingId, orderId, paidAt) > 0) {
            return;
        }
        repo.booking(bookingId).ifPresent(b -> {
            if (b.orderId() == null && GONE.contains(b.status())) {
                // Paid after the slot was given back: the money goes back too.
                refund(b, orderId, "paid_too_late");
            } else if (b.orderId() != null && !b.orderId().equals(orderId)) {
                // A second payment of the same booking (a late one on an old page): it goes back.
                refund(b, orderId, "paid_twice");
            }
        });
    }

    @Scheduled(fixedDelayString = "${nextrole.coach.booking-job-delay:60s}", initialDelayString = "30s")
    public void expire() {
        try {
            rls.asSystem(() -> tx.executeWithoutResult(status -> {
                OffsetDateTime now = OffsetDateTime.now();
                List<UUID> unpaid = repo.expireUnpaid(now.minus(PAYMENT_WINDOW));
                List<BookingRow> unconfirmed = repo.expireUnconfirmed(now.minus(CONFIRM_WINDOW));
                for (BookingRow b : unconfirmed) {
                    refundIfPaid(b, "not_confirmed");
                }
                if (!unpaid.isEmpty() || !unconfirmed.isEmpty()) {
                    log.info("Bookings expired: {} unpaid, {} not confirmed", unpaid.size(), unconfirmed.size());
                }
            }));
        } catch (RuntimeException e) {
            log.warn("Booking expiry failed: {}", e.getMessage());
        }
    }

    /**
     * A closed account (account.user_deleted, run as the system), coach or candidate: its sessions to come
     * are cancelled, so no slot stays taken, and the paid ones are refunded.
     */
    public void closeAccount(UUID userId) {
        for (BookingRow b : repo.cancelOpenOf(userId)) {
            refundIfPaid(b, "account_closed");
        }
    }

    // ---------------------------------------------------------------- helpers

    private void requireFree(UUID coachId, int minutes, OffsetDateTime startsAt) {
        List<Busy> busy = rls.asSystem(() -> repo.busy(coachId, OffsetDateTime.now().minusDays(1),
                OffsetDateTime.now().plusDays(Slots.HORIZON_DAYS + 2L)));
        if (startsAt == null || !Slots.isFree(repo.availability(coachId), busy, minutes, Instant.now(), startsAt)) {
            throw ApiException.conflict("slot_taken", "Ce créneau n’est plus libre. Choisissez-en un autre.");
        }
    }

    /** Only the paid booking of a program is refunded, and only while none of its sessions took place. */
    private void refundIfPaid(BookingRow b, String reason) {
        if (b.paidAt() == null || b.priceMillimes() == 0 || b.programId() != null) {
            return;
        }
        boolean started = repo.program(b.id()).stream()
                .anyMatch(x -> !x.id().equals(b.id()) && "done".equals(x.status()));
        if (!started) {
            refund(b, b.orderId(), reason);
        }
    }

    private void refund(BookingRow b, UUID orderId, String reason) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("bookingId", b.id());
        payload.put("orderId", orderId);
        payload.put("userId", b.candidateId());
        payload.put("amountMillimes", b.priceMillimes());
        payload.put("reason", reason);
        outbox.add(Event.Types.BOOKING_REFUND_DUE, payload);
    }

    private BookingView candidateView(UUID me, BookingRow b) {
        Integer stars = repo.review(b.id()).map(ReviewRow::stars).orElse(null);
        return view(b, account.namesOrUnknown(List.of(b.coachId())).get(b.coachId()), null, true, stars);
    }

    private BookingView view(BookingRow b, String coachName, String candidateName, boolean forCandidate,
                             Integer reviewStars) {
        Instant now = Instant.now();
        boolean confirmed = "confirmed".equals(b.status());
        boolean canCancel = "awaiting_payment".equals(b.status())
                || (("requested".equals(b.status()) || confirmed) && b.startsAt().toInstant().isAfter(now.plus(FREE_CANCEL)));
        boolean canReview = forCandidate && "done".equals(b.status()) && reviewStars == null;
        boolean canBookNext = forCandidate && b.programId() == null && b.sessions() > 1 && b.paidAt() != null
                && !GONE.contains(b.status());
        if (canBookNext) {
            long used = repo.program(b.id()).stream().filter(x -> !GONE.contains(x.status())).count();
            canBookNext = used < b.sessions();
        }
        JsonNode report = forCandidate ? (b.reportSharedAt() == null ? null : withoutNotes(b.report())) : b.report();
        String meetingUrl = forCandidate && !confirmed ? null : b.meetingUrl();
        OffsetDateTime confirmBefore = b.paidAt() == null ? null : b.paidAt().plus(CONFIRM_WINDOW);
        return new BookingView(b.id(), b.coachId(), coachName, b.candidateId(), candidateName, b.formatTitle(), b.minutes(),
                b.priceMillimes(), b.programId(), b.sessionNumber(), b.sessions(), b.startsAt(), b.goal(), b.status(),
                b.paidAt(), confirmBefore, b.confirmedAt(), meetingUrl, report, b.reportSharedAt(),
                forCandidate && canCancel, canReview, canBookNext, reviewStars, b.formatId());
    }

    /** The coach's session notes stay private: the candidate reads the report without them. */
    private static JsonNode withoutNotes(JsonNode report) {
        if (report instanceof ObjectNode o) {
            ObjectNode copy = o.deepCopy();
            copy.remove("notes");
            return copy;
        }
        return report;
    }

    /** Several sessions of the agenda with their names; used by the coach's home. */
    List<BookingView> withNames(List<BookingRow> rows) {
        Map<UUID, String> names = account.namesOrUnknown(rows.stream().map(BookingRow::candidateId).distinct().toList());
        List<BookingView> views = new ArrayList<>();
        for (BookingRow b : rows) {
            views.add(view(b, null, names.get(b.candidateId()), false, null));
        }
        return views;
    }
}
