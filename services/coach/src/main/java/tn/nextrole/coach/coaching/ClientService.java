package tn.nextrole.coach.coaching;

import java.time.DayOfWeek;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import tn.nextrole.coach.CoachApplication.CoachProperties;
import tn.nextrole.coach.clients.AccountClient;
import tn.nextrole.coach.clients.CareerClient;
import tn.nextrole.coach.coaching.CoachingRepository.BookingRow;
import tn.nextrole.coach.coaching.CoachingRepository.ClientLine;
import tn.nextrole.coach.coaching.CoachingRepository.CoachRow;
import tn.nextrole.coach.coaching.CoachingRepository.MessageRow;
import tn.nextrole.coach.coaching.CoachingRepository.Rating;
import tn.nextrole.coach.coaching.CoachingRepository.ReviewRow;
import tn.nextrole.coach.coaching.CoachingRepository.ShareRow;
import tn.nextrole.coach.coaching.CoachingRepository.ThreadRow;
import tn.nextrole.coach.practice.PracticeService;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.Outbox;
import tn.nextrole.platform.web.ApiException;

/**
 * A coach and their clients: the client list and file (S41, S42), what each candidate shares, the
 * messages (S49, S53), the reviews (S46, S57) and the coach's home (S40). A coach reads a client's
 * practice only while the client shares it.
 */
@Service
public class ClientService {

    public record ThreadView(UUID otherId, String name, String headline, String lastBody, boolean lastFromMe,
                             OffsetDateTime lastAt, int unread) {
    }

    public record ShareView(UUID coachId, String coachName, boolean progress, boolean cv, List<UUID> offerIds,
                            OffsetDateTime updatedAt) {
    }

    public record ReviewItem(UUID bookingId, UUID coachId, String coachName, String author, String formatTitle,
                             int stars, String text, String reply, OffsetDateTime createdAt, boolean flagged,
                             boolean hidden) {
    }

    private final CoachingRepository repo;
    private final AccountClient account;
    private final PracticeService practice;
    private final BookingService bookings;
    private final Outbox outbox;
    private final CoachProperties properties;
    private final CareerClient career;

    ClientService(CoachingRepository repo, AccountClient account, PracticeService practice, BookingService bookings,
                  Outbox outbox, CoachProperties properties, CareerClient career) {
        this.career = career;
        this.repo = repo;
        this.account = account;
        this.practice = practice;
        this.bookings = bookings;
        this.outbox = outbox;
        this.properties = properties;
    }

    // ---------------------------------------------------------------- clients (S41, S42)

    public List<Map<String, Object>> clients(UUID coach) {
        List<ClientLine> lines = repo.clients(coach);
        Map<UUID, String> names = account.namesOrUnknown(lines.stream().map(ClientLine::candidateId).toList());
        Map<UUID, ShareRow> shares = repo.sharesOfCoach(coach).stream()
                .collect(Collectors.toMap(ShareRow::candidateId, Function.identity()));
        List<Map<String, Object>> result = new ArrayList<>();
        for (ClientLine line : lines) {
            ShareRow share = shares.getOrDefault(line.candidateId(), ShareRow.none(coach, line.candidateId()));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", line.candidateId());
            item.put("name", names.get(line.candidateId()));
            item.put("done", line.done());
            item.put("booked", line.booked());
            item.put("pending", line.pending());
            item.put("nextAt", line.nextAt());
            item.put("firstAt", line.firstAt());
            item.put("lastFormat", line.lastFormat());
            item.put("shares", share);
            item.put("score", share.progress() ? overall(practice.sharedProgress(line.candidateId())) : null);
            result.add(item);
        }
        return result;
    }

    public Map<String, Object> client(UUID coach, UUID candidate) {
        requireClient(coach, candidate);
        ShareRow share = repo.share(coach, candidate);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", candidate);
        result.put("name", account.namesOrUnknown(List.of(candidate)).get(candidate));
        result.put("bookings", bookings.withNames(repo.bookingsBetween(coach, candidate)));
        result.put("shares", share);
        result.put("progress", share.progress() ? practice.sharedProgress(candidate) : null);
        result.put("cv", share.cv() ? career.sharedCv(candidate) : null);
        result.put("offers", career.sharedOffers(candidate, share.offerIds()));
        result.put("exercises", repo.exercisesOfCoach(coach).stream()
                .filter(e -> e.candidateId().equals(candidate))
                .map(e -> ExerciseService.summary(e))
                .toList());
        result.put("notes", repo.note(coach, candidate));
        return result;
    }

