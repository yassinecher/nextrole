package tn.nextrole.career.cv.target;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SQL on career.cv_targets and career.cv_target_questions (lot CV-5), and the candidate's own
 * applications as offers. Every query names the candidate, on top of row-level security.
 */
@Repository
class TargetRepository {

    record Target(UUID cvId, String source, UUID sourceCvId, String goal, String role, String sector, UUID jobId,
                  UUID applicationId, String offerTitle, String offerCompany, String offerText, String lang, JsonNode view,
                  OffsetDateTime updatedAt) {
    }

    record QuestionRow(UUID id, UUID cvId, String key, String question, String why, String kind, String status, String answer,
                       JsonNode proposal, UUID pathId, String improved, UUID applicationId, String need, JsonNode thread, JsonNode repo) {
    }

    record OfferText(UUID id, String title, String company, String text) {
    }

    private static final String TARGET = """
            cv_id, source, source_cv_id, goal, role, sector, job_id, application_id, offer_title, offer_company, offer_text, lang,
            view::text as view, updated_at""";
    private static final String QUESTION = "id, cv_id, key, question, why, kind, status, answer, proposal::text as proposal, "
            + "path_id, improved, application_id, need, thread::text as thread, repo::text as repo";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    TargetRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // ---------------------------------------------------------------- targets

    void insert(UUID userId, Target t) {
        jdbc.sql("""
                        insert into career.cv_targets (cv_id, user_id, source, source_cv_id, goal, role, sector, job_id, application_id,
                                                       offer_title, offer_company, offer_text, lang, view)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb))""")
                .params(t.cvId(), userId, t.source(), t.sourceCvId(), t.goal(), t.role(), t.sector(), t.jobId(), t.applicationId(),
                        t.offerTitle(), t.offerCompany(), t.offerText(), t.lang(), json.writeValueAsString(t.view()))
                .update();
    }

    Optional<Target> find(UUID userId, UUID cvId) {
        return jdbc.sql("select " + TARGET + " from career.cv_targets where user_id = ? and cv_id = ?")
                .params(userId, cvId)
                .query((rs, n) -> target(rs))
                .optional();
    }

    void view(UUID userId, UUID cvId, JsonNode view) {
        jdbc.sql("update career.cv_targets set view = cast(? as jsonb), updated_at = now() where user_id = ? and cv_id = ?")
                .params(json.writeValueAsString(view), userId, cvId)
                .update();
    }

    // ---------------------------------------------------------------- questions

    /** Keys and words of every question asked to the candidate, whatever its status. */
    List<QuestionRow> asked(UUID userId) {
        return jdbc.sql("select " + QUESTION + " from career.cv_target_questions where user_id = ? order by created_at")
                .param(userId)
                .query((rs, n) -> question(rs))
                .list();
    }

    /** New questions; a key already asked to the candidate is not asked again. */
    void add(UUID userId, UUID cvId, List<TargetCv.Question> questions) {
        int position = 0;
        for (TargetCv.Question q : questions) {
            jdbc.sql("""
                            insert into career.cv_target_questions (user_id, cv_id, key, question, why, kind, position)
                            values (?, ?, ?, ?, ?, ?, ?) on conflict (user_id, key) do nothing""")
                    .params(userId, cvId, q.key(), q.question(), q.why(), q.kind(), position++)
                    .update();
        }
    }

    /** New questions of « Mes métiers » ({@code pathId}: the job they are about, or null). */
    void addForPath(UUID userId, UUID pathId, List<TargetCv.Question> questions) {
        int position = 0;
        for (TargetCv.Question q : questions) {
            jdbc.sql("""
                            insert into career.cv_target_questions (user_id, path_id, key, question, why, kind, position)
                            values (?, ?, ?, ?, ?, ?, ?) on conflict (user_id, key) do nothing""")
                    .params(userId, pathId, q.key(), q.question(), q.why(), q.kind(), position++)
                    .update();
        }
    }

    /** New questions drawn from one offer; {@code needs}: the words of the offer each one is about, in the same order. */
    void addForOffer(UUID userId, UUID applicationId, List<TargetCv.Question> questions, List<String> needs) {
        for (int i = 0; i < questions.size(); i++) {
            TargetCv.Question q = questions.get(i);
            jdbc.sql("""
                            insert into career.cv_target_questions (user_id, application_id, key, question, why, kind, position, need)
                            values (?, ?, ?, ?, ?, ?, ?, ?) on conflict (user_id, key) do nothing""")
                    .params(userId, applicationId, q.key(), q.question(), q.why(), q.kind(), i, needs.get(i))
                    .update();
        }
        jdbc.sql("update career.applications set questions_at = now() where user_id = ? and id = ?").params(userId, applicationId).update();
    }

    /** The questions of one offer, those already settled included, in the order they were asked. */
    List<QuestionRow> ofApplication(UUID userId, UUID applicationId) {
        return jdbc.sql("select " + QUESTION + " from career.cv_target_questions where user_id = ? and application_id = ? order by created_at, position")
                .params(userId, applicationId)
                .query((rs, n) -> question(rs))
                .list();
    }

