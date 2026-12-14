package tn.nextrole.career.path;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SQL of « Mes métiers » (V16): the jobs of each person, their roadmap and their readiness day by day (RLS: own rows). */
@Repository
class PathRepository {

    record BoardRow(OffsetDateTime analysedAt, String profileKey) {
    }

    record PathRow(UUID id, String key, String title, String source, String status, JsonNode analysis, JsonNode interview,
                   OffsetDateTime plannedAt, OffsetDateTime createdAt) {
    }

    record StepRow(UUID id, int stage, String kind, String ref, String title, boolean essential, JsonNode detail, String status,
                   String profileStatus, OffsetDateTime doneAt) {
    }

    record ScoreRow(LocalDate day, int score, String readiness) {
    }

    private static final String PATH = "id, key, title, source, status, analysis::text as analysis, interview::text as interview, "
            + "planned_at, created_at";
    private static final String STEP = "id, stage, kind, ref, title, essential, detail::text as detail, status, profile_status, done_at";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    PathRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // ---------------------------------------------------------------- the board

    Optional<BoardRow> board(UUID userId) {
        return jdbc.sql("select analysed_at, profile_key from career.path_boards where user_id = ?").param(userId)
                .query((rs, n) -> new BoardRow(rs.getObject("analysed_at", OffsetDateTime.class), rs.getString("profile_key"))).optional();
    }

    void board(UUID userId, String profileKey) {
        jdbc.sql("""
                        insert into career.path_boards (user_id, profile_key) values (?, ?)
                        on conflict (user_id) do update set analysed_at = now(), profile_key = excluded.profile_key""")
                .params(userId, profileKey).update();
    }

    List<PathRow> paths(UUID userId) {
        return jdbc.sql("select " + PATH + " from career.paths where user_id = ? order by position, created_at").param(userId)
                .query(this::path).list();
    }

    Optional<PathRow> path(UUID userId, UUID id) {
        return jdbc.sql("select " + PATH + " from career.paths where user_id = ? and id = ?").params(userId, id)
                .query(this::path).optional();
    }

    int count(UUID userId) {
        return jdbc.sql("select count(*) from career.paths where user_id = ?").param(userId).query(Integer.class).single();
    }

    /** A new analysis: the proposals nobody chose make way; the chosen, the hidden and the person's own jobs stay. */
    void deleteProposed(UUID userId) {
        jdbc.sql("""
                        delete from career.paths p where p.user_id = ? and p.status = 'proposed' and p.source = 'ai'
                          and not exists (select 1 from career.path_steps s where s.path_id = p.id and s.status <> 'todo')""")
                .param(userId).update();
    }

    Optional<UUID> insert(UUID userId, Analysis.Path p, String source, String status, int position) {
        return jdbc.sql("""
                        insert into career.paths (user_id, key, title, source, status, analysis, position)
                        values (?, ?, ?, ?, ?, cast(? as jsonb), ?) on conflict (user_id, key) do nothing returning id""")
                .params(userId, p.key(), p.title(), source, status, json.writeValueAsString(p), position)
                .query(UUID.class).optional();
    }

    boolean status(UUID userId, UUID id, String status) {
        return jdbc.sql("update career.paths set status = ?, updated_at = now() where user_id = ? and id = ?")
                .params(status, userId, id).update() > 0;
    }

    boolean delete(UUID userId, UUID id) {
        return jdbc.sql("delete from career.paths where user_id = ? and id = ?").params(userId, id).update() > 0;
    }

    void interview(UUID userId, UUID id, JsonNode interview) {
        jdbc.sql("update career.paths set interview = cast(? as jsonb), updated_at = now() where user_id = ? and id = ?")
                .params(json.writeValueAsString(interview), userId, id).update();
    }

    // ---------------------------------------------------------------- the roadmap

    List<StepRow> steps(UUID userId, UUID pathId) {
        return jdbc.sql("select " + STEP + " from career.path_steps where user_id = ? and path_id = ? order by stage, position, created_at")
                .params(userId, pathId).query(this::step).list();
    }

