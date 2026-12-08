package tn.nextrole.coach.coaching;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SQL on the coaching tables. Row-level security keeps each person to what is theirs; the services
 * switch to the system actor only for their own checks (a coach's busy hours, a shared progress).
 */
@Repository
public class CoachingRepository {

    public record CoachRow(UUID userId, String status, String job, String experience, List<String> specialties,
                           String link, String motivation, OffsetDateTime charterAt, boolean identityOk,
                           boolean backgroundOk, OffsetDateTime callAt, String decisionNote, OffsetDateTime decidedAt,
                           String headline, String city, String bio, List<String> languages, OffsetDateTime appliedAt) {
    }

    public record Application(String job, String experience, List<String> specialties, String link, String motivation) {
    }

    public record FormatRow(UUID id, UUID coachId, String title, String description, int minutes, int sessions,
                            int priceMillimes, boolean active) {
    }

    public record FormatInput(String title, String description, int minutes, int sessions, int priceMillimes,
                              boolean active) {
    }

    public record Window(int weekday, int startMinute, int endMinute) {
    }

    public record Busy(OffsetDateTime startsAt, int minutes) {
    }

    public record BookingRow(UUID id, UUID coachId, UUID candidateId, UUID formatId, String formatTitle, int minutes,
                             int priceMillimes, UUID programId, int sessionNumber, int sessions,
                             OffsetDateTime startsAt, String goal, String status, UUID orderId, OffsetDateTime paidAt,
                             OffsetDateTime confirmedAt, OffsetDateTime cancelledAt, String meetingUrl, JsonNode report,
                             OffsetDateTime reportSharedAt, JsonNode dispute, OffsetDateTime createdAt) {

        /** The paid booking of a program: itself for a single session or a first session. */
        public UUID programRoot() {
            return programId == null ? id : programId;
        }
    }

    public record NewBooking(UUID coachId, UUID candidateId, FormatRow format, OffsetDateTime startsAt, String goal) {
    }

    public record ShareRow(UUID coachId, UUID candidateId, boolean progress, List<UUID> offerIds, boolean cv,
                           OffsetDateTime updatedAt) {

        public static ShareRow none(UUID coachId, UUID candidateId) {
            return new ShareRow(coachId, candidateId, false, List.of(), false, null);
        }

        public boolean any() {
            return progress || cv || !offerIds.isEmpty();
        }
    }

    public record ExerciseRow(UUID id, UUID coachId, UUID candidateId, String title, String instructions,
                              String companyNotes, String language, int thinkSeconds, JsonNode questions,
                              boolean requiresVideo, LocalDate dueOn, String status, OffsetDateTime sentAt,
                              UUID sessionId, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    public record ExerciseInput(String title, String instructions, String companyNotes, String language,
                                int thinkSeconds, JsonNode questions, boolean requiresVideo, LocalDate dueOn) {
    }

    public record MessageRow(UUID id, UUID senderId, String body, OffsetDateTime createdAt, OffsetDateTime readAt) {
    }

    /** A conversation, seen by one of its two people: unread counts the other person's messages. */
    public record ThreadRow(UUID coachId, UUID candidateId, String lastBody, UUID lastSender, OffsetDateTime lastAt,
                            int unread) {
    }

    public record ReviewRow(UUID bookingId, UUID coachId, UUID candidateId, int stars, String text, String reply,
                            OffsetDateTime repliedAt, boolean flagged, boolean hidden, OffsetDateTime createdAt,
                            String formatTitle, UUID formatId) {
    }

    public record Rating(double average, int count) {
    }

    /** Bookings that hold a slot. */
    static final String ACTIVE = "('awaiting_payment', 'requested', 'confirmed')";

    private static final String COACH = "user_id, status, job, experience, specialties, link, motivation, charter_at,"
            + " identity_ok, background_ok, call_at, decision_note, decided_at, headline, city, bio, languages, applied_at";
    private static final String FORMAT = "id, coach_id, title, description, minutes, sessions, price_millimes, active";
    private static final String BOOKING = "id, coach_id, candidate_id, format_id, format_title, minutes, price_millimes,"
            + " program_id, session_number, sessions, starts_at, goal, status, order_id, paid_at, confirmed_at,"
            + " cancelled_at, meeting_url, report::text as report, report_shared_at, dispute::text as dispute, created_at";
    private static final String EXERCISE = "id, coach_id, candidate_id, title, instructions, company_notes, language,"
            + " think_seconds, questions::text as questions, requires_video, due_on, status, sent_at, session_id,"
            + " created_at, updated_at";
    private static final String REVIEW = "r.booking_id, r.coach_id, r.candidate_id, r.stars, r.text, r.reply, r.replied_at,"
            + " r.flagged, r.hidden, r.created_at, b.format_title, b.format_id";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    CoachingRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // ---------------------------------------------------------------- coaches

    public Optional<CoachRow> coach(UUID userId) {
        return jdbc.sql("select " + COACH + " from coach.coaches where user_id = ?").param(userId)
                .query(this::coachRow).optional();
    }

    List<CoachRow> coachesByStatus(String status) {
        return jdbc.sql("select " + COACH + " from coach.coaches where status = ? order by applied_at limit 500")
                .param(status).query(this::coachRow).list();
    }

    Map<String, Integer> coachCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String s : List.of("pending", "approved", "rejected", "suspended")) {
            counts.put(s, 0);
        }
        jdbc.sql("select status, count(*) as n from coach.coaches group by status")
                .query((rs, n) -> counts.put(rs.getString("status"), rs.getInt("n"))).list();
        return counts;
    }

    void apply(UUID userId, Application a) {
        jdbc.sql("""
                        insert into coach.coaches (user_id, job, experience, specialties, link, motivation, charter_at)
                        values (?, ?, ?, cast(? as text[]), ?, ?, now())""")
                .params(userId, a.job(), a.experience(), a.specialties().toArray(String[]::new), a.link(), a.motivation())
                .update();
    }

    /** A new application after a refusal: the check starts again (run as the system). */
    void reapply(UUID userId, Application a) {
        jdbc.sql("""
                        update coach.coaches set status = 'pending', job = ?, experience = ?, specialties = cast(? as text[]),
                               link = ?, motivation = ?, charter_at = now(), identity_ok = false, background_ok = false,
                               call_at = null, decision_note = null, decided_at = null, applied_at = now()
                        where user_id = ? and status = 'rejected'""")
                .params(a.job(), a.experience(), a.specialties().toArray(String[]::new), a.link(), a.motivation(), userId)
                .update();
    }

    int updateChecks(UUID userId, boolean identityOk, boolean backgroundOk, OffsetDateTime callAt) {
        return jdbc.sql("update coach.coaches set identity_ok = ?, background_ok = ?, call_at = ? where user_id = ?")
                .params(identityOk, backgroundOk, callAt, userId).update();
    }

    int decide(UUID userId, String status, String note) {
        return jdbc.sql("update coach.coaches set status = ?, decision_note = ?, decided_at = now() where user_id = ?")
                .params(status, note, userId).update();
    }

    int updateProfile(UUID userId, String headline, String city, String bio, List<String> languages,
                      List<String> specialties) {
        return jdbc.sql("""
                        update coach.coaches set headline = ?, city = ?, bio = ?, languages = cast(? as text[]),
                               specialties = cast(? as text[])
                        where user_id = ?""")
                .params(headline, city, bio, languages.toArray(String[]::new), specialties.toArray(String[]::new), userId)
                .update();
    }

    List<CoachRow> approvedCoaches() {
        return jdbc.sql("select " + COACH + " from coach.coaches where status = 'approved' order by applied_at limit 300")
                .query(this::coachRow).list();
    }

    // ---------------------------------------------------------------- formats and slots

    List<FormatRow> formats(UUID coachId, boolean activeOnly) {
        return jdbc.sql("select " + FORMAT + " from coach.formats where coach_id = ?"
                        + (activeOnly ? " and active" : "") + " order by price_millimes, created_at")
                .param(coachId).query(this::formatRow).list();
    }

    List<FormatRow> activeFormats(List<UUID> coachIds) {
        if (coachIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select " + FORMAT + " from coach.formats where active and coach_id = any(?) order by price_millimes")
                .param(coachIds.toArray(UUID[]::new)).query(this::formatRow).list();
    }

    Optional<FormatRow> format(UUID id) {
        return jdbc.sql("select " + FORMAT + " from coach.formats where id = ?").param(id).query(this::formatRow).optional();
    }

    UUID addFormat(UUID coachId, FormatInput f) {
        return jdbc.sql("""
                        insert into coach.formats (coach_id, title, description, minutes, sessions, price_millimes, active)
                        values (?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(coachId, f.title(), f.description(), f.minutes(), f.sessions(), f.priceMillimes(), f.active())
                .query(UUID.class).single();
    }

    int updateFormat(UUID coachId, UUID id, FormatInput f) {
        return jdbc.sql("""
                        update coach.formats set title = ?, description = ?, minutes = ?, sessions = ?, price_millimes = ?,
                               active = ?
                        where id = ? and coach_id = ?""")
                .params(f.title(), f.description(), f.minutes(), f.sessions(), f.priceMillimes(), f.active(), id, coachId)
                .update();
    }

    int deleteFormat(UUID coachId, UUID id) {
        return jdbc.sql("delete from coach.formats where id = ? and coach_id = ?").params(id, coachId).update();
    }

    List<Window> availability(UUID coachId) {
        return jdbc.sql("select weekday, start_minute, end_minute from coach.availability where coach_id = ? order by weekday, start_minute")
                .param(coachId)
                .query((rs, n) -> new Window(rs.getInt("weekday"), rs.getInt("start_minute"), rs.getInt("end_minute")))
                .list();
    }

    void replaceAvailability(UUID coachId, List<Window> windows) {
        jdbc.sql("delete from coach.availability where coach_id = ?").param(coachId).update();
        for (Window w : windows) {
            jdbc.sql("insert into coach.availability (coach_id, weekday, start_minute, end_minute) values (?, ?, ?, ?)")
                    .params(coachId, w.weekday(), w.startMinute(), w.endMinute()).update();
        }
    }

    /** The hours a coach is taken; read as the system, since the bookings belong to other candidates. */
    List<Busy> busy(UUID coachId, OffsetDateTime from, OffsetDateTime to) {
        return jdbc.sql("select starts_at, minutes from coach.bookings where coach_id = ? and status in " + ACTIVE
                        + " and starts_at < ? and starts_at + make_interval(mins => minutes) > ?")
                .params(coachId, to, from)
                .query((rs, n) -> new Busy(rs.getObject("starts_at", OffsetDateTime.class), rs.getInt("minutes")))
                .list();
    }

    /** One booking at a time per coach, until the transaction ends. */
    void lockCoach(UUID coachId) {
        jdbc.sql("select 1 from (select pg_advisory_xact_lock(hashtextextended(cast(? as text), 0))) l")
                .param(coachId).query(Integer.class).single();
    }

    // ---------------------------------------------------------------- bookings

    public Optional<BookingRow> booking(UUID id) {
        return jdbc.sql("select " + BOOKING + " from coach.bookings where id = ?").param(id).query(this::bookingRow).optional();
    }

    List<BookingRow> bookingsOfCandidate(UUID candidateId) {
        return jdbc.sql("select " + BOOKING + " from coach.bookings where candidate_id = ? order by starts_at desc limit 300")
                .param(candidateId).query(this::bookingRow).list();
    }

    /** The coach's paid sessions over a period (the agenda). */
    List<BookingRow> bookingsOfCoach(UUID coachId, OffsetDateTime from, OffsetDateTime to) {
        return jdbc.sql("select " + BOOKING + " from coach.bookings where coach_id = ? and starts_at >= ? and starts_at < ?"
                        + " and status not in ('awaiting_payment', 'expired') order by starts_at")
                .params(coachId, from, to).query(this::bookingRow).list();
    }

    List<BookingRow> bookingsOfCoachByStatus(UUID coachId, String status) {
        return jdbc.sql("select " + BOOKING + " from coach.bookings where coach_id = ? and status = ? order by starts_at")
                .params(coachId, status).query(this::bookingRow).list();
    }

    List<BookingRow> bookingsBetween(UUID coachId, UUID candidateId) {
        return jdbc.sql("select " + BOOKING + " from coach.bookings where coach_id = ? and candidate_id = ?"
                        + " and status <> 'awaiting_payment' and paid_at is not null order by starts_at")
                .params(coachId, candidateId).query(this::bookingRow).list();
    }

    List<BookingRow> program(UUID rootId) {
        return jdbc.sql("select " + BOOKING + " from coach.bookings where id = ? or program_id = ? order by session_number")
                .params(rootId, rootId).query(this::bookingRow).list();
    }

    /** A candidate who paid for at least one session with this coach. */
    boolean isClient(UUID coachId, UUID candidateId) {
        return jdbc.sql("select exists (select 1 from coach.bookings where coach_id = ? and candidate_id = ? and paid_at is not null)")
                .params(coachId, candidateId).query(Boolean.class).single();
    }

    UUID insertBooking(NewBooking b) {
        FormatRow f = b.format();
        return jdbc.sql("""
                        insert into coach.bookings (coach_id, candidate_id, format_id, format_title, minutes, price_millimes,
                                                    sessions, starts_at, goal)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(b.coachId(), b.candidateId(), f.id(), f.title(), f.minutes(), f.priceMillimes(), f.sessions(),
                        b.startsAt(), b.goal())
                .query(UUID.class).single();
    }

    /** The next session of a paid program: no new payment (run as the system). */
    UUID insertProgramSession(BookingRow root, int sessionNumber, OffsetDateTime startsAt) {
        return jdbc.sql("""
                        insert into coach.bookings (coach_id, candidate_id, format_id, format_title, minutes, price_millimes,
                                                    program_id, session_number, sessions, starts_at, goal, status, order_id, paid_at)
                        values (?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?, 'requested', ?, ?) returning id""")
                .params(root.coachId(), root.candidateId(), root.formatId(), root.formatTitle(), root.minutes(), root.id(),
                        sessionNumber, root.sessions(), startsAt, root.goal(), root.orderId(), root.paidAt())
                .query(UUID.class).single();
    }

    int markPaid(UUID id, UUID orderId, OffsetDateTime paidAt) {
        return jdbc.sql("update coach.bookings set status = 'requested', order_id = ?, paid_at = ? where id = ? and status = 'awaiting_payment'")
                .params(orderId, paidAt, id).update();
    }

    int confirm(UUID id, String meetingUrl) {
        return jdbc.sql("update coach.bookings set status = 'confirmed', confirmed_at = now(), meeting_url = ? where id = ? and status = 'requested'")
                .params(meetingUrl, id).update();
    }

    int setMeetingUrl(UUID id, String meetingUrl) {
        return jdbc.sql("update coach.bookings set meeting_url = ? where id = ? and status = 'confirmed'")
                .params(meetingUrl, id).update();
    }

    int decline(UUID id) {
        return jdbc.sql("update coach.bookings set status = 'declined', cancelled_at = now() where id = ? and status in ('requested', 'confirmed')")
                .param(id).update();
    }

    int done(UUID id) {
        return jdbc.sql("update coach.bookings set status = 'done' where id = ? and status = 'confirmed' and starts_at < now()")
                .param(id).update();
    }

    int cancel(UUID id) {
        return jdbc.sql("update coach.bookings set status = 'cancelled', cancelled_at = now() where id = ? and status in " + ACTIVE)
                .param(id).update();
    }

    /** A closed account, as coach or candidate: its sessions to come are cancelled (run as the system). */
    List<BookingRow> cancelOpenOf(UUID userId) {
        return jdbc.sql("update coach.bookings set status = 'cancelled', cancelled_at = now()"
                        + " where (coach_id = ? or candidate_id = ?) and status in " + ACTIVE + " returning " + BOOKING)
                .params(userId, userId).query(this::bookingRow).list();
    }

    /** The next sessions of a program go with its first one (run as the system). */
    int cancelFollowUps(UUID rootId) {
        return jdbc.sql("update coach.bookings set status = 'cancelled', cancelled_at = now() where program_id = ? and status in " + ACTIVE)
                .param(rootId).update();
    }

    int saveReport(UUID id, JsonNode report) {
        return jdbc.sql("update coach.bookings set report = cast(? as jsonb) where id = ? and status in ('confirmed', 'done')")
                .params(json.writeValueAsString(report), id).update();
    }

    int shareReport(UUID id) {
        return jdbc.sql("update coach.bookings set report_shared_at = now() where id = ? and report is not null and status in ('confirmed', 'done')")
                .param(id).update();
    }

    /** Not paid in time: the slot is free again (run as the system). */
    List<UUID> expireUnpaid(OffsetDateTime createdBefore) {
        return jdbc.sql("update coach.bookings set status = 'expired' where status = 'awaiting_payment' and created_at < ? returning id")
                .param(createdBefore).query(UUID.class).list();
    }

    /** Paid but not confirmed in time, or the hour has passed: refunded (run as the system). */
    List<BookingRow> expireUnconfirmed(OffsetDateTime paidBefore) {
        return jdbc.sql("update coach.bookings set status = 'expired' where status = 'requested' and (paid_at < ? or starts_at < now())"
                        + " returning " + BOOKING)
                .param(paidBefore).query(this::bookingRow).list();
    }

    /** Clients of a coach: the people with a paid booking, their sessions and what comes next. */
    List<ClientLine> clients(UUID coachId) {
        return jdbc.sql("""
                        select candidate_id,
                               count(*) filter (where status = 'done') as done,
                               count(*) filter (where status in ('requested', 'confirmed', 'done', 'disputed')) as booked,
                               bool_or(status = 'requested') as pending,
                               min(starts_at) filter (where status in ('requested', 'confirmed') and starts_at > now()) as next_at,
                               min(starts_at) as first_at,
                               max(starts_at) as last_at,
                               (array_agg(format_title order by starts_at desc))[1] as last_format
                        from coach.bookings
                        where coach_id = ? and paid_at is not null
                        group by candidate_id
                        order by max(starts_at) desc
                        limit 500""")
                .param(coachId)
                .query((rs, n) -> new ClientLine(rs.getObject("candidate_id", UUID.class), rs.getInt("done"),
                        rs.getInt("booked"), rs.getBoolean("pending"), rs.getObject("next_at", OffsetDateTime.class),
                        rs.getObject("first_at", OffsetDateTime.class), rs.getObject("last_at", OffsetDateTime.class),
                        rs.getString("last_format")))
                .list();
    }

    public record ClientLine(UUID candidateId, int done, int booked, boolean pending, OffsetDateTime nextAt,
                             OffsetDateTime firstAt, OffsetDateTime lastAt, String lastFormat) {
    }

    /** Paid this month, for the coach's home (the net comes after the commission). */
    long paidSince(UUID coachId, OffsetDateTime since) {
        return jdbc.sql("select coalesce(sum(price_millimes), 0) from coach.bookings where coach_id = ? and paid_at >= ?"
                        + " and status in ('requested', 'confirmed', 'done')")
                .params(coachId, since).query(Long.class).single();
    }

    // ---------------------------------------------------------------- shares and notes

    ShareRow share(UUID coachId, UUID candidateId) {
        return jdbc.sql("select coach_id, candidate_id, progress, offer_ids, cv, updated_at from coach.shares where coach_id = ? and candidate_id = ?")
                .params(coachId, candidateId).query(this::shareRow).optional()
                .orElse(ShareRow.none(coachId, candidateId));
    }

    List<ShareRow> sharesOfCandidate(UUID candidateId) {
        return jdbc.sql("select coach_id, candidate_id, progress, offer_ids, cv, updated_at from coach.shares where candidate_id = ?")
                .param(candidateId).query(this::shareRow).list();
    }

    List<ShareRow> sharesOfCoach(UUID coachId) {
        return jdbc.sql("select coach_id, candidate_id, progress, offer_ids, cv, updated_at from coach.shares where coach_id = ?")
                .param(coachId).query(this::shareRow).list();
    }

    void saveShare(UUID coachId, UUID candidateId, boolean progress, List<UUID> offerIds, boolean cv) {
        jdbc.sql("""
                        insert into coach.shares (coach_id, candidate_id, progress, offer_ids, cv, updated_at)
                        values (?, ?, ?, ?, ?, now())
                        on conflict (coach_id, candidate_id) do update
                            set progress = excluded.progress, offer_ids = excluded.offer_ids, cv = excluded.cv, updated_at = now()""")
                .params(coachId, candidateId, progress, offerIds.toArray(UUID[]::new), cv).update();
    }

    String note(UUID coachId, UUID candidateId) {
        return jdbc.sql("select body from coach.notes where coach_id = ? and candidate_id = ?")
                .params(coachId, candidateId).query(String.class).optional().orElse("");
    }

    void saveNote(UUID coachId, UUID candidateId, String body) {
        jdbc.sql("""
                        insert into coach.notes (coach_id, candidate_id, body, updated_at) values (?, ?, ?, now())
                        on conflict (coach_id, candidate_id) do update set body = excluded.body, updated_at = now()""")
                .params(coachId, candidateId, body).update();
    }

    // ---------------------------------------------------------------- exercises

    Optional<ExerciseRow> exercise(UUID id) {
        return jdbc.sql("select " + EXERCISE + " from coach.exercises where id = ?").param(id).query(this::exerciseRow).optional();
    }

    List<ExerciseRow> exercisesOfCoach(UUID coachId) {
        return jdbc.sql("select " + EXERCISE + " from coach.exercises where coach_id = ? order by updated_at desc limit 300")
                .param(coachId).query(this::exerciseRow).list();
    }

    List<ExerciseRow> exercisesOfCandidate(UUID candidateId) {
        return jdbc.sql("select " + EXERCISE + " from coach.exercises where candidate_id = ? and status <> 'draft'"
                        + " order by sent_at desc limit 300")
                .param(candidateId).query(this::exerciseRow).list();
    }

    UUID createExercise(UUID coachId, UUID candidateId, String title) {
        return jdbc.sql("insert into coach.exercises (coach_id, candidate_id, title) values (?, ?, ?) returning id")
                .params(coachId, candidateId, title).query(UUID.class).single();
    }

    int updateExercise(UUID id, ExerciseInput e) {
        return jdbc.sql("""
                        update coach.exercises set title = ?, instructions = ?, company_notes = ?, language = ?, think_seconds = ?,
                               questions = cast(? as jsonb), requires_video = ?, due_on = ?, updated_at = now()
                        where id = ? and status = 'draft'""")
                .params(e.title(), e.instructions(), e.companyNotes(), e.language(), e.thinkSeconds(),
                        json.writeValueAsString(e.questions()), e.requiresVideo(), e.dueOn(), id)
                .update();
    }

    int sendExercise(UUID id) {
        return jdbc.sql("update coach.exercises set status = 'sent', sent_at = now(), updated_at = now() where id = ? and status = 'draft'")
                .param(id).update();
    }

    int startExercise(UUID id, UUID sessionId) {
        return jdbc.sql("update coach.exercises set status = 'started', session_id = ?, updated_at = now() where id = ? and status = 'sent'")
                .params(sessionId, id).update();
    }

    int declineExercise(UUID id) {
        return jdbc.sql("update coach.exercises set status = 'declined', updated_at = now() where id = ? and status = 'sent'")
                .param(id).update();
    }

    int deleteExercise(UUID coachId, UUID id) {
        return jdbc.sql("delete from coach.exercises where id = ? and coach_id = ? and status in ('draft', 'sent', 'declined')")
                .params(id, coachId).update();
    }

    // ---------------------------------------------------------------- messages

    /** The conversations of one person; {@code side} is the column that holds them. */
    List<ThreadRow> threads(String side, UUID me) {
        String column = "coach".equals(side) ? "coach_id" : "candidate_id";
        return jdbc.sql("""
                        select distinct on (coach_id, candidate_id) coach_id, candidate_id, body, sender_id, created_at,
                               count(*) filter (where sender_id <> ? and read_at is null) over (partition by coach_id, candidate_id) as unread
                        from coach.messages
                        where %s = ?
                        order by coach_id, candidate_id, created_at desc""".formatted(column))
                .params(me, me)
                .query((rs, n) -> new ThreadRow(rs.getObject("coach_id", UUID.class), rs.getObject("candidate_id", UUID.class),
                        rs.getString("body"), rs.getObject("sender_id", UUID.class),
                        rs.getObject("created_at", OffsetDateTime.class), rs.getInt("unread")))
                .list();
    }

    List<MessageRow> messages(UUID coachId, UUID candidateId) {
        return jdbc.sql("""
                        select id, sender_id, body, created_at, read_at from (
                            select * from coach.messages where coach_id = ? and candidate_id = ? order by created_at desc limit 300
                        ) m order by created_at""")
                .params(coachId, candidateId)
                .query((rs, n) -> new MessageRow(rs.getObject("id", UUID.class), rs.getObject("sender_id", UUID.class),
                        rs.getString("body"), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("read_at", OffsetDateTime.class)))
                .list();
    }

    void markRead(UUID coachId, UUID candidateId, UUID reader) {
        jdbc.sql("update coach.messages set read_at = now() where coach_id = ? and candidate_id = ? and sender_id <> ? and read_at is null")
                .params(coachId, candidateId, reader).update();
    }

    /** The other side already has a message from this sender that they have not read. */
    boolean unreadFrom(UUID coachId, UUID candidateId, UUID senderId) {
        return jdbc.sql("select exists (select 1 from coach.messages where coach_id = ? and candidate_id = ? and sender_id = ? and read_at is null)")
                .params(coachId, candidateId, senderId).query(Boolean.class).single();
    }

    UUID send(UUID coachId, UUID candidateId, UUID senderId, String body) {
        return jdbc.sql("insert into coach.messages (coach_id, candidate_id, sender_id, body) values (?, ?, ?, ?) returning id")
                .params(coachId, candidateId, senderId, body).query(UUID.class).single();
    }

    boolean threadExists(UUID coachId, UUID candidateId) {
        return jdbc.sql("select exists (select 1 from coach.messages where coach_id = ? and candidate_id = ?)")
                .params(coachId, candidateId).query(Boolean.class).single();
    }

    int unread(String side, UUID me) {
        String column = "coach".equals(side) ? "coach_id" : "candidate_id";
        return jdbc.sql("select count(*) from coach.messages where %s = ? and sender_id <> ? and read_at is null".formatted(column))
                .params(me, me).query(Integer.class).single();
    }

    // ---------------------------------------------------------------- reviews

    Optional<ReviewRow> review(UUID bookingId) {
        return jdbc.sql("select " + REVIEW + " from coach.reviews r join coach.bookings b on b.id = r.booking_id where r.booking_id = ?")
                .param(bookingId).query(this::reviewRow).optional();
    }

    List<ReviewRow> reviewsOfCoach(UUID coachId) {
        return jdbc.sql("select " + REVIEW + " from coach.reviews r join coach.bookings b on b.id = r.booking_id"
                        + " where r.coach_id = ? order by r.created_at desc limit 500")
                .param(coachId).query(this::reviewRow).list();
    }

    List<ReviewRow> reviewsByCandidate(UUID candidateId) {
        return jdbc.sql("select " + REVIEW + " from coach.reviews r join coach.bookings b on b.id = r.booking_id"
                        + " where r.candidate_id = ? order by r.created_at desc")
                .param(candidateId).query(this::reviewRow).list();
    }

    List<ReviewRow> flaggedReviews() {
        return jdbc.sql("select " + REVIEW + " from coach.reviews r join coach.bookings b on b.id = r.booking_id"
                        + " where r.flagged order by r.created_at limit 200")
                .query(this::reviewRow).list();
    }

    void addReview(BookingRow booking, int stars, String text) {
        jdbc.sql("insert into coach.reviews (booking_id, coach_id, candidate_id, stars, text) values (?, ?, ?, ?, ?)")
                .params(booking.id(), booking.coachId(), booking.candidateId(), stars, text).update();
    }

    int reply(UUID coachId, UUID bookingId, String reply) {
        return jdbc.sql("update coach.reviews set reply = ?, replied_at = now() where booking_id = ? and coach_id = ? and reply is null")
                .params(reply, bookingId, coachId).update();
    }

    int flag(UUID coachId, UUID bookingId) {
        return jdbc.sql("update coach.reviews set flagged = true where booking_id = ? and coach_id = ? and not hidden")
                .params(bookingId, coachId).update();
    }

    int moderate(UUID bookingId, boolean hide) {
        return jdbc.sql("update coach.reviews set flagged = false, hidden = ? where booking_id = ?")
                .params(hide, bookingId).update();
    }

    /** Average stars of the visible reviews, by coach. */
    Map<UUID, Rating> ratings(List<UUID> coachIds) {
        Map<UUID, Rating> ratings = new LinkedHashMap<>();
        if (coachIds.isEmpty()) {
            return ratings;
        }
        jdbc.sql("select coach_id, avg(stars) as average, count(*) as n from coach.reviews where not hidden and coach_id = any(?) group by coach_id")
                .param(coachIds.toArray(UUID[]::new))
                .query((rs, n) -> ratings.put(rs.getObject("coach_id", UUID.class),
                        new Rating(rs.getDouble("average"), rs.getInt("n"))))
                .list();
        return ratings;
    }

    int flaggedCount() {
        return jdbc.sql("select count(*) from coach.reviews where flagged").query(Integer.class).single();
    }

    // ---------------------------------------------------------------- a deleted account

    /** Everything about a person goes, except the money records of their bookings, emptied of their words. */
    public void deleteEverythingOf(UUID userId) {
        jdbc.sql("delete from coach.messages where coach_id = ? or candidate_id = ?").params(userId, userId).update();
        jdbc.sql("delete from coach.shares where coach_id = ? or candidate_id = ?").params(userId, userId).update();
        jdbc.sql("delete from coach.notes where coach_id = ? or candidate_id = ?").params(userId, userId).update();
        jdbc.sql("delete from coach.exercises where coach_id = ? or candidate_id = ?").params(userId, userId).update();
        jdbc.sql("delete from coach.reviews where candidate_id = ?").param(userId).update();
        jdbc.sql("update coach.bookings set goal = null, report = null where candidate_id = ?").param(userId).update();
        jdbc.sql("delete from coach.formats where coach_id = ?").param(userId).update();
        jdbc.sql("delete from coach.availability where coach_id = ?").param(userId).update();
        jdbc.sql("""
                        update coach.coaches set status = case when status = 'approved' then 'suspended' else status end,
                               headline = null, bio = null, city = null, link = null, motivation = 'Compte supprimé.'
                        where user_id = ?""")
                .param(userId).update();
    }

    // ---------------------------------------------------------------- rows

    private CoachRow coachRow(ResultSet rs, int n) throws SQLException {
        return new CoachRow(rs.getObject("user_id", UUID.class), rs.getString("status"), rs.getString("job"),
                rs.getString("experience"), strings(rs.getArray("specialties")), rs.getString("link"),
                rs.getString("motivation"), rs.getObject("charter_at", OffsetDateTime.class), rs.getBoolean("identity_ok"),
                rs.getBoolean("background_ok"), rs.getObject("call_at", OffsetDateTime.class),
                rs.getString("decision_note"), rs.getObject("decided_at", OffsetDateTime.class), rs.getString("headline"),
                rs.getString("city"), rs.getString("bio"), strings(rs.getArray("languages")),
                rs.getObject("applied_at", OffsetDateTime.class));
    }

    private FormatRow formatRow(ResultSet rs, int n) throws SQLException {
        return new FormatRow(rs.getObject("id", UUID.class), rs.getObject("coach_id", UUID.class), rs.getString("title"),
                rs.getString("description"), rs.getInt("minutes"), rs.getInt("sessions"), rs.getInt("price_millimes"),
                rs.getBoolean("active"));
    }

    private BookingRow bookingRow(ResultSet rs, int n) throws SQLException {
        return new BookingRow(rs.getObject("id", UUID.class), rs.getObject("coach_id", UUID.class),
                rs.getObject("candidate_id", UUID.class), rs.getObject("format_id", UUID.class),
                rs.getString("format_title"), rs.getInt("minutes"), rs.getInt("price_millimes"),
                rs.getObject("program_id", UUID.class), rs.getInt("session_number"), rs.getInt("sessions"),
                rs.getObject("starts_at", OffsetDateTime.class), rs.getString("goal"), rs.getString("status"),
                rs.getObject("order_id", UUID.class), rs.getObject("paid_at", OffsetDateTime.class),
                rs.getObject("confirmed_at", OffsetDateTime.class), rs.getObject("cancelled_at", OffsetDateTime.class),
                rs.getString("meeting_url"), tree(rs.getString("report")),
                rs.getObject("report_shared_at", OffsetDateTime.class), tree(rs.getString("dispute")),
                rs.getObject("created_at", OffsetDateTime.class));
    }

    private ShareRow shareRow(ResultSet rs, int n) throws SQLException {
        Array ids = rs.getArray("offer_ids");
        List<UUID> offers = ids == null ? List.of() : Arrays.stream((Object[]) ids.getArray()).map(o -> (UUID) o).toList();
        return new ShareRow(rs.getObject("coach_id", UUID.class), rs.getObject("candidate_id", UUID.class),
                rs.getBoolean("progress"), offers, rs.getBoolean("cv"), rs.getObject("updated_at", OffsetDateTime.class));
    }

    private ExerciseRow exerciseRow(ResultSet rs, int n) throws SQLException {
        return new ExerciseRow(rs.getObject("id", UUID.class), rs.getObject("coach_id", UUID.class),
                rs.getObject("candidate_id", UUID.class), rs.getString("title"), rs.getString("instructions"),
                rs.getString("company_notes"), rs.getString("language"), rs.getInt("think_seconds"),
                tree(rs.getString("questions")), rs.getBoolean("requires_video"), rs.getObject("due_on", LocalDate.class),
                rs.getString("status"), rs.getObject("sent_at", OffsetDateTime.class),
                rs.getObject("session_id", UUID.class), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    private ReviewRow reviewRow(ResultSet rs, int n) throws SQLException {
        return new ReviewRow(rs.getObject("booking_id", UUID.class), rs.getObject("coach_id", UUID.class),
                rs.getObject("candidate_id", UUID.class), rs.getInt("stars"), rs.getString("text"), rs.getString("reply"),
                rs.getObject("replied_at", OffsetDateTime.class), rs.getBoolean("flagged"), rs.getBoolean("hidden"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getString("format_title"),
                rs.getObject("format_id", UUID.class));
    }

    private JsonNode tree(String text) {
        return text == null ? null : json.readTree(text);
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.stream((Object[]) array.getArray()).map(String::valueOf).toList();
    }
}
