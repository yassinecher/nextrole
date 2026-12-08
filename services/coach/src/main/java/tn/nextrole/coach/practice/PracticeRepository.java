package tn.nextrole.coach.practice;

import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.Outbox;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SQL on the practice tables. Row-level security keeps each candidate to their own rows. */
@Repository
class PracticeRepository {

    record SessionRow(UUID id, UUID userId, String source, String title, UUID offerId, UUID exerciseId, String language,
                      int thinkSeconds, String mode, String status, JsonNode summary, OffsetDateTime createdAt,
                      OffsetDateTime finishedAt, int planned, List<String> plan, String style) {
    }

    record QuestionRow(UUID id, UUID sessionId, int position, String kind, String text, String expects, String answer,
                       OffsetDateTime answeredAt, JsonNode feedback, OffsetDateTime feedbackAt, JsonNode metrics, int takes) {
    }

    /** A line of « Mes séances »: score is the mean of the three criteria over the answers with feedback. */
    record SessionItem(UUID id, String source, String title, String mode, String status, OffsetDateTime createdAt,
                       int total, int answered, Double score, String style, String language) {
    }

    record BankRow(UUID id, String kind, String text, String expects, OffsetDateTime createdAt) {
    }

    record PassRow(UUID orderId, int days, OffsetDateTime startsAt, OffsetDateTime endsAt) {
    }

    record NewQuestion(String kind, String text, String expects) {
    }

    private static final String SESSION = "id, user_id, source, title, offer_id, exercise_id, language, think_seconds, mode,"
            + " status, summary::text as summary, created_at, finished_at, planned, plan, style";
    private static final String QUESTION = "id, session_id, position, kind, text, expects, answer, answered_at,"
            + " feedback::text as feedback, feedback_at, metrics::text as metrics, takes";
    /** Mean of the three criteria of one feedback. */
    static final String SCORE = "((feedback->'answers'->>'score')::numeric + (feedback->'structure'->>'score')::numeric"
            + " + (feedback->'examples'->>'score')::numeric) / 3";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Outbox outbox;

    PracticeRepository(JdbcClient jdbc, JsonMapper json, Outbox outbox) {
        this.jdbc = jdbc;
        this.json = json;
        this.outbox = outbox;
    }

    /**
     * ai counts the interviews and their cost (§8): opened, report written, deleted. Ids and facts only. In the caller's
     * transaction: the event leaves only if the session is saved.
     */
    private void practiceEvent(String type, UUID sessionId) {
        jdbc.sql("select user_id, source, mode, language, created_at, finished_at from coach.sessions where id = ?")
                .param(sessionId)
                .query((rs, n) -> {
                    Map<String, Object> payload = new java.util.LinkedHashMap<>();
                    payload.put("sessionId", sessionId);
                    payload.put("userId", rs.getObject("user_id", UUID.class));
                    payload.put("source", rs.getString("source"));
                    payload.put("mode", rs.getString("mode"));
                    payload.put("language", rs.getString("language"));
                    payload.put("startedAt", rs.getObject("created_at", OffsetDateTime.class).toString());
                    OffsetDateTime finished = rs.getObject("finished_at", OffsetDateTime.class);
                    if (finished != null) {
                        payload.put("finishedAt", finished.toString());
                    }
                    return payload;
                })
                .optional()
                .ifPresent(payload -> outbox.add(type, payload));
    }

    UUID createSession(UUID userId, String source, String title, UUID offerId, UUID exerciseId, String language,
                       int thinkSeconds, String mode, List<NewQuestion> questions) {
        return createSession(userId, source, title, offerId, exerciseId, language, thinkSeconds, mode, questions, questions.size());
    }

    /** A session of {@code planned} questions; the ones not given yet are written while the candidate answers. */
    UUID createSession(UUID userId, String source, String title, UUID offerId, UUID exerciseId, String language,
                       int thinkSeconds, String mode, List<NewQuestion> questions, int planned) {
        return createSession(UUID.randomUUID(), userId, source, title, offerId, exerciseId, language, thinkSeconds, mode, questions, planned);
    }