    public void saveNote(UUID coach, UUID candidate, String body) {
        requireClient(coach, candidate);
        repo.saveNote(coach, candidate, body == null ? "" : body.strip());
    }

    void requireClient(UUID coach, UUID candidate) {
        if (!repo.isClient(coach, candidate)) {
            throw ApiException.notFound();
        }
    }

    // ---------------------------------------------------------------- shares (the candidate)

    public List<ShareView> shares(UUID me) {
        List<ShareRow> rows = repo.sharesOfCandidate(me);
        Map<UUID, String> names = account.namesOrUnknown(rows.stream().map(ShareRow::coachId).toList());
        return rows.stream().map(s -> new ShareView(s.coachId(), names.get(s.coachId()), s.progress(), s.cv(), s.offerIds(),
                s.updatedAt())).toList();
    }

    public ShareView saveShare(UUID me, UUID coachId, boolean progress, boolean cv, List<UUID> offerIds) {
        repo.coach(coachId).orElseThrow(ApiException::notFound);
        ShareRow before = repo.share(coachId, me);
        repo.saveShare(coachId, me, progress, offerIds == null ? List.of() : offerIds.stream().distinct().limit(20).toList(), cv);
        if (before.any() && !(progress || cv || (offerIds != null && !offerIds.isEmpty()))) {
            outbox.audit("coach.share_stopped", "coach", coachId, Map.of());
        }
        ShareRow after = repo.share(coachId, me);
        return new ShareView(coachId, account.namesOrUnknown(List.of(coachId)).get(coachId), after.progress(), after.cv(),
                after.offerIds(), after.updatedAt());
    }

    // ---------------------------------------------------------------- messages (S49, S53)

    public List<ThreadView> threads(String side, UUID me) {
        List<ThreadRow> rows = repo.threads(side, me);
        boolean coachSide = "coach".equals(side);
        List<UUID> others = rows.stream().map(t -> coachSide ? t.candidateId() : t.coachId()).distinct().toList();
        Map<UUID, String> names = account.namesOrUnknown(others);
        Map<UUID, String> headlines = new LinkedHashMap<>();
        if (!coachSide) {
            for (UUID id : others) {
                repo.coach(id).ifPresent(c -> headlines.put(id, c.headline() != null ? c.headline() : c.job()));
            }
        }
        return rows.stream()
                .map(t -> {
                    UUID other = coachSide ? t.candidateId() : t.coachId();
                    return new ThreadView(other, names.get(other), headlines.get(other), cut(t.lastBody(), 140),
                            me.equals(t.lastSender()), t.lastAt(), t.unread());
                })
                .sorted(Comparator.comparing(ThreadView::lastAt).reversed())
                .toList();
    }

