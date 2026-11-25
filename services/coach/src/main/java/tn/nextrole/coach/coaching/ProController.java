package tn.nextrole.coach.coaching;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.coach.coaching.CoachingRepository.ExerciseInput;
import tn.nextrole.coach.coaching.CoachingRepository.FormatInput;
import tn.nextrole.coach.coaching.CoachingRepository.Window;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The coach's space (S40 to S59): home, public profile, formats, slots, agenda, clients, exercises
 * prepared with the AI, session reports, messages and reviews. Always the signed-in coach's own data.
 */
@RestController
@RequestMapping("/api/coach/pro")
class ProController {

    record ProfileBody(@Size(max = 120) String headline, @Size(max = 60) String city, @Size(max = 1500) String bio,
                       @Size(max = 3) List<@Pattern(regexp = "fr|ar|en") String> languages,
                       @Size(max = 6) List<@Pattern(regexp = "hr|technical|first_job|career_change|negotiation|cv_linkedin") String> specialties) {
    }

    record FormatBody(
            @NotBlank(message = "Donnez un titre.") @Size(min = 3, max = 80, message = "Entre 3 et 80 caractères.") String title,
            @Size(max = 300, message = "300 caractères au plus.") String description,
            @NotNull @Min(value = 15, message = "15 minutes au moins.") @Max(value = 180, message = "3 heures au plus.") Integer minutes,
            @Min(1) @Max(10) Integer sessions,
            @NotNull @Min(value = 1000, message = "1 DT au moins.") @Max(value = 2000000, message = "2 000 DT au plus.") Integer priceMillimes,
            Boolean active) {
    }

    record WindowBody(@NotNull @Min(1) @Max(7) Integer weekday, @NotNull @Min(0) @Max(1439) Integer startMinute,
                      @NotNull @Min(1) @Max(1440) Integer endMinute) {
    }

    record AvailabilityBody(@NotNull @Size(max = 30) List<@Valid WindowBody> windows) {
    }

    record MeetingBody(@Size(max = 300) @Pattern(regexp = "^https://\\S+$", message = "Un lien qui commence par https://") String meetingUrl) {
    }

    record ReportBody(@Size(max = 12) List<@Valid GridRow> grid, @Size(max = 800) String acquired, @Size(max = 800) String toWork,
                      @Size(max = 800) String next, @Size(max = 1200) String message, @Size(max = 4000) String notes) {
    }

    record GridRow(@NotBlank @Size(max = 200) String question, @Min(1) @Max(5) Integer answers,
                   @Min(1) @Max(5) Integer structure, @Min(1) @Max(5) Integer examples, @Size(max = 400) String note) {
    }

    record SuggestReportBody(@Size(max = 12) List<@Valid GridRow> grid, @Size(max = 4000) String notes) {
    }

    record NoteBody(@Size(max = 4000, message = "4 000 caractères au plus.") String body) {
    }

    record NewExerciseBody(@NotNull UUID candidateId, @Size(max = 120) String title) {
    }

    record ExerciseBody(
            @NotBlank(message = "Donnez un titre.") @Size(min = 3, max = 120, message = "Entre 3 et 120 caractères.") String title,
            @Size(max = 1000, message = "1 000 caractères au plus.") String instructions,
            @Size(max = 2000, message = "2 000 caractères au plus.") String companyNotes,
            @Pattern(regexp = "fr|en|tn") String language,
            Integer thinkSeconds,
            JsonNode questions,
            Boolean requiresVideo,
            LocalDate dueOn) {
    }

    record SuggestBody(@Size(max = 7) List<String> kinds, @Min(1) @Max(8) Integer count, @Pattern(regexp = "fr|en|tn") String language,
                       @Size(max = 2000) String companyNotes, @Size(max = 1000) String instructions) {
    }

    record ReplyBody(@NotBlank(message = "Écrivez votre réponse.") @Size(max = 600, message = "600 caractères au plus.") String reply) {
    }

    record MessageBody(@NotBlank(message = "Écrivez votre message.") @Size(max = 4000, message = "4 000 caractères au plus.") String body) {
    }

    private final CoachDirectory directory;
    private final BookingService bookings;
    private final ClientService clients;
    private final ExerciseService exercises;
    private final JsonMapper json;

