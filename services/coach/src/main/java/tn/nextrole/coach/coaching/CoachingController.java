package tn.nextrole.coach.coaching;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.coach.coaching.CoachingRepository.Application;
import tn.nextrole.coach.coaching.CoachingRepository.CoachRow;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.web.ApiException;

/**
 * The candidate's side of coaching: apply to become a coach (S56), find a coach and book (S47, S48),
 * the bookings, what is shared, the coaches' exercises and the messages (S49).
 */
@RestController
@RequestMapping("/api/coach")
class CoachingController {

    record ApplicationBody(
            @NotBlank(message = "Indiquez votre métier.") @Size(min = 2, max = 80) String job,
            @NotNull(message = "Indiquez vos années d’expérience.") @Pattern(regexp = "lt3|3to5|5to10|gt10") String experience,
            @Size(max = 6) List<@Pattern(regexp = "hr|technical|first_job|career_change|negotiation|cv_linkedin") String> specialties,
            @Size(max = 300) @Pattern(regexp = "^https://\\S+$", message = "Un lien qui commence par https://") String link,
            @NotBlank(message = "Dites ce que vous voulez transmettre.") @Size(min = 10, max = 400, message = "Entre 10 et 400 caractères.") String motivation,
            @NotNull @AssertTrue(message = "Lisez et acceptez la charte des coachs.") Boolean charter) {
    }

    record BookingBody(
            @NotNull UUID coachId,
            @NotNull UUID formatId,
            @NotNull(message = "Choisissez un créneau.") OffsetDateTime startsAt,
            @Size(max = 600, message = "600 caractères au plus.") String goal,
            Boolean shareProgress,
            Boolean shareCv,
            @Size(max = 20) List<UUID> offerIds) {
    }

    record ReviewBody(@NotNull @Min(1) @Max(5) Integer stars, @Size(max = 1000, message = "1 000 caractères au plus.") String text) {
    }

    record NextBody(@NotNull(message = "Choisissez un créneau.") OffsetDateTime startsAt) {
    }

    record ShareBody(Boolean progress, Boolean cv, @Size(max = 20) List<UUID> offerIds) {
    }

    record MessageBody(@NotBlank(message = "Écrivez votre message.") @Size(max = 4000, message = "4 000 caractères au plus.") String body) {
    }

    private final CoachDirectory directory;
    private final BookingService bookings;
    private final ClientService clients;
    private final ExerciseService exercises;

    CoachingController(CoachDirectory directory, BookingService bookings, ClientService clients, ExerciseService exercises) {
        this.directory = directory;
        this.bookings = bookings;
        this.clients = clients;
        this.exercises = exercises;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    // ---------------------------------------------------------------- become a coach

    @GetMapping("/applications/me")
    CoachRow myApplication() {
        return directory.myApplication(me()).orElseThrow(ApiException::notFound);
    }

    @PostMapping("/applications")
    @ResponseStatus(HttpStatus.CREATED)
    CoachRow apply(@Valid @RequestBody ApplicationBody body) {
        return directory.apply(me(), new Application(body.job().strip(), body.experience(),
                body.specialties() == null ? List.of() : body.specialties().stream().distinct().toList(),
                CoachDirectory.blankToNull(body.link()), body.motivation().strip()));
    }

    // ---------------------------------------------------------------- find a coach

    @GetMapping("/coaches")
    List<CoachDirectory.CoachCard> coaches(@RequestParam(required = false) String specialty,
                                           @RequestParam(required = false) String language,
                                           @RequestParam(required = false) Integer maxPrice,
                                           @RequestParam(required = false) Double minRating,
                                           @RequestParam(required = false) String sort) {
        return directory.directory(me(), blank(specialty), blank(language), maxPrice, minRating, blank(sort));
    }

    @GetMapping("/coaches/{id}")
    CoachDirectory.CoachProfile coach(@PathVariable UUID id) {
        return directory.profile(id);
    }

    @GetMapping("/coaches/{id}/slots")
    List<OffsetDateTime> slots(@PathVariable UUID id, @RequestParam UUID formatId,
                               @RequestParam(defaultValue = "14") int days) {
        return directory.slots(id, formatId, Math.max(1, Math.min(days, Slots.HORIZON_DAYS)));
    }

    // ---------------------------------------------------------------- bookings

    @PostMapping("/bookings")
    @ResponseStatus(HttpStatus.CREATED)
    BookingService.BookingView book(@Valid @RequestBody BookingBody body) {
        return bookings.book(me(), new BookingService.NewBookingInput(body.coachId(), body.formatId(), body.startsAt(),
                body.goal(), Boolean.TRUE.equals(body.shareProgress()), Boolean.TRUE.equals(body.shareCv()), body.offerIds()));
    }

    @GetMapping("/bookings")
    List<BookingService.BookingView> myBookings() {
        return bookings.mine(me());
    }

    @GetMapping("/bookings/{id}")
    BookingService.BookingView booking(@PathVariable UUID id) {
        return bookings.mineOne(me(), id);
    }

    @PostMapping("/bookings/{id}/cancel")
    BookingService.BookingView cancel(@PathVariable UUID id) {
        return bookings.cancel(me(), id);
    }

    @PostMapping("/bookings/{id}/review")
    BookingService.BookingView review(@PathVariable UUID id, @Valid @RequestBody ReviewBody body) {
        return bookings.review(me(), id, body.stars(), body.text());
    }

    @PostMapping("/bookings/{id}/next")
    @ResponseStatus(HttpStatus.CREATED)
    BookingService.BookingView next(@PathVariable UUID id, @Valid @RequestBody NextBody body) {
        return bookings.bookNext(me(), id, body.startsAt());
    }

    // ---------------------------------------------------------------- what is shared

    @GetMapping("/shares")
    List<ClientService.ShareView> shares() {
        return clients.shares(me());
    }

    @PutMapping("/shares/{coachId}")
    ClientService.ShareView share(@PathVariable UUID coachId, @Valid @RequestBody ShareBody body) {
        return clients.saveShare(me(), coachId, Boolean.TRUE.equals(body.progress()), Boolean.TRUE.equals(body.cv()),
                body.offerIds());
    }

    // ---------------------------------------------------------------- the coaches' exercises

    @GetMapping("/exercises")
    List<ExerciseService.ExerciseView> myExercises() {
        return exercises.ofCandidate(me());
    }

    @PostMapping("/exercises/{id}/start")
    Map<String, UUID> start(@PathVariable UUID id) {
        return exercises.start(me(), id);
    }

    @PostMapping("/exercises/{id}/decline")
    ExerciseService.ExerciseView decline(@PathVariable UUID id) {
        return exercises.decline(me(), id);
    }

    // ---------------------------------------------------------------- messages

    @GetMapping("/messages")
    List<ClientService.ThreadView> threads() {
        return clients.threads("candidate", me());
    }

    @GetMapping("/messages/unread")
    Map<String, Integer> unread() {
        return Map.of("unread", clients.unread("candidate", me()));
    }

    @GetMapping("/messages/{coachId}")
    Map<String, Object> thread(@PathVariable UUID coachId) {
        return clients.thread("candidate", me(), coachId);
    }

    @PostMapping("/messages/{coachId}")
    @ResponseStatus(HttpStatus.CREATED)
    CoachingRepository.MessageRow send(@PathVariable UUID coachId, @Valid @RequestBody MessageBody body) {
        return clients.send("candidate", me(), coachId, body.body());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() || "all".equals(s) ? null : s;
    }
}
