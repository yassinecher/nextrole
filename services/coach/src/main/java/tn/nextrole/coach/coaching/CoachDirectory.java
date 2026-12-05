package tn.nextrole.coach.coaching;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.coach.clients.AccountClient;
import tn.nextrole.coach.coaching.CoachingRepository.Application;
import tn.nextrole.coach.coaching.CoachingRepository.CoachRow;
import tn.nextrole.coach.coaching.CoachingRepository.FormatInput;
import tn.nextrole.coach.coaching.CoachingRepository.FormatRow;
import tn.nextrole.coach.coaching.CoachingRepository.Rating;
import tn.nextrole.coach.coaching.CoachingRepository.ReviewRow;
import tn.nextrole.coach.coaching.CoachingRepository.Window;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.Outbox;
import tn.nextrole.platform.web.ApiException;

/**
 * Who coaches on nextrole: the applications (S56) and their check by the admin (S57), the coach's
 * own profile, formats and weekly slots, and the directory the candidates read (S47, S48).
 */
@Service
public class CoachDirectory {

    public record CoachCard(UUID id, String name, String headline, String city, String job, List<String> specialties,
                            List<String> languages, Double rating, int reviews, Integer fromMillimes,
                            OffsetDateTime nextSlot, boolean isNew) {
    }

    public record FormatView(UUID id, String title, String description, int minutes, int sessions, int priceMillimes,
                             boolean active, Double rating, int reviews) {
    }

    public record ReviewView(UUID bookingId, String author, String formatTitle, int stars, String text, String reply,
                             OffsetDateTime createdAt, boolean flagged, boolean hidden) {
    }

    public record CoachProfile(UUID id, String name, String status, String headline, String city, String bio,
                               String job, String experience, List<String> specialties, List<String> languages,
                               Double rating, int reviewCount, List<FormatView> formats, List<ReviewView> reviews) {
    }

    /** What the admin reads about an application (S57). */
    public record AdminCoach(UUID id, String name, String status, String job, String experience,
                             List<String> specialties, String link, String motivation, boolean identityOk,
                             boolean backgroundOk, OffsetDateTime callAt, String decisionNote, OffsetDateTime decidedAt,
                             OffsetDateTime appliedAt, Double rating, int reviews) {
    }

    public record ProfileInput(String headline, String city, String bio, List<String> languages,
                               List<String> specialties) {
    }

    private final CoachingRepository repo;
    private final AccountClient account;
    private final Rls rls;
    private final Outbox outbox;
    private final TransactionTemplate tx;

    CoachDirectory(CoachingRepository repo, AccountClient account, Rls rls, Outbox outbox, TransactionTemplate tx) {
        this.repo = repo;
        this.account = account;
        this.rls = rls;
        this.outbox = outbox;
        this.tx = tx;
    }

    // ---------------------------------------------------------------- applications

    public Optional<CoachRow> myApplication(UUID me) {
        return repo.coach(me);
    }

    public CoachRow apply(UUID me, Application application) {
        Optional<CoachRow> existing = repo.coach(me);
        if (existing.isPresent() && !"rejected".equals(existing.get().status())) {
            throw ApiException.conflict("already_applied", "Votre candidature est déjà enregistrée.");
        }
        tx.executeWithoutResult(status -> {
            if (existing.isPresent()) {
                rls.asSystem(() -> repo.reapply(me, application));
            } else {
                repo.apply(me, application);
            }
            outbox.audit("coach.applied", "coach", me, Map.of("again", existing.isPresent()));
        });
        return repo.coach(me).orElseThrow();
    }

