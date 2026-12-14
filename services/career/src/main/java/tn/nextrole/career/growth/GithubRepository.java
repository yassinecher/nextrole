package tn.nextrole.career.growth;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SQL of the GitHub projects (career.github_repos, RLS: the candidate's own rows). */
@Repository
class GithubRepository {

    record Row(long repoId, String name, GithubRead.Snapshot snapshot, String proposalStatus, String entryTitle, boolean inCv, JsonNode review,
               OffsetDateTime readAt, OffsetDateTime reviewedAt, boolean own, JsonNode analysis) {
    }

    private static final String SELECT = "select repo_id, name, snapshot, proposal_status, entry_title, in_cv, review, read_at, reviewed_at, own, analysis "
            + "from career.github_repos ";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    GithubRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    List<Row> all(UUID userId) {
        return jdbc.sql(SELECT + "where user_id = ? order by read_at desc").param(userId).query(this::row).list();
    }

    Optional<Row> find(UUID userId, String name) {
        return jdbc.sql(SELECT + "where user_id = ? and own and lower(name) = lower(?)").params(userId, name).query(this::row).optional();
    }

    /** A new reading keeps what the candidate decided and the last review. */
    void save(UUID userId, GithubRead.Snapshot s) {
        jdbc.sql("""
                        insert into career.github_repos (user_id, repo_id, name, snapshot) values (?, ?, ?, cast(? as jsonb))
                        on conflict (user_id, repo_id) do update set name = excluded.name, snapshot = excluded.snapshot, read_at = now()""")
                .params(userId, s.id(), s.name(), json.writeValueAsString(s))
                .update();
    }

    /** A repository given as proof of a project, the person's own or not. */
    void proof(UUID userId, GithubRead.Snapshot s, boolean own, GithubProject.Proof proof) {
        jdbc.sql("""
                        insert into career.github_repos (user_id, repo_id, name, snapshot, own, analysis) values (?, ?, ?, cast(? as jsonb), ?, cast(? as jsonb))
                        on conflict (user_id, repo_id) do update set name = excluded.name, snapshot = excluded.snapshot, own = excluded.own,
                            analysis = excluded.analysis, read_at = now()""")
                .params(userId, s.id(), s.name(), json.writeValueAsString(s), own, json.writeValueAsString(proof))
                .update();
    }

    /** {@code title}: the name the project has in the profile once accepted, to find it again for the CV. */
    void proposal(UUID userId, long repoId, String status, String title) {
        jdbc.sql("update career.github_repos set proposal_status = ?, entry_title = cast(? as text) where user_id = ? and repo_id = ?")
                .params(Arrays.asList(status, title, userId, repoId)).update();
    }

    void inCv(UUID userId, long repoId) {
        jdbc.sql("update career.github_repos set in_cv = true where user_id = ? and repo_id = ?").params(userId, repoId).update();
    }

    void review(UUID userId, long repoId, Object review) {
        jdbc.sql("update career.github_repos set review = cast(? as jsonb), reviewed_at = now() where user_id = ? and repo_id = ?")
                .params(json.writeValueAsString(review), userId, repoId).update();
    }

    private Row row(ResultSet rs, int n) throws SQLException {
        String review = rs.getString("review");
        return new Row(rs.getLong("repo_id"), rs.getString("name"),
                json.readValue(rs.getString("snapshot"), GithubRead.Snapshot.class), rs.getString("proposal_status"), rs.getString("entry_title"),
                rs.getBoolean("in_cv"), review == null ? null : json.readTree(review),
                rs.getObject("read_at", OffsetDateTime.class), rs.getObject("reviewed_at", OffsetDateTime.class), rs.getBoolean("own"),
                rs.getString("analysis") == null ? null : json.readTree(rs.getString("analysis")));
    }
}
