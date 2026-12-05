package tn.nextrole.career.cv;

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
 * SQL on career.cvs and career.cv_versions. Every query names the candidate as well as the CV, on top
 * of row-level security: an id of someone else's CV finds nothing.
 */
@Repository
class CvRepository {

    /** What « Mes CV » shows of a CV. */
    record Meta(UUID id, String name, String targetRole, String sector, UUID applicationId, UUID jobId, boolean primary) {
    }

    record CvRow(Meta meta, JsonNode tree, int version, OffsetDateTime updatedAt) {
        UUID id() {
            return meta.id();
        }
    }

    record Summary(UUID id, String name, String targetRole, String sector, UUID applicationId, UUID jobId, boolean primary,
                   String template, int version, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    record VersionRow(UUID id, int n, String note, OffsetDateTime createdAt) {
    }

    record VersionTree(UUID id, int n, String note, OffsetDateTime createdAt, JsonNode tree) {
    }

    /** Versions kept per CV; older ones are dropped. */
    static final int KEPT = 50;

    private static final String COLUMNS = """
            id, name, target_role, sector, application_id, job_id, is_primary, tree::text as tree, version, updated_at""";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    CvRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    List<Summary> list(UUID userId) {
        return jdbc.sql("""
                        select id, name, target_role, sector, application_id, job_id, is_primary,
                               coalesce(tree -> 'design' ->> 'template', 'original') as template, version, created_at, updated_at
                        from career.cvs where user_id = ? order by is_primary desc, updated_at desc""")
                .param(userId)
                .query((rs, n) -> new Summary(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("target_role"),
                        rs.getString("sector"), rs.getObject("application_id", UUID.class), rs.getObject("job_id", UUID.class),
                        rs.getBoolean("is_primary"), rs.getString("template"), rs.getInt("version"),
                        rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class)))
                .list();
    }

    Optional<CvRow> find(UUID userId, UUID cvId) {
        return jdbc.sql("select " + COLUMNS + " from career.cvs where user_id = ? and id = ?")
                .params(userId, cvId)
                .query((rs, n) -> row(rs))
                .optional();
    }

    Optional<CvRow> primary(UUID userId) {
        return jdbc.sql("select " + COLUMNS + " from career.cvs where user_id = ? and is_primary")
                .param(userId)
                .query((rs, n) -> row(rs))
                .optional();
    }

    /** Locks the candidate's CVs (a deletion, a new primary) and returns their ids, the primary first. */
    List<UUID> lockAll(UUID userId) {
        return jdbc.sql("select id from career.cvs where user_id = ? order by is_primary desc, updated_at desc for update")
                .param(userId)
                .query(UUID.class)
                .list();
    }

    /** A new CV; the first one of a candidate is their primary CV. */
    UUID insert(UUID userId, Meta meta, JsonNode tree) {
        return jdbc.sql("""
                        insert into career.cvs (user_id, name, target_role, sector, application_id, job_id, is_primary, tree)
                        values (?, ?, ?, ?, ?, ?, not exists (select 1 from career.cvs where user_id = ? and is_primary), cast(? as jsonb))
                        returning id""")
                .params(userId, meta.name(), meta.targetRole(), meta.sector(), meta.applicationId(), meta.jobId(), userId,
                        json.writeValueAsString(tree))
                .query(UUID.class)
                .single();
    }

    /** Replaces the tree (made again from the profile, a version taken back); the edit counter goes on. */
    void replace(UUID userId, UUID cvId, JsonNode tree) {
        jdbc.sql("""
                        update career.cvs set tree = cast(? as jsonb), version = version + 1, updated_at = now()
                        where user_id = ? and id = ?""")
                .params(json.writeValueAsString(tree), userId, cvId)
                .update();
    }

    /** Saves when nobody saved in between: false when {@code expected} is not the current version any more. */
    boolean update(UUID userId, UUID cvId, JsonNode tree, int expected) {
        return jdbc.sql("""
                        update career.cvs set tree = cast(? as jsonb), version = version + 1, updated_at = now()
                        where user_id = ? and id = ? and version = ?""")
                .params(json.writeValueAsString(tree), userId, cvId, expected)
                .update() > 0;
    }