    public Map<String, Object> thread(String side, UUID me, UUID other) {
        boolean coachSide = "coach".equals(side);
        UUID coachId = coachSide ? me : other;
        UUID candidateId = coachSide ? other : me;
        if (coachSide) {
            if (!repo.isClient(me, other) && !repo.threadExists(me, other)) {
                throw ApiException.notFound();
            }
        } else {
            repo.coach(other).orElseThrow(ApiException::notFound);
        }
        repo.markRead(coachId, candidateId, me);
        List<MessageRow> messages = repo.messages(coachId, candidateId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("otherId", other);
        result.put("name", account.namesOrUnknown(List.of(other)).get(other));
        if (!coachSide) {
            CoachRow c = repo.coach(other).orElseThrow();
            result.put("headline", c.headline() != null ? c.headline() : c.job());
            Rating r = repo.ratings(List.of(other)).get(other);
            result.put("rating", r == null ? null : CoachDirectory.round(r.average()));
            result.put("bookings", bookings.mine(me).stream().filter(b -> b.coachId().equals(other)).limit(5).toList());
        } else {
            result.put("bookings", bookings.withNames(repo.bookingsBetween(me, other)));
        }
        result.put("shares", repo.share(coachId, candidateId));
        result.put("messages", messages);
        return result;
    }

    public MessageRow send(String side, UUID me, UUID other, String body) {
        boolean coachSide = "coach".equals(side);
        if (coachSide) {
            if (!repo.isClient(me, other) && !repo.threadExists(me, other)) {
                throw ApiException.notFound();
            }
        } else {
            repo.coach(other).filter(c -> "approved".equals(c.status())).orElseThrow(ApiException::notFound);
        }
        UUID coachId = coachSide ? me : other;
        UUID candidateId = coachSide ? other : me;
        // One notification per batch of unread messages, not one per message.
        boolean waiting = repo.unreadFrom(coachId, candidateId, me);
        UUID id = repo.send(coachId, candidateId, me, body.strip());
        if (!waiting) {
            outbox.add(Event.Types.NOTIFY, Map.of("userId", other, "kind", "coach_message",
                    "link", coachSide ? "/app/messages" : "/pro/messages"));
        }
        return repo.messages(coachId, candidateId).stream().filter(m -> m.id().equals(id)).findFirst().orElseThrow();
    }

    public int unread(String side, UUID me) {
        return repo.unread(side, me);
    }

    // ---------------------------------------------------------------- reviews (S46, S57)

    public Map<String, Object> coachReviews(UUID coach) {
        List<ReviewRow> rows = repo.reviewsOfCoach(coach);
        Map<UUID, String> names = account.namesOrUnknown(rows.stream().map(ReviewRow::candidateId).distinct().toList());
        List<ReviewRow> visible = rows.stream().filter(r -> !r.hidden()).toList();
        int[] stars = new int[5];
        visible.forEach(r -> stars[r.stars() - 1]++);
        Map<String, List<ReviewRow>> byFormat = visible.stream()
                .collect(Collectors.groupingBy(ReviewRow::formatTitle, LinkedHashMap::new, Collectors.toList()));
        List<Map<String, Object>> formats = new ArrayList<>();
        byFormat.forEach((title, list) -> formats.add(Map.of("title", title, "count", list.size(),
                "rating", CoachDirectory.round(list.stream().mapToInt(ReviewRow::stars).average().orElse(0)))));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rating", visible.isEmpty() ? null
                : CoachDirectory.round(visible.stream().mapToInt(ReviewRow::stars).average().orElse(0)));
        result.put("count", visible.size());
        result.put("stars", List.of(stars[4], stars[3], stars[2], stars[1], stars[0]));
        result.put("formats", formats);
        result.put("items", rows.stream().map(r -> item(r, null, names.get(r.candidateId()))).toList());
        return result;
    }

    public void reply(UUID coach, UUID bookingId, String reply) {
        if (repo.reply(coach, bookingId, reply.strip()) == 0) {
            throw ApiException.conflict("already_replied", "Vous avez déjà répondu à cet avis.");
        }
    }

    public void flag(UUID coach, UUID bookingId) {
        if (repo.flag(coach, bookingId) == 0) {
            throw ApiException.notFound();
        }
        outbox.audit("coach.review_flagged", "booking", bookingId, Map.of());
    }

    public List<ReviewItem> flagged() {
        List<ReviewRow> rows = repo.flaggedReviews();
        Map<UUID, String> names = account.namesOrUnknown(rows.stream()
                .flatMap(r -> java.util.stream.Stream.of(r.coachId(), r.candidateId())).distinct().toList());
        return rows.stream().map(r -> item(r, names.get(r.coachId()), CoachDirectory.shortName(names.get(r.candidateId()))))
                .toList();
    }

    public void moderate(UUID bookingId, boolean hide) {
        if (repo.moderate(bookingId, hide) == 0) {
            throw ApiException.notFound();
        }
        outbox.audit(hide ? "coach.review_hidden" : "coach.review_kept", "booking", bookingId, Map.of());
    }

    private static ReviewItem item(ReviewRow r, String coachName, String author) {
        return new ReviewItem(r.bookingId(), r.coachId(), coachName, author, r.formatTitle(), r.stars(), r.text(), r.reply(),
                r.createdAt(), r.flagged(), r.hidden());
    }

