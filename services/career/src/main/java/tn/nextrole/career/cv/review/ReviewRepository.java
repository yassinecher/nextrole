package tn.nextrole.career.cv.review;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SQL on career.cv_reviews. Every query names the candidate and the CV, on top of row-level security. */
@Repository
class ReviewRepository {

    record Row(UUID id, UUID cvId, int cvVersion, String lang, String targetRole, String jobExcerpt, boolean aiOk,
               JsonNode result, JsonNode decisions, OffsetDateTime appliedAt, OffsetDateTime createdAt) {
    }

    private static final String COLUMNS = """
            id, cv_id, cv_version, lang, target_role, job_excerpt, ai_ok, result::text as result, decisions::text as decisions,
            applied_at, created_at""";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    ReviewRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** The review already made for this version of the CV and this request (the cache). */
    Optional<Row> find(UUID userId, UUID cvId, int cvVersion, String key) {
        return jdbc.sql("select " + COLUMNS + " from career.cv_reviews where user_id = ? and cv_id = ? and cv_version = ? and request_key = ?")
                .params(userId, cvId, cvVersion, key)
                .query((rs, n) -> row(rs))
                .optional();
    }

    Optional<Row> get(UUID userId, UUID cvId, UUID reviewId) {
        return jdbc.sql("select " + COLUMNS + " from career.cv_reviews where user_id = ? and cv_id = ? and id = ?")
                .params(userId, cvId, reviewId)
                .query((rs, n) -> row(rs))
                .optional();
    }

    Optional<Row> latest(UUID userId, UUID cvId) {
        return jdbc.sql("select " + COLUMNS + " from career.cv_reviews where user_id = ? and cv_id = ? order by coalesce(applied_at, created_at) desc limit 1")
                .params(userId, cvId)
                .query((rs, n) -> row(rs))
                .optional();
    }

    /** Saves the review of this version; a review asked again (its AI part failed before) replaces the old one. */
    UUID save(UUID userId, UUID cvId, int cvVersion, String key, String lang, String targetRole, String jobExcerpt, boolean aiOk,
              JsonNode result) {
        return jdbc.sql("""
                        insert into career.cv_reviews (user_id, cv_id, cv_version, request_key, lang, target_role, job_excerpt, ai_ok, result)
                        values (?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb))
                        on conflict (cv_id, cv_version, request_key) do update
                            set ai_ok = excluded.ai_ok, result = excluded.result, decisions = '{}'::jsonb, applied_at = null,
                                created_at = now()
                        returning id""")
                .params(userId, cvId, cvVersion, key, lang, targetRole, jobExcerpt, aiOk, json.writeValueAsString(result))
                .query(UUID.class)
                .single();
    }

    void applied(UUID userId, UUID reviewId, JsonNode decisions) {
        jdbc.sql("update career.cv_reviews set decisions = cast(? as jsonb), applied_at = now() where user_id = ? and id = ?")
                .params(json.writeValueAsString(decisions), userId, reviewId)
                .update();
    }

    /** The last version of the CV: the CV as it was before the corrections, to take back. */
    Optional<UUID> lastVersion(UUID userId, UUID cvId) {
        return jdbc.sql("select id from career.cv_versions where user_id = ? and cv_id = ? order by n desc limit 1")
                .params(userId, cvId)
                .query(UUID.class)
                .optional();
    }

    private Row row(ResultSet rs) throws SQLException {
        return new Row(rs.getObject("id", UUID.class), rs.getObject("cv_id", UUID.class), rs.getInt("cv_version"),
                rs.getString("lang"), rs.getString("target_role"), rs.getString("job_excerpt"), rs.getBoolean("ai_ok"),
                json.readTree(rs.getString("result")), json.readTree(rs.getString("decisions")),
                rs.getObject("applied_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class));
    }
}