    boolean details(UUID userId, UUID cvId, String name, String targetRole, String sector, UUID applicationId, UUID jobId) {
        return jdbc.sql("""
                        update career.cvs set name = ?, target_role = ?, sector = ?, application_id = ?, job_id = ?, updated_at = now()
                        where user_id = ? and id = ?""")
                .params(name, targetRole, sector, applicationId, jobId, userId, cvId)
                .update() > 0;
    }

    /** Within a transaction that holds {@link #lockAll}: the old primary first, for the partial unique index. */
    void setPrimary(UUID userId, UUID cvId) {
        jdbc.sql("update career.cvs set is_primary = false where user_id = ? and is_primary and id <> ?").params(userId, cvId).update();
        jdbc.sql("update career.cvs set is_primary = true where user_id = ? and id = ?").params(userId, cvId).update();
    }

    /** The CV and, by cascade, its versions. */
    void delete(UUID userId, UUID cvId) {
        jdbc.sql("delete from career.cvs where user_id = ? and id = ?").params(userId, cvId).update();
    }

    /**
     * Keeps a version. Without a note (the editor saving as the candidate types), the last version
     * without a note of the last ten minutes is updated instead: one version per stretch of work.
     */
    void snapshot(UUID userId, UUID cvId, JsonNode tree, String note) {
        String body = json.writeValueAsString(tree);
        if (note == null) {
            int updated = jdbc.sql("""
                            update career.cv_versions set tree = cast(? as jsonb), created_at = now()
                            where id = (select id from career.cv_versions where user_id = ? and cv_id = ? order by n desc limit 1)
                              and note is null and created_at > now() - interval '10 minutes'""")
                    .params(body, userId, cvId)
                    .update();
            if (updated > 0) {
                return;
            }
        }
        jdbc.sql("""
                        insert into career.cv_versions (user_id, cv_id, n, tree, note)
                        select cast(? as uuid), cast(? as uuid), coalesce(max(n), 0) + 1, cast(? as jsonb), cast(? as text)
                        from career.cv_versions where user_id = ? and cv_id = ?""")
                .params(userId, cvId, body, note, userId, cvId)
                .update();
        jdbc.sql("""
                        delete from career.cv_versions
                        where user_id = ? and cv_id = ?
                          and n <= (select max(n) - ? from career.cv_versions where user_id = ? and cv_id = ?)""")
                .params(userId, cvId, KEPT, userId, cvId)
                .update();
    }

    List<VersionRow> versions(UUID userId, UUID cvId) {
        return jdbc.sql("select id, n, note, created_at from career.cv_versions where user_id = ? and cv_id = ? order by n desc")
                .params(userId, cvId)
                .query((rs, n) -> new VersionRow(rs.getObject("id", UUID.class), rs.getInt("n"), rs.getString("note"),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    Optional<VersionTree> version(UUID userId, UUID cvId, UUID versionId) {
        return jdbc.sql("""
                        select id, n, note, created_at, tree::text as tree from career.cv_versions
                        where user_id = ? and cv_id = ? and id = ?""")
                .params(userId, cvId, versionId)
                .query((rs, n) -> new VersionTree(rs.getObject("id", UUID.class), rs.getInt("n"), rs.getString("note"),
                        rs.getObject("created_at", OffsetDateTime.class), json.readTree(rs.getString("tree"))))
                .optional();
    }

    /** An application of this candidate (a CV may be linked to it). */
    boolean ownsApplication(UUID userId, UUID applicationId) {
        return jdbc.sql("select exists (select 1 from career.applications where user_id = ? and id = ?)")
                .params(userId, applicationId)
                .query(Boolean.class)
                .single();
    }

    boolean jobExists(UUID jobId) {
        return jdbc.sql("select exists (select 1 from career.jobs where id = ?)").param(jobId).query(Boolean.class).single();
    }

    private CvRow row(ResultSet rs) throws SQLException {
        Meta meta = new Meta(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("target_role"), rs.getString("sector"),
                rs.getObject("application_id", UUID.class), rs.getObject("job_id", UUID.class), rs.getBoolean("is_primary"));
        return new CvRow(meta, json.readTree(rs.getString("tree")), rs.getInt("version"),
                rs.getObject("updated_at", OffsetDateTime.class));
    }
}
