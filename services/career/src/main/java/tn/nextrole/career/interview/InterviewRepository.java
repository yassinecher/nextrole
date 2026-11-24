package tn.nextrole.career.interview;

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

/** SQL on career.interviews and career.interview_turns; row-level security keeps each candidate to their own. */
@Repository
class InterviewRepository {

    record InterviewRow(UUID id, UUID userId, String language, String status, OffsetDateTime createdAt,
                        OffsetDateTime updatedAt, OffsetDateTime finishedAt) {
    }

    record TurnRow(UUID id, UUID interviewId, int n, int theme, String question, String answer, boolean skipped,
                   JsonNode proposal, String proposalStatus, OffsetDateTime createdAt, OffsetDateTime answeredAt) {

        boolean open() {
            return answeredAt == null && !skipped;
        }
    }

    private static final String INTERVIEW = "id, user_id, language, status, created_at, updated_at, finished_at";
    private static final String TURN = "id, interview_id, n, theme, question, answer, skipped, proposal::text as proposal,"
            + " proposal_status, created_at, answered_at";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    InterviewRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Optional<InterviewRow> active(UUID userId) {
        return jdbc.sql("select " + INTERVIEW + " from career.interviews where user_id = ? and status = 'active'")
                .param(userId).query(this::interviewRow).optional();
    }

    Optional<InterviewRow> latest(UUID userId) {
        return jdbc.sql("select " + INTERVIEW + " from career.interviews where user_id = ? order by created_at desc limit 1")
                .param(userId).query(this::interviewRow).optional();
    }

    Optional<InterviewRow> find(UUID id) {
        return jdbc.sql("select " + INTERVIEW + " from career.interviews where id = ?")
                .param(id).query(this::interviewRow).optional();
    }

    UUID create(UUID userId, String language) {
        return jdbc.sql("insert into career.interviews (user_id, language) values (?, ?) returning id")
                .params(userId, language).query(UUID.class).single();
    }

    List<TurnRow> turns(UUID interviewId) {
        return jdbc.sql("select " + TURN + " from career.interview_turns where interview_id = ? order by n")
                .param(interviewId).query(this::turnRow).list();
    }

    Optional<TurnRow> turn(UUID turnId) {
        return jdbc.sql("select " + TURN + " from career.interview_turns where id = ?")
                .param(turnId).query(this::turnRow).optional();
    }

    void addTurn(UUID interviewId, UUID userId, int n, int theme, String question) {
        jdbc.sql("insert into career.interview_turns (interview_id, user_id, n, theme, question) values (?, ?, ?, ?, ?)")
                .params(interviewId, userId, n, theme, question).update();
        touch(interviewId);
    }

    /** False when the turn was already answered or skipped (a second click). */
    boolean answer(UUID turnId, String answer) {
        return jdbc.sql("""
                        update career.interview_turns set answer = ?, answered_at = now()
                        where id = ? and answered_at is null and not skipped""")
                .params(answer, turnId).update() > 0;
    }

    boolean skip(UUID turnId) {
        return jdbc.sql("update career.interview_turns set skipped = true where id = ? and answered_at is null and not skipped")
                .param(turnId).update() > 0;
    }

    /** What the AI read in the answer: a proposal to decide on, or {@code {}} with no status when nothing is new. */
    void proposal(UUID turnId, JsonNode proposal) {
        boolean empty = proposal == null || proposal.isEmpty();
        jdbc.sql("update career.interview_turns set proposal = cast(? as jsonb), proposal_status = ? where id = ? and proposal_status is null")
                .params(empty ? "{}" : json.writeValueAsString(proposal), empty ? null : "pending", turnId).update();
    }

    /** Added or rejected once: false when the candidate already decided. */
    boolean decide(UUID turnId, String status, JsonNode proposal) {
        return jdbc.sql("""
                        update career.interview_turns set proposal_status = ?, proposal = cast(? as jsonb)
                        where id = ? and proposal_status = 'pending'""")
                .params(status, json.writeValueAsString(proposal), turnId).update() > 0;
    }

    void touch(UUID interviewId) {
        jdbc.sql("update career.interviews set updated_at = now() where id = ?").param(interviewId).update();
    }

    boolean finish(UUID interviewId) {
        return jdbc.sql("""
                        update career.interviews set status = 'done', finished_at = now(), updated_at = now()
                        where id = ? and status = 'active'""")
                .param(interviewId).update() > 0;
    }

    private InterviewRow interviewRow(ResultSet rs, int n) throws SQLException {
        return new InterviewRow(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("language"),
                rs.getString("status"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class), rs.getObject("finished_at", OffsetDateTime.class));
    }

    private TurnRow turnRow(ResultSet rs, int n) throws SQLException {
        String proposal = rs.getString("proposal");
        return new TurnRow(rs.getObject("id", UUID.class), rs.getObject("interview_id", UUID.class), rs.getInt("n"),
                rs.getInt("theme"), rs.getString("question"), rs.getString("answer"), rs.getBoolean("skipped"),
                proposal == null ? null : json.readTree(proposal), rs.getString("proposal_status"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("answered_at", OffsetDateTime.class));
    }
}