    Optional<StepRow> step(UUID userId, UUID pathId, UUID id) {
        return jdbc.sql("select " + STEP + " from career.path_steps where user_id = ? and path_id = ? and id = ?")
                .params(userId, pathId, id).query(this::step).optional();
    }

    /** The skills of the finished steps of every job: what is learnt for one counts for the others. */
    List<String> learnt(UUID userId) {
        return jdbc.sql("""
                        select distinct x.skill from career.path_steps s, jsonb_array_elements_text(s.detail -> 'skills') as x (skill)
                        where s.user_id = ? and s.status = 'done' and jsonb_typeof(s.detail -> 'skills') = 'array'""")
                .param(userId).query(String.class).list();
    }

    void planned(UUID userId, UUID pathId) {
        jdbc.sql("update career.paths set planned_at = now(), updated_at = now() where user_id = ? and id = ?")
                .params(userId, pathId).update();
    }

    /** A new roadmap keeps what was started or done. */
    void deleteTodo(UUID userId, UUID pathId) {
        jdbc.sql("delete from career.path_steps where user_id = ? and path_id = ? and status = 'todo'").params(userId, pathId).update();
    }

    void insert(UUID userId, UUID pathId, int position, Roadmap.Step s) {
        jdbc.sql("""
                        insert into career.path_steps (user_id, path_id, stage, position, kind, ref, title, essential, detail)
                        values (?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb))""")
                .params(userId, pathId, s.stage(), position, s.kind(), s.ref(), s.title(), s.essential(), json.writeValueAsString(s.detail()))
                .update();
    }

    void step(UUID userId, UUID id, String status, String profileStatus, JsonNode detail) {
        jdbc.sql("""
                        update career.path_steps set status = ?, profile_status = ?, detail = cast(? as jsonb),
                            done_at = case when ? = 'done' then coalesce(done_at, now()) else null end, updated_at = now()
                        where user_id = ? and id = ?""")
                .params(status, profileStatus, json.writeValueAsString(detail), status, userId, id).update();
    }

    void profileStatus(UUID userId, UUID id, String profileStatus) {
        jdbc.sql("update career.path_steps set profile_status = ?, updated_at = now() where user_id = ? and id = ?")
                .params(profileStatus, userId, id).update();
    }

    // ---------------------------------------------------------------- the readiness, day by day

    void score(UUID userId, UUID pathId, LocalDate day, int score, String readiness) {
        jdbc.sql("""
                        insert into career.path_scores (path_id, user_id, day, score, readiness) values (?, ?, ?, ?, ?)
                        on conflict (path_id, day) do update set score = excluded.score, readiness = excluded.readiness
                        where career.path_scores.score <> excluded.score or career.path_scores.readiness <> excluded.readiness""")
                .params(pathId, userId, day, score, readiness).update();
    }

    List<ScoreRow> scores(UUID userId, UUID pathId) {
        return jdbc.sql("select day, score, readiness from career.path_scores where user_id = ? and path_id = ? order by day desc limit 60")
                .params(userId, pathId)
                .query((rs, n) -> new ScoreRow(rs.getObject("day", LocalDate.class), rs.getInt("score"), rs.getString("readiness")))
                .list().reversed();
    }

    private PathRow path(ResultSet rs, int n) throws SQLException {
        String interview = rs.getString("interview");
        return new PathRow(rs.getObject("id", UUID.class), rs.getString("key"), rs.getString("title"), rs.getString("source"),
                rs.getString("status"), json.readTree(rs.getString("analysis")), interview == null ? null : json.readTree(interview),
                rs.getObject("planned_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class));
    }

    private StepRow step(ResultSet rs, int n) throws SQLException {
        return new StepRow(rs.getObject("id", UUID.class), rs.getInt("stage"), rs.getString("kind"), rs.getString("ref"),
                rs.getString("title"), rs.getBoolean("essential"), json.readTree(rs.getString("detail")), rs.getString("status"),
                rs.getString("profile_status"), rs.getObject("done_at", OffsetDateTime.class));
    }
}
