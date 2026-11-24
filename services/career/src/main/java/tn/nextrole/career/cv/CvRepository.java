package tn.nextrole.career.cv;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SQL on career.cvs and career.cv_versions; row-level security keeps each candidate to their own. */
@Repository
class CvRepository {

    record CvRow(JsonNode tree, int version, OffsetDateTime updatedAt) {
    }

    record VersionRow(UUID id, int n, String note, OffsetDateTime createdAt) {
    }

    /** Versions kept per candidate; older ones are dropped. */
    static final int KEPT = 50;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    CvRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Optional<CvRow> find(UUID userId) {
        return jdbc.sql("select tree::text as tree, version, updated_at from career.cvs where user_id = ?")
                .param(userId)
                .query((rs, n) -> new CvRow(json.readTree(rs.getString("tree")), rs.getInt("version"),
                        rs.getObject("updated_at", OffsetDateTime.class)))
                .optional();
    }

    /** Creates the CV, or replaces it (a CV made again from the profile); the edit counter goes on. */
    void put(UUID userId, JsonNode tree) {
        jdbc.sql("""
                        insert into career.cvs (user_id, tree) values (?, cast(? as jsonb))
                        on conflict (user_id) do update set tree = excluded.tree, version = career.cvs.version + 1, updated_at = now()""")
                .params(userId, json.writeValueAsString(tree))
                .update();
    }

    /** Saves when nobody saved in between: false when {@code expected} is not the current version any more. */
    boolean update(UUID userId, JsonNode tree, int expected) {
        return jdbc.sql("""
                        update career.cvs set tree = cast(? as jsonb), version = version + 1, updated_at = now()
                        where user_id = ? and version = ?""")
                .params(json.writeValueAsString(tree), userId, expected)
                .update() > 0;
    }

    /**
     * Keeps a version. Without a note (the editor saving as the candidate types), the last version
     * without a note of the last ten minutes is updated instead: one version per stretch of work.
     */
    void snapshot(UUID userId, JsonNode tree, String note) {
        String body = json.writeValueAsString(tree);
        if (note == null) {
            int updated = jdbc.sql("""
                            update career.cv_versions set tree = cast(? as jsonb), created_at = now()
                            where id = (select id from career.cv_versions where user_id = ? order by n desc limit 1)
                              and note is null and created_at > now() - interval '10 minutes'""")
                    .params(body, userId)
                    .update();
            if (updated > 0) {
                return;
            }
        }
        jdbc.sql("""
                        insert into career.cv_versions (user_id, n, tree, note)
                        select cast(? as uuid), coalesce(max(n), 0) + 1, cast(? as jsonb), cast(? as text)
                        from career.cv_versions where user_id = ?""")
                .params(userId, body, note, userId)
                .update();
        jdbc.sql("""
                        delete from career.cv_versions
                        where user_id = ? and n <= (select max(n) - ? from career.cv_versions where user_id = ?)""")
                .params(userId, KEPT, userId)
                .update();
    }

    List<VersionRow> versions(UUID userId) {
        return jdbc.sql("select id, n, note, created_at from career.cv_versions where user_id = ? order by n desc")
                .param(userId)
                .query((rs, n) -> new VersionRow(rs.getObject("id", UUID.class), rs.getInt("n"), rs.getString("note"),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    Optional<JsonNode> version(UUID id) {
        return jdbc.sql("select tree::text from career.cv_versions where id = ?")
                .param(id)
                .query(String.class)
                .optional()
                .map(json::readTree);
    }

    Optional<Integer> versionNumber(UUID id) {
        return jdbc.sql("select n from career.cv_versions where id = ?").param(id).query(Integer.class).optional();
    }
}