    /** The coach's own row: 404 for someone who never applied or was refused. */
    public CoachRow requireCoach(UUID me) {
        return repo.coach(me).filter(c -> !"rejected".equals(c.status()))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_a_coach",
                        "Votre profil de coach n’existe pas encore. Proposez d’abord votre candidature."));
    }

    // ---------------------------------------------------------------- the admin's check

    public Map<String, Object> adminList(String status) {
        List<CoachRow> rows = repo.coachesByStatus(status);
        List<UUID> ids = rows.stream().map(CoachRow::userId).toList();
        Map<UUID, String> names = account.namesOrUnknown(ids);
        Map<UUID, Rating> ratings = repo.ratings(ids);
        List<AdminCoach> items = rows.stream().map(c -> {
            Rating r = ratings.get(c.userId());
            return new AdminCoach(c.userId(), names.get(c.userId()), c.status(), c.job(), c.experience(), c.specialties(),
                    c.link(), c.motivation(), c.identityOk(), c.backgroundOk(), c.callAt(), c.decisionNote(),
                    c.decidedAt(), c.appliedAt(), r == null ? null : round(r.average()), r == null ? 0 : r.count());
        }).toList();
        List<UUID> approved = repo.coachesByStatus("approved").stream().map(CoachRow::userId).toList();
        Map<UUID, Rating> all = repo.ratings(approved);
        double sum = 0;
        int count = 0;
        for (Rating r : all.values()) {
            sum += r.average() * r.count();
            count += r.count();
        }
        OffsetDateTime oldest = repo.coachesByStatus("pending").stream().map(CoachRow::appliedAt)
                .min(Comparator.naturalOrder()).orElse(null);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("counts", repo.coachCounts());
        result.put("rating", count == 0 ? null : round(sum / count));
        result.put("oldestPending", oldest);
        result.put("flaggedReviews", repo.flaggedCount());
        return result;
    }

    public CoachRow check(UUID id, boolean identityOk, boolean backgroundOk, OffsetDateTime callAt) {
        CoachRow c = repo.coach(id).orElseThrow(ApiException::notFound);
        if (!"pending".equals(c.status())) {
            throw ApiException.conflict("already_decided", "Cette candidature a déjà reçu une réponse.");
        }
        tx.executeWithoutResult(status -> {
            repo.updateChecks(id, identityOk, backgroundOk, callAt);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("identityOk", identityOk);
            details.put("backgroundOk", backgroundOk);
            details.put("call", callAt != null);
            outbox.audit("coach.checked", "coach", id, details);
        });
        return repo.coach(id).orElseThrow();
    }

    /** approve, reject, suspend; « approve » also brings back a suspended coach. */
    public CoachRow decide(UUID id, String decision, String note) {
        CoachRow c = repo.coach(id).orElseThrow(ApiException::notFound);
        String next = switch (decision) {
            case "approve" -> {
                if (!"pending".equals(c.status()) && !"suspended".equals(c.status())) {
                    throw ApiException.conflict("already_decided", "Ce coach est déjà validé.");
                }
                if (!c.identityOk() || !c.backgroundOk() || c.callAt() == null) {
                    throw ApiException.badRequest("checks_missing",
                            "Vérifiez l’identité et le parcours, et notez l’échange, avant de valider.");
                }
                yield "approved";
            }
            case "reject" -> {
                if (!"pending".equals(c.status())) {
                    throw ApiException.conflict("already_decided", "Cette candidature a déjà reçu une réponse.");
                }
                yield "rejected";
            }
            case "suspend" -> {
                if (!"approved".equals(c.status())) {
                    throw ApiException.conflict("not_active", "Ce coach n’est pas actif.");
                }
                yield "suspended";
            }
            default -> throw ApiException.badRequest("unknown_decision", "Décision inconnue.");
        };
        tx.executeWithoutResult(status -> {
            repo.decide(id, next, note == null || note.isBlank() ? null : note.strip());
            outbox.add(Event.Types.COACH_STATUS_CHANGED, Map.of("userId", id, "status", next));
            outbox.audit("coach." + next, "coach", id, Map.of("previous", c.status()));
        });
        return repo.coach(id).orElseThrow();
    }

    // ---------------------------------------------------------------- the coach's own profile

    public Map<String, Object> myProfile(UUID me) {
        CoachRow c = requireCoach(me);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("coach", c);
        result.put("name", account.namesOrUnknown(List.of(me)).get(me));
        result.put("formats", formatViews(me, repo.formats(me, false), repo.reviewsOfCoach(me)));
        result.put("availability", repo.availability(me));
        return result;
    }

    public void updateProfile(UUID me, ProfileInput p) {
        requireCoach(me);
        repo.updateProfile(me, blankToNull(p.headline()), blankToNull(p.city()), blankToNull(p.bio()),
                p.languages() == null || p.languages().isEmpty() ? List.of("fr") : p.languages().stream().distinct().toList(),
                p.specialties() == null ? List.of() : p.specialties().stream().distinct().toList());
    }

    public UUID addFormat(UUID me, FormatInput f) {
        requireCoach(me);
        if (repo.formats(me, false).size() >= 12) {
            throw ApiException.badRequest("too_many_formats", "12 programmes au plus.");
        }
        return repo.addFormat(me, clean(f));
    }

    public void updateFormat(UUID me, UUID id, FormatInput f) {
        requireCoach(me);
        if (repo.updateFormat(me, id, clean(f)) == 0) {
            throw ApiException.notFound();
        }
    }

    public void deleteFormat(UUID me, UUID id) {
        requireCoach(me);
        if (repo.deleteFormat(me, id) == 0) {
            throw ApiException.notFound();
        }
    }

    public List<Window> setAvailability(UUID me, List<Window> windows) {
        requireCoach(me);
        List<Window> sorted = windows.stream()
                .sorted(Comparator.comparingInt(Window::weekday).thenComparingInt(Window::startMinute)).toList();
        for (int i = 1; i < sorted.size(); i++) {
            Window a = sorted.get(i - 1);
            Window b = sorted.get(i);
            if (a.weekday() == b.weekday() && b.startMinute() < a.endMinute()) {
                throw ApiException.badRequest("overlap", "Deux créneaux se chevauchent le même jour.");
            }
        }
        tx.executeWithoutResult(status -> repo.replaceAvailability(me, sorted));
        return repo.availability(me);
    }

    // ---------------------------------------------------------------- the directory (S47, S48)

    public List<CoachCard> directory(UUID me, String specialty, String language, Integer maxMillimes, Double minRating,
                                     String sort) {
        List<CoachRow> coaches = repo.approvedCoaches();
        List<UUID> ids = coaches.stream().map(CoachRow::userId).toList();
        Map<UUID, List<FormatRow>> formats = repo.activeFormats(ids).stream()
                .collect(Collectors.groupingBy(FormatRow::coachId));
        Map<UUID, Rating> ratings = repo.ratings(ids);
        Map<UUID, String> names = account.namesOrUnknown(ids);
        Instant now = Instant.now();
        List<CoachCard> cards = new ArrayList<>();
        for (CoachRow c : coaches) {
            List<FormatRow> own = formats.getOrDefault(c.userId(), List.of());
            if (own.isEmpty() || c.userId().equals(me)) {
                continue;
            }
            if (specialty != null && !c.specialties().contains(specialty)) {
                continue;
            }
            if (language != null && !c.languages().contains(language)) {
                continue;
            }
            int from = own.stream().mapToInt(FormatRow::priceMillimes).min().orElse(0);
            if (maxMillimes != null && from > maxMillimes) {
                continue;
            }
            Rating r = ratings.get(c.userId());
            if (minRating != null && (r == null || r.average() < minRating)) {
                continue;
            }
            int shortest = own.stream().mapToInt(FormatRow::minutes).min().orElse(60);
            OffsetDateTime next = nextSlot(c.userId(), shortest, now);
            boolean isNew = r == null || r.count() < 3;
            cards.add(new CoachCard(c.userId(), names.get(c.userId()), c.headline(), c.city(), c.job(), c.specialties(),
                    c.languages(), r == null ? null : round(r.average()), r == null ? 0 : r.count(), from, next, isNew));
        }
        Comparator<CoachCard> order = switch (sort == null ? "rating" : sort) {
            case "soonest" -> Comparator.comparing(CoachCard::nextSlot,
                    Comparator.nullsLast(Comparator.<OffsetDateTime>naturalOrder()));
            case "price" -> Comparator.comparing(CoachCard::fromMillimes,
                    Comparator.nullsLast(Comparator.<Integer>naturalOrder()));
            default -> Comparator.comparing(CoachCard::rating, Comparator.nullsLast(Comparator.<Double>reverseOrder()))
                    .thenComparing(Comparator.comparingInt(CoachCard::reviews).reversed());
        };
        cards.sort(order);
        return cards;
    }

    public CoachProfile profile(UUID coachId) {
        CoachRow c = repo.coach(coachId).orElseThrow(ApiException::notFound);
        // Read as the system: a review joins its booking, which belongs to someone else. Hidden ones stay out.
        List<ReviewRow> reviews = rls.asSystem(() -> repo.reviewsOfCoach(coachId)).stream().filter(r -> !r.hidden()).toList();
        Map<UUID, String> authors = account.namesOrUnknown(reviews.stream().map(ReviewRow::candidateId).distinct().toList());
        Rating overall = repo.ratings(List.of(coachId)).get(coachId);
        List<ReviewView> views = reviews.stream().limit(50)
                .map(r -> new ReviewView(r.bookingId(), shortName(authors.get(r.candidateId())), r.formatTitle(), r.stars(),
                        r.text(), r.reply(), r.createdAt(), false, false))
                .toList();
        return new CoachProfile(c.userId(), account.namesOrUnknown(List.of(coachId)).get(coachId), c.status(), c.headline(),
                c.city(), c.bio(), c.job(), c.experience(), c.specialties(), c.languages(),
                overall == null ? null : round(overall.average()), overall == null ? 0 : overall.count(),
                formatViews(coachId, repo.formats(coachId, true), reviews), views);
    }

    public List<OffsetDateTime> slots(UUID coachId, UUID formatId, int days) {
        CoachRow c = repo.coach(coachId).filter(x -> "approved".equals(x.status())).orElseThrow(ApiException::notFound);
        FormatRow f = repo.format(formatId).filter(x -> x.coachId().equals(c.userId()) && x.active())
                .orElseThrow(ApiException::notFound);
        Instant now = Instant.now();
        List<CoachingRepository.Busy> busy = rls.asSystem(() -> repo.busy(coachId, OffsetDateTime.now().minusDays(1),
                OffsetDateTime.now().plusDays(days + 2L)));
        return Slots.free(repo.availability(coachId), busy, f.minutes(), now, days);
    }

    private OffsetDateTime nextSlot(UUID coachId, int minutes, Instant now) {
        List<CoachingRepository.Busy> busy = rls.asSystem(() -> repo.busy(coachId, OffsetDateTime.now().minusDays(1),
                OffsetDateTime.now().plusDays(16)));
        List<OffsetDateTime> free = Slots.free(repo.availability(coachId), busy, minutes, now, 14);
        return free.isEmpty() ? null : free.getFirst();
    }

    private List<FormatView> formatViews(UUID coachId, List<FormatRow> formats, List<ReviewRow> reviews) {
        Map<UUID, List<ReviewRow>> byFormat = reviews.stream().filter(r -> r.formatId() != null && !r.hidden())
                .collect(Collectors.groupingBy(ReviewRow::formatId));
        return formats.stream().map(f -> {
            List<ReviewRow> own = byFormat.getOrDefault(f.id(), List.of());
            Double rating = own.isEmpty() ? null : round(own.stream().mapToInt(ReviewRow::stars).average().orElse(0));
            return new FormatView(f.id(), f.title(), f.description(), f.minutes(), f.sessions(), f.priceMillimes(),
                    f.active(), rating, own.size());
        }).toList();
    }

    private static FormatInput clean(FormatInput f) {
        return new FormatInput(f.title().strip(), blankToNull(f.description()), f.minutes(), f.sessions(),
                f.priceMillimes(), f.active());
    }

    /** « Firas H. »: what other candidates read under a review. */
    static String shortName(String name) {
        if (name == null || name.isBlank()) {
            return "Un client";
        }
        String[] words = name.strip().split("\\s+");
        if (words.length == 1) {
            return words[0];
        }
        return words[0] + " " + words[words.length - 1].charAt(0) + ".";
    }

    static double round(double v) {
        return Math.round(v * 10) / 10.0;
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
