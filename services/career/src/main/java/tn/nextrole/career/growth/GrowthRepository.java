package tn.nextrole.career.growth;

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

/** SQL of « Progresser »: the plan of each candidate and its items (RLS: the candidate's own rows). */
@Repository
class GrowthRepository {

    record PlanRow(UUID userId, String role, UUID cvId, JsonNode market, JsonNode advice, OffsetDateTime createdAt,
                   OffsetDateTime updatedAt) {
    }

    record ItemRow(UUID id, int phase, String phaseTitle, int position, String kind, String ref, String title, String priority,
                   int weeks, JsonNode detail, String status, String profileStatus, OffsetDateTime doneAt) {
    }

    /** A CV the role can be read from: its name, target role and tree. */
    record CvChoice(UUID id, String name, String targetRole, boolean primary, JsonNode tree) {
    }

    private static final String ITEM = "id, phase, phase_title, position, kind, ref, title, priority, weeks, detail, status, "
            + "profile_status, done_at";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    GrowthRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    List<CvChoice> cvs(UUID userId) {
        return jdbc.sql("select id, name, target_role, is_primary, tree from career.cvs where user_id = ? "
                        + "order by is_primary desc, updated_at desc limit 20")
                .param(userId)
                .query((rs, n) -> new CvChoice(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("target_role"),
                        rs.getBoolean("is_primary"), json.readTree(rs.getString("tree"))))
                .list();
    }

    Optional<PlanRow> plan(UUID userId) {
        return jdbc.sql("select user_id, role, cv_id, market, advice, created_at, updated_at from career.growth_plans where user_id = ?")
                .param(userId)
                .query((rs, n) -> new PlanRow(rs.getObject("user_id", UUID.class), rs.getString("role"), rs.getObject("cv_id", UUID.class),
                        json.readTree(rs.getString("market")), json.readTree(rs.getString("advice")),
                        rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class)))
                .optional();
    }

    void savePlan(UUID userId, String role, UUID cvId, Object market, Object advice) {
        jdbc.sql("""
                        insert into career.growth_plans (user_id, role, cv_id, market, advice)
                        values (?, ?, ?, cast(? as jsonb), cast(? as jsonb))
                        on conflict (user_id) do update set role = excluded.role, cv_id = excluded.cv_id, market = excluded.market,
                            advice = excluded.advice, created_at = now(), updated_at = now()""")
                .params(userId, role, cvId, json.writeValueAsString(market), json.writeValueAsString(advice))
                .update();
    }

    List<ItemRow> items(UUID userId) {
        return jdbc.sql("select " + ITEM + " from career.growth_items where user_id = ? order by phase, position")
                .param(userId).query(this::itemRow).list();
    }

    Optional<ItemRow> item(UUID userId, UUID id) {
        return jdbc.sql("select " + ITEM + " from career.growth_items where user_id = ? and id = ?")
                .params(userId, id).query(this::itemRow).optional();
    }

    /** A new plan keeps what was started or done; the items still « à faire » make way for the new ones. */
    void deleteTodo(UUID userId) {
        jdbc.sql("delete from career.growth_items where user_id = ? and status = 'todo'").param(userId).update();
    }

    void moveKept(UUID userId, String title) {
        jdbc.sql("update career.growth_items set phase = 1, phase_title = ?, updated_at = now() where user_id = ?")
                .params(title, userId).update();
    }

    void insertItem(UUID userId, int phase, String phaseTitle, int position, Advice.Rec rec) {
        jdbc.sql("""
                        insert into career.growth_items (user_id, phase, phase_title, position, kind, ref, title, priority, weeks, detail)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb))""")
                .params(userId, phase, phaseTitle, position, rec.kind(), rec.ref(), rec.title(), rec.priority(), rec.weeks(),
                        json.writeValueAsString(detail(rec)))
                .update();
    }

    static java.util.Map<String, Object> detail(Advice.Rec rec) {
        java.util.Map<String, Object> d = new java.util.LinkedHashMap<>();
        d.put("why", rec.why());
        d.put("answers", rec.answers());
        d.put("practice", rec.practice());
        d.put("cvAfter", rec.cvAfter());
        d.put("resources", rec.resources());
        d.put("offers", rec.offers());
        return d;
    }

    void status(UUID userId, UUID id, String status, String profileStatus, boolean done) {
        jdbc.sql("""
                        update career.growth_items set status = ?, profile_status = ?,
                            done_at = case when ? then coalesce(done_at, now()) else null end, updated_at = now()
                        where user_id = ? and id = ?""")
                .params(status, profileStatus, done, userId, id)
                .update();
    }

    void profileStatus(UUID userId, UUID id, String profileStatus) {
        jdbc.sql("update career.growth_items set profile_status = ?, updated_at = now() where user_id = ? and id = ?")
                .params(profileStatus, userId, id).update();
    }

    private ItemRow itemRow(ResultSet rs, int n) throws SQLException {
        return new ItemRow(rs.getObject("id", UUID.class), rs.getInt("phase"), rs.getString("phase_title"), rs.getInt("position"),
                rs.getString("kind"), rs.getString("ref"), rs.getString("title"), rs.getString("priority"), rs.getInt("weeks"),
                json.readTree(rs.getString("detail")), rs.getString("status"), rs.getString("profile_status"),
                rs.getObject("done_at", OffsetDateTime.class));
    }
}