    ProController(CoachDirectory directory, BookingService bookings, ClientService clients, ExerciseService exercises,
                  JsonMapper json) {
        this.directory = directory;
        this.bookings = bookings;
        this.clients = clients;
        this.exercises = exercises;
        this.json = json;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    @GetMapping("/home")
    Map<String, Object> home() {
        return clients.home(me());
    }

    // ---------------------------------------------------------------- profile, formats, slots

    @GetMapping("/profile")
    Map<String, Object> profile() {
        return directory.myProfile(me());
    }

    @PutMapping("/profile")
    Map<String, Object> updateProfile(@Valid @RequestBody ProfileBody body) {
        directory.updateProfile(me(), new CoachDirectory.ProfileInput(body.headline(), body.city(), body.bio(),
                body.languages(), body.specialties()));
        return directory.myProfile(me());
    }

    @PostMapping("/formats")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, UUID> addFormat(@Valid @RequestBody FormatBody body) {
        return Map.of("id", directory.addFormat(me(), format(body)));
    }

    @PutMapping("/formats/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateFormat(@PathVariable UUID id, @Valid @RequestBody FormatBody body) {
        directory.updateFormat(me(), id, format(body));
    }

    @DeleteMapping("/formats/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteFormat(@PathVariable UUID id) {
        directory.deleteFormat(me(), id);
    }

    @PutMapping("/availability")
    List<Window> availability(@Valid @RequestBody AvailabilityBody body) {
        List<Window> windows = body.windows().stream()
                .map(w -> new Window(w.weekday(), w.startMinute(), w.endMinute())).toList();
        for (Window w : windows) {
            if (w.endMinute() <= w.startMinute()) {
                throw ApiException.badRequest("bad_window", "La fin d’un créneau vient après son début.");
            }
        }
        return directory.setAvailability(me(), windows);
    }

    // ---------------------------------------------------------------- agenda and sessions

    @GetMapping("/bookings")
    List<BookingService.BookingView> agenda(@RequestParam(required = false) OffsetDateTime from,
                                            @RequestParam(required = false) OffsetDateTime to) {
        OffsetDateTime start = from != null ? from : ZonedDateTime.now(Slots.TUNIS).toLocalDate().atStartOfDay(Slots.TUNIS)
                .minusDays(7).toOffsetDateTime();
        OffsetDateTime end = to != null ? to : start.plusDays(45);
        if (end.isBefore(start) || end.isAfter(start.plusDays(100))) {
            throw ApiException.badRequest("bad_period", "Période trop longue.");
        }
        return bookings.agenda(me(), start, end);
    }

    @GetMapping("/bookings/requests")
    List<BookingService.BookingView> requests() {
        return bookings.requests(me());
    }

    @GetMapping("/bookings/{id}")
    Map<String, Object> booking(@PathVariable UUID id) {
        BookingService.BookingView view = bookings.coachView(me(), id);
        return Map.of("booking", view, "client", clients.client(me(), view.candidateId()));
    }

    @PostMapping("/bookings/{id}/confirm")
    BookingService.BookingView confirm(@PathVariable UUID id, @Valid @RequestBody MeetingBody body) {
        return bookings.confirm(me(), id, body.meetingUrl());
    }

    @PutMapping("/bookings/{id}/meeting")
    BookingService.BookingView meeting(@PathVariable UUID id, @Valid @RequestBody MeetingBody body) {
        return bookings.setMeetingUrl(me(), id, body.meetingUrl());
    }

    @PostMapping("/bookings/{id}/decline")
    BookingService.BookingView decline(@PathVariable UUID id) {
        return bookings.decline(me(), id);
    }

    @PostMapping("/bookings/{id}/done")
    BookingService.BookingView done(@PathVariable UUID id) {
        return bookings.done(me(), id);
    }

    @PutMapping("/bookings/{id}/report")
    BookingService.BookingView report(@PathVariable UUID id, @Valid @RequestBody ReportBody body) {
        ObjectNode report = json.createObjectNode();
        ArrayNode grid = report.putArray("grid");
        for (GridRow row : body.grid() == null ? List.<GridRow>of() : body.grid()) {
            ObjectNode r = grid.addObject();
            r.put("question", row.question().strip());
            r.put("answers", row.answers());
            r.put("structure", row.structure());
            r.put("examples", row.examples());
            r.put("note", CoachDirectory.blankToNull(row.note()));
        }
        for (Map.Entry<String, String> e : Map.of("acquired", nullToEmpty(body.acquired()), "toWork", nullToEmpty(body.toWork()),
                "next", nullToEmpty(body.next()), "message", nullToEmpty(body.message()), "notes", nullToEmpty(body.notes())).entrySet()) {
            report.put(e.getKey(), e.getValue().strip());
        }
        report.put("updatedAt", OffsetDateTime.now().toString());
        return bookings.saveReport(me(), id, report);
    }

    @PostMapping("/bookings/{id}/report/share")
    BookingService.BookingView shareReport(@PathVariable UUID id) {
        return bookings.shareReport(me(), id);
    }

    @PostMapping("/bookings/{id}/report/suggest")
    JsonNode suggestReport(@PathVariable UUID id, @Valid @RequestBody SuggestReportBody body) {
        JsonNode grid = json.valueToTree(body.grid() == null ? List.of() : body.grid());
        return exercises.suggestReport(me(), bookings.coachBooking(me(), id), grid, body.notes());
    }

    // ---------------------------------------------------------------- clients

    @GetMapping("/clients")
    List<Map<String, Object>> clients() {
        return clients.clients(me());
    }

    @GetMapping("/clients/{id}")
    Map<String, Object> client(@PathVariable UUID id) {
        return clients.client(me(), id);
    }

    @PutMapping("/clients/{id}/notes")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void notes(@PathVariable UUID id, @Valid @RequestBody NoteBody body) {
        clients.saveNote(me(), id, body.body());
    }

    // ---------------------------------------------------------------- exercises (S59)

    @GetMapping("/exercises")
    List<ExerciseService.ExerciseView> exercises() {
        return exercises.ofCoach(me());
    }

    @PostMapping("/exercises")
    @ResponseStatus(HttpStatus.CREATED)
    ExerciseService.ExerciseView newExercise(@Valid @RequestBody NewExerciseBody body) {
        return exercises.create(me(), body.candidateId(), body.title());
    }

    @GetMapping("/exercises/{id}")
    Map<String, Object> exercise(@PathVariable UUID id) {
        return exercises.forCoach(me(), id);
    }

    @PutMapping("/exercises/{id}")
    ExerciseService.ExerciseView updateExercise(@PathVariable UUID id, @Valid @RequestBody ExerciseBody body) {
        int think = body.thinkSeconds() == null ? 0 : body.thinkSeconds();
        if (think != 0 && think != 15 && think != 30) {
            think = 0;
        }
        return exercises.update(me(), id, new ExerciseInput(body.title(), body.instructions(), body.companyNotes(),
                body.language(), think, body.questions(), Boolean.TRUE.equals(body.requiresVideo()), body.dueOn()));
    }

    @PostMapping("/exercises/{id}/suggest")
    Map<String, Object> suggest(@PathVariable UUID id, @Valid @RequestBody SuggestBody body) {
        return Map.of("questions", exercises.suggest(me(), id, body.kinds(), body.count() == null ? 5 : body.count(),
                "en".equals(body.language()) ? "en" : "fr", body.companyNotes(), body.instructions()));
    }

    @PostMapping("/exercises/{id}/send")
    ExerciseService.ExerciseView send(@PathVariable UUID id) {
        return exercises.send(me(), id);
    }

    @DeleteMapping("/exercises/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteExercise(@PathVariable UUID id) {
        exercises.delete(me(), id);
    }

    // ---------------------------------------------------------------- messages and reviews

    @GetMapping("/messages")
    List<ClientService.ThreadView> threads() {
        return clients.threads("coach", me());
    }

    @GetMapping("/messages/unread")
    Map<String, Integer> unread() {
        return Map.of("unread", clients.unread("coach", me()));
    }

    @GetMapping("/messages/{candidateId}")
    Map<String, Object> thread(@PathVariable UUID candidateId) {
        return clients.thread("coach", me(), candidateId);
    }

    @PostMapping("/messages/{candidateId}")
    @ResponseStatus(HttpStatus.CREATED)
    CoachingRepository.MessageRow send(@PathVariable UUID candidateId, @Valid @RequestBody MessageBody body) {
        return clients.send("coach", me(), candidateId, body.body());
    }

    @GetMapping("/reviews")
    Map<String, Object> reviews() {
        return clients.coachReviews(me());
    }

    @PostMapping("/reviews/{bookingId}/reply")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reply(@PathVariable UUID bookingId, @Valid @RequestBody ReplyBody body) {
        clients.reply(me(), bookingId, body.reply());
    }

    @PostMapping("/reviews/{bookingId}/flag")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void flag(@PathVariable UUID bookingId) {
        clients.flag(me(), bookingId);
    }

    private static FormatInput format(FormatBody body) {
        return new FormatInput(body.title(), body.description(), body.minutes(), body.sessions() == null ? 1 : body.sessions(),
                body.priceMillimes(), body.active() == null || body.active());
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