    // ---------------------------------------------------------------- the coach's home (S40)

    public Map<String, Object> home(UUID coach) {
        CoachRow c = repo.coach(coach).filter(x -> !"rejected".equals(x.status()))
                .orElseThrow(() -> new ApiException(org.springframework.http.HttpStatus.NOT_FOUND, "not_a_coach",
                        "Votre profil de coach n’existe pas encore. Proposez d’abord votre candidature."));
        ZonedDateTime now = ZonedDateTime.now(Slots.TUNIS);
        ZonedDateTime weekStart = now.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(Slots.TUNIS);
        ZonedDateTime monthStart = now.toLocalDate().withDayOfMonth(1).atStartOfDay(Slots.TUNIS);
        List<BookingService.BookingView> week = bookings.agenda(coach, weekStart.toOffsetDateTime(),
                weekStart.plusDays(7).toOffsetDateTime());
        List<BookingService.BookingView> requests = bookings.requests(coach);
        List<BookingService.BookingView> recent = bookings.agenda(coach, now.minusDays(14).toOffsetDateTime(),
                now.toOffsetDateTime());
        List<ClientLine> clients = repo.clients(coach);
        List<ShareRow> shares = repo.sharesOfCoach(coach);
        Map<UUID, String> names = account.namesOrUnknown(clients.stream().map(ClientLine::candidateId).toList());
        Rating rating = repo.ratings(List.of(coach)).get(coach);
        long paid = repo.paidSince(coach, monthStart.toOffsetDateTime());

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("clients", clients.stream().filter(l -> l.nextAt() != null || l.pending()).count());
        stats.put("allClients", clients.size());
        stats.put("sharing", shares.stream().filter(ShareRow::progress).count());
        stats.put("weekSessions", week.stream().filter(b -> !"declined".equals(b.status()) && !"cancelled".equals(b.status())).count());
        stats.put("requests", requests.size());
        stats.put("rating", rating == null ? null : CoachDirectory.round(rating.average()));
        stats.put("reviews", rating == null ? 0 : rating.count());
        stats.put("monthPaidMillimes", paid);
        stats.put("monthNetMillimes", paid * (100 - properties.commissionPercent()) / 100);
        stats.put("commissionPercent", properties.commissionPercent());

        List<Map<String, Object>> shared = new ArrayList<>();
        for (ShareRow s : shares) {
            if (s.progress() && names.containsKey(s.candidateId())) {
                Map<String, Object> progress = practice.sharedProgress(s.candidateId());
                Map<String, Object> line = new LinkedHashMap<>();
                line.put("id", s.candidateId());
                line.put("name", names.get(s.candidateId()));
                line.put("score", overall(progress));
                line.put("answers", progress.get("answers"));
                shared.add(line);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("name", account.namesOrUnknown(List.of(coach)).get(coach));
        result.put("status", c.status());
        result.put("stats", stats);
        result.put("requests", requests);
        result.put("unread", threads("coach", coach).stream().filter(t -> t.unread() > 0).limit(5).toList());
        result.put("toReview", repo.reviewsOfCoach(coach).stream().filter(r -> r.reply() == null && !r.hidden()).limit(3)
                .map(r -> item(r, null, names.getOrDefault(r.candidateId(), "Un client"))).toList());
        result.put("toReport", recent.stream().filter(b -> ("confirmed".equals(b.status()) || "done".equals(b.status()))
                && b.reportSharedAt() == null && b.startsAt().isBefore(OffsetDateTime.now())).toList());
        result.put("week", week);
        result.put("shared", shared);
        return result;
    }

    /** The mean of the three criteria, or null without an answer with feedback. */
    @SuppressWarnings("unchecked")
    static Double overall(Map<String, Object> progress) {
        Object criteria = progress == null ? null : progress.get("criteria");
        if (!(criteria instanceof Map<?, ?> map)) {
            return null;
        }
        double sum = 0;
        int n = 0;
        for (Object v : ((Map<String, Object>) map).values()) {
            if (v instanceof Number number) {
                sum += number.doubleValue();
                n++;
            }
        }
        return n == 0 ? null : CoachDirectory.round(sum / n);
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