    /** With its id chosen before: the AI's work for it is already tagged with it. */
    UUID createSession(UUID sessionId, UUID userId, String source, String title, UUID offerId, UUID exerciseId, String language,
                       int thinkSeconds, String mode, List<NewQuestion> questions, int planned) {
        UUID id = jdbc.sql("""
                        insert into coach.sessions (id, user_id, source, title, offer_id, exercise_id, language, think_seconds, mode, planned)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(sessionId, userId, source, title, offerId, exerciseId, language, thinkSeconds, mode,
                        Math.min(12, Math.max(1, Math.max(planned, questions.size()))))
                .query(UUID.class).single();
        practiceEvent(Event.Types.PRACTICE_STARTED, id);
        int position = 1;
        for (NewQuestion q : questions) {
            if (addQuestion(id, userId, position, q)) {
                position++;
            }
        }
        return id;
    }

    /**
     * Adds a question at {@code position}; false when the place is taken or the session already has this
     * question (the database refuses both: never a duplicate, even when two calls arrive at once).
     */
    boolean addQuestion(UUID sessionId, UUID userId, int position, NewQuestion q) {
        return jdbc.sql("""
                        insert into coach.questions (session_id, user_id, position, kind, text, expects)
                        values (?, ?, ?, ?, ?, ?) on conflict do nothing""")
                .params(sessionId, userId, position, q.kind(), q.text(), q.expects())
                .update() > 0;
    }

    /** The texts of the questions the candidate was already asked, newest first. */
    List<String> askedTexts(UUID userId, int limit) {
        return jdbc.sql("""
                        select q.text from coach.questions q join coach.sessions s on s.id = q.session_id
                        where q.user_id = ? order by s.created_at desc, q.position limit ?""")
                .params(userId, limit).query(String.class).list();
    }

    Optional<SessionRow> session(UUID id) {
        return jdbc.sql("select " + SESSION + " from coach.sessions where id = ?").param(id)
                .query(this::sessionRow).optional();
    }

    List<QuestionRow> questions(UUID sessionId) {
        return jdbc.sql("select " + QUESTION + " from coach.questions where session_id = ? order by position")
                .param(sessionId).query(this::questionRow).list();
    }

    Optional<QuestionRow> question(UUID sessionId, UUID questionId) {
        return jdbc.sql("select " + QUESTION + " from coach.questions where session_id = ? and id = ?")
                .params(sessionId, questionId).query(this::questionRow).optional();
    }

    List<SessionItem> sessions(UUID userId) {
        return jdbc.sql("""
                        select s.id, s.source, s.title, s.mode, s.status, s.created_at, s.style, s.language,
                               greatest(s.planned, count(q.id)) as total, count(q.answered_at) as answered,
                               avg(%s) as score
                        from coach.sessions s
                        left join coach.questions q on q.session_id = s.id
                        where s.user_id = ?
                        group by s.id
                        order by s.created_at desc
                        limit 200""".formatted(SCORE.replace("feedback", "q.feedback")))
                .param(userId)
                .query((rs, n) -> new SessionItem(rs.getObject("id", UUID.class), rs.getString("source"),
                        rs.getString("title"), rs.getString("mode"), rs.getString("status"),
                        rs.getObject("created_at", OffsetDateTime.class), rs.getInt("total"), rs.getInt("answered"),
                        rs.getObject("score") == null ? null : rs.getDouble("score"), rs.getString("style"),
                        rs.getString("language")))
                .list();
    }

    /** more: the same answer, longer (the candidate had something to add): not a new take. */
    void saveAnswer(UUID questionId, String answer, JsonNode metrics, boolean more) {
        jdbc.sql("""
                        update coach.questions set answer = ?, answered_at = now(), feedback = null, feedback_at = null,
                               metrics = cast(? as jsonb), takes = least(takes + ?, 1000) where id = ?""")
                .params(answer, metrics == null ? null : json.writeValueAsString(metrics), more ? 0 : 1, questionId).update();
    }

    void setStyle(UUID sessionId, String style) {
        jdbc.sql("update coach.sessions set style = ? where id = ?").params(style, sessionId).update();
    }

    void setMode(UUID sessionId, String mode) {
        jdbc.sql("update coach.sessions set mode = ? where id = ?").params(mode, sessionId).update();
    }

    /** Keeps the feedback only while the answer it was written for is the current one. */
    boolean saveFeedback(UUID questionId, OffsetDateTime answeredAt, JsonNode feedback) {
        return jdbc.sql("update coach.questions set feedback = cast(? as jsonb), feedback_at = now() where id = ? and answered_at = ?")
                .params(json.writeValueAsString(feedback), questionId, answeredAt).update() > 0;
    }

    void clearAnswer(UUID questionId) {
        jdbc.sql("update coach.questions set answer = null, answered_at = null, feedback = null, feedback_at = null, metrics = null where id = ?")
                .param(questionId).update();
    }

    void finish(UUID sessionId, JsonNode summary) {
        jdbc.sql("update coach.sessions set status = 'done', finished_at = coalesce(finished_at, now()), summary = cast(? as jsonb) where id = ?")
                .params(json.writeValueAsString(summary), sessionId).update();
        practiceEvent(Event.Types.PRACTICE_REPORTED, sessionId);
    }

    void reopen(UUID sessionId) {
        jdbc.sql("update coach.sessions set status = 'open' where id = ?").param(sessionId).update();
    }

    boolean deleteSession(UUID sessionId) {
        boolean deleted = jdbc.sql("delete from coach.sessions where id = ?").param(sessionId).update() > 0;
        if (deleted) {
            outbox.add(Event.Types.PRACTICE_DELETED, Map.of("sessionId", sessionId));
        }
        return deleted;
    }

    /** Sessions that count in the free allowance: not the coach's exercises. */
    int freeSessionsSince(UUID userId, OffsetDateTime since) {
        return jdbc.sql("select count(*) from coach.sessions where user_id = ? and source <> 'exercise' and created_at >= ?")
                .params(userId, since).query(Integer.class).single();
    }

    /** Sessions started since then and not finished (not the coach's exercises): they keep a place in the month. */
    int openSessionsSince(UUID userId, OffsetDateTime since) {
        return jdbc.sql("""
                        select count(*) from coach.sessions
                        where user_id = ? and source <> 'exercise' and status = 'open' and created_at >= ?""")
                .params(userId, since).query(Integer.class).single();
    }

    Optional<PassRow> activePass(UUID userId) {
        return jdbc.sql("""
                        select order_id, days, starts_at, ends_at from coach.passes
                        where user_id = ? and starts_at <= now() and ends_at > now()
                        order by ends_at desc limit 1""")
                .param(userId)
                .query((rs, n) -> new PassRow(rs.getObject("order_id", UUID.class), rs.getInt("days"),
                        rs.getObject("starts_at", OffsetDateTime.class), rs.getObject("ends_at", OffsetDateTime.class)))
                .optional();
    }

    /** A new pass starts when the current one ends, so days add up. Each order counts once. */
    void addPass(UUID orderId, UUID userId, int days, OffsetDateTime paidAt) {
        jdbc.sql("""
                        insert into coach.passes (order_id, user_id, days, starts_at, ends_at)
                        select ?, ?, ?, start, start + make_interval(days => ?)
                        from (select greatest(cast(? as timestamptz),
                                              coalesce((select max(ends_at) from coach.passes where user_id = ?), cast(? as timestamptz))) as start) s
                        on conflict (order_id) do nothing""")
                .params(orderId, userId, days, days, paidAt, userId, paidAt)
                .update();
    }

    /** Every question asked in the candidate's sessions, with its last answer (S37). */
    List<BankQuestion> askedQuestions(UUID userId) {
        return jdbc.sql("""
                        select q.id, q.kind, q.text, q.expects, s.title, s.source, q.answered_at,
                               case when q.feedback is null then null else %s end as score
                        from coach.questions q join coach.sessions s on s.id = q.session_id
                        where q.user_id = ?
                        order by q.kind, s.created_at desc, q.position
                        limit 500""".formatted(SCORE.replace("feedback", "q.feedback")))
                .param(userId)
                .query((rs, n) -> new BankQuestion(rs.getObject("id", UUID.class), rs.getString("kind"),
                        rs.getString("text"), rs.getString("expects"), rs.getString("title"), rs.getString("source"),
                        rs.getObject("answered_at", OffsetDateTime.class),
                        rs.getObject("score") == null ? null : rs.getDouble("score")))
                .list();
    }

    record BankQuestion(UUID id, String kind, String text, String expects, String sessionTitle, String source,
                        OffsetDateTime answeredAt, Double score) {
    }

    List<BankRow> bank(UUID userId) {
        return jdbc.sql("select id, kind, text, expects, created_at from coach.bank where user_id = ? order by created_at desc")
                .param(userId)
                .query((rs, n) -> new BankRow(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("text"),
                        rs.getString("expects"), rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    UUID addToBank(UUID userId, String kind, String text, String expects) {
        return jdbc.sql("insert into coach.bank (user_id, kind, text, expects) values (?, ?, ?, ?) returning id")
                .params(userId, kind, text, expects).query(UUID.class).single();
    }

    boolean deleteFromBank(UUID id) {
        return jdbc.sql("delete from coach.bank where id = ?").param(id).update() > 0;
    }

    /** Questions picked in the bank page: session questions and own questions, in the order given. */
    List<NewQuestion> picked(List<UUID> questionIds, List<UUID> bankIds) {
        List<NewQuestion> picked = new java.util.ArrayList<>();
        if (!questionIds.isEmpty()) {
            picked.addAll(jdbc.sql("select kind, text, expects from coach.questions where id = any(?)")
                    .param(questionIds.toArray(UUID[]::new))
                    .query((rs, n) -> new NewQuestion(rs.getString("kind"), rs.getString("text"), rs.getString("expects")))
                    .list());
        }
        if (!bankIds.isEmpty()) {
            picked.addAll(jdbc.sql("select kind, text, expects from coach.bank where id = any(?)")
                    .param(bankIds.toArray(UUID[]::new))
                    .query((rs, n) -> new NewQuestion(rs.getString("kind"), rs.getString("text"), rs.getString("expects")))
                    .list());
        }
        return picked.stream().filter(distinctBy(NewQuestion::text)).toList();
    }

    /** Answers with feedback, oldest first, for the progress page. */
    /** The figures of the last spoken answers, newest first. */
    List<JsonNode> spoken(UUID userId, int limit) {
        return jdbc.sql("select metrics::text from coach.questions where user_id = ? and metrics is not null order by answered_at desc limit ?")
                .params(userId, limit).query((rs, n) -> json.readTree(rs.getString(1))).list();
    }

    List<Answered> answered(UUID userId) {
        return jdbc.sql("""
                        select q.session_id, q.kind, q.feedback::text as feedback, q.answered_at
                        from coach.questions q
                        where q.user_id = ? and q.feedback is not null
                        order by q.answered_at
                        limit 2000""")
                .param(userId)
                .query((rs, n) -> new Answered(rs.getObject("session_id", UUID.class), rs.getString("kind"),
                        json.readTree(rs.getString("feedback")), rs.getObject("answered_at", OffsetDateTime.class)))
                .list();
    }

    record Answered(UUID sessionId, String kind, JsonNode feedback, OffsetDateTime answeredAt) {
    }

    /** The candidate finished the session of a coach's exercise. */
    void exerciseDone(UUID exerciseId) {
        jdbc.sql("update coach.exercises set status = 'done', updated_at = now() where id = ? and status = 'started'")
                .param(exerciseId).update();
    }

    void deleteEverythingOf(UUID userId) {
        jdbc.sql("delete from coach.sessions where user_id = ?").param(userId).update();
        jdbc.sql("delete from coach.bank where user_id = ?").param(userId).update();
        jdbc.sql("delete from coach.passes where user_id = ?").param(userId).update();
    }

    private SessionRow sessionRow(ResultSet rs, int n) throws SQLException {
        String summary = rs.getString("summary");
        return new SessionRow(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("source"),
                rs.getString("title"), rs.getObject("offer_id", UUID.class), rs.getObject("exercise_id", UUID.class),
                rs.getString("language"), rs.getInt("think_seconds"), rs.getString("mode"), rs.getString("status"),
                summary == null ? null : json.readTree(summary), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class), rs.getInt("planned"),
                rs.getString("plan") == null || rs.getString("plan").isBlank() ? List.of() : List.of(rs.getString("plan").split(",")),
                rs.getString("style"));
    }

    void setPlan(UUID sessionId, List<String> plan) {
        jdbc.sql("update coach.sessions set plan = ? where id = ?").params(String.join(",", plan), sessionId).update();
    }

    private QuestionRow questionRow(ResultSet rs, int n) throws SQLException {
        String feedback = rs.getString("feedback");
        String metrics = rs.getString("metrics");
        return new QuestionRow(rs.getObject("id", UUID.class), rs.getObject("session_id", UUID.class),
                rs.getInt("position"), rs.getString("kind"), rs.getString("text"), rs.getString("expects"),
                rs.getString("answer"), rs.getObject("answered_at", OffsetDateTime.class),
                feedback == null ? null : json.readTree(feedback), rs.getObject("feedback_at", OffsetDateTime.class),
                metrics == null ? null : json.readTree(metrics), rs.getInt("takes"));
    }

    private static <T> java.util.function.Predicate<T> distinctBy(java.util.function.Function<T, Object> key) {
        java.util.Set<Object> seen = new java.util.HashSet<>();
        return t -> seen.add(key.apply(t));
    }
}