    /** Whether the questions of this offer were looked for, and whether an answer entered the profile after its CV was made. */
    boolean[] offerState(UUID userId, UUID applicationId) {
        return jdbc.sql("""
                        select a.questions_at is not null as asked, exists (select 1 from career.cv_target_questions q
                            where q.user_id = a.user_id and q.application_id = a.id and q.status = 'added'
                              and q.updated_at > coalesce(greatest(a.cv_made_at, a.letter_made_at), 'infinity'::timestamptz)) as stale
                        from career.applications a where a.user_id = ? and a.id = ?""")
                .params(userId, applicationId)
                .query((rs, n) -> new boolean[] {rs.getBoolean("asked"), rs.getBoolean("stale")})
                .optional().orElse(new boolean[] {false, false});
    }

    /** What waits for the candidate: an answer to confirm, then the open questions, those of {@code pathId} first. */
    List<QuestionRow> waiting(UUID userId, UUID pathId) {
        return jdbc.sql("""
                        select %s from career.cv_target_questions
                        where user_id = ? and (status = 'open' or (status = 'answered' and proposal is not null))
                        order by (status = 'answered') desc, (path_id is not distinct from ?) desc, created_at desc, position
                        limit 12""".formatted(QUESTION))
                .params(userId, pathId)
                .query((rs, n) -> question(rs))
                .list();
    }

    /** An answer, its tidied text and its follow-ups, waiting for the candidate's yes; asked again when they change their answer. */
    void improved(UUID userId, UUID id, String answer, String improved, JsonNode proposal, JsonNode thread, JsonNode repo) {
        jdbc.sql("""
                        update career.cv_target_questions
                        set status = 'answered', answer = ?, improved = ?, proposal = cast(? as jsonb), thread = cast(? as jsonb),
                            repo = cast(? as jsonb), updated_at = now()
                        where user_id = ? and id = ? and status in ('open', 'answered', 'skipped')""")
                .params(answer, improved, proposal == null ? null : json.writeValueAsString(proposal), json.writeValueAsString(thread),
                        repo == null ? null : json.writeValueAsString(repo), userId, id)
                .update();
    }

    /**
     * The question to show: an answer waiting for the candidate's yes first, else the next open
     * question (this CV's first).
     */
    Optional<QuestionRow> current(UUID userId, UUID cvId) {
        return jdbc.sql("""
                        select %s from career.cv_target_questions
                        where user_id = ? and (status = 'open' or (status = 'answered' and proposal is not null))
                        order by (status = 'answered') desc, (cv_id is not distinct from ?) desc, created_at, position
                        limit 1""".formatted(QUESTION))
                .params(userId, cvId)
                .query((rs, n) -> question(rs))
                .optional();
    }

    int open(UUID userId) {
        return jdbc.sql("select count(*) from career.cv_target_questions where user_id = ? and status = 'open'")
                .param(userId)
                .query(Integer.class)
                .single();
    }

    Optional<QuestionRow> question(UUID userId, UUID id) {
        return jdbc.sql("select " + QUESTION + " from career.cv_target_questions where user_id = ? and id = ?")
                .params(userId, id)
                .query((rs, n) -> question(rs))
                .optional();
    }

    /** Moves a question on, only from {@code from}: false when it was not in that status any more. */
    boolean status(UUID userId, UUID id, String from, String to) {
        return jdbc.sql("""
                        update career.cv_target_questions set status = ?, updated_at = now()
                        where user_id = ? and id = ? and status = ?""")
                .params(to, userId, id, from)
                .update() > 0;
    }

    boolean answer(UUID userId, UUID id, String answer, JsonNode proposal) {
        return jdbc.sql("""
                        update career.cv_target_questions
                        set status = 'answered', answer = ?, proposal = cast(? as jsonb), updated_at = now()
                        where user_id = ? and id = ? and status = 'open'""")
                .params(answer, proposal == null ? null : json.writeValueAsString(proposal), userId, id)
                .update() > 0;
    }

    // ---------------------------------------------------------------- offers of the candidate

    Optional<OfferText> application(UUID userId, UUID id) {
        return jdbc.sql("select id, title, company, text from career.applications where user_id = ? and id = ?")
                .params(userId, id)
                .query((rs, n) -> new OfferText(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("company"),
                        rs.getString("text")))
                .optional();
    }

    List<OfferText> applications(UUID userId) {
        return jdbc.sql("""
                        select id, title, company, '' as text from career.applications
                        where user_id = ? and length(text) > 0 order by created_at desc limit 50""")
                .param(userId)
                .query((rs, n) -> new OfferText(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("company"), ""))
                .list();
    }

    private Target target(ResultSet rs) throws SQLException {
        return new Target(rs.getObject("cv_id", UUID.class), rs.getString("source"), rs.getObject("source_cv_id", UUID.class),
                rs.getString("goal"), rs.getString("role"), rs.getString("sector"), rs.getObject("job_id", UUID.class),
                rs.getObject("application_id", UUID.class), rs.getString("offer_title"), rs.getString("offer_company"),
                rs.getString("offer_text"), rs.getString("lang"), json.readTree(rs.getString("view")),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    private QuestionRow question(ResultSet rs) throws SQLException {
        String proposal = rs.getString("proposal");
        return new QuestionRow(rs.getObject("id", UUID.class), rs.getObject("cv_id", UUID.class), rs.getString("key"),
                rs.getString("question"), rs.getString("why"), rs.getString("kind"), rs.getString("status"), rs.getString("answer"),
                proposal == null ? null : json.readTree(proposal), rs.getObject("path_id", UUID.class), rs.getString("improved"),
                rs.getObject("application_id", UUID.class), rs.getString("need"), json.readTree(rs.getString("thread")),
                rs.getString("repo") == null ? null : json.readTree(rs.getString("repo")));
    }
}
