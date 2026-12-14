package tn.nextrole.career.profile;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SQL on career.profiles. Row-level security keeps each candidate to their own row. */
@Repository
public class ProfileRepository {

    public record Row(UUID userId, JsonNode doc, OffsetDateTime onboardingDoneAt, OffsetDateTime createdAt,
                      OffsetDateTime updatedAt) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    ProfileRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public Optional<Row> find(UUID userId) {
        return jdbc.sql("select user_id, doc::text as doc, onboarding_done_at, created_at, updated_at from career.profiles where user_id = ?")
                .param(userId)
                .query((rs, n) -> new Row(rs.getObject("user_id", UUID.class), json.readTree(rs.getString("doc")),
                        rs.getObject("onboarding_done_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("updated_at", OffsetDateTime.class)))
                .optional();
    }

    public void save(UUID userId, JsonNode doc) {
        jdbc.sql("""
                        insert into career.profiles (user_id, doc) values (?, cast(? as jsonb))
                        on conflict (user_id) do update set doc = excluded.doc, updated_at = now()""")
                .params(userId, json.writeValueAsString(doc))
                .update();
    }

    public void onboardingDone(UUID userId) {
        jdbc.sql("""
                        insert into career.profiles (user_id, onboarding_done_at) values (?, now())
                        on conflict (user_id) do update set onboarding_done_at = coalesce(career.profiles.onboarding_done_at, now())""")
                .param(userId)
                .update();
    }

    /** Every row of the candidate in career (account.user_deleted). */
    public void deleteEverythingOf(UUID userId) {
        jdbc.sql("delete from career.auto_apply_seen where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.auto_apply_items where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.auto_apply_runs where user_id = ?").param(userId).update();
        // The roadmap steps and the daily scores go with their job
        jdbc.sql("delete from career.paths where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.path_boards where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.auto_apply where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.abroad_steps where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.assistant_threads where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.job_fits where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.growth_items where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.growth_plans where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.github_repos where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.applications where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.interviews where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.cv_target_questions where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.cv_versions where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.cvs where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.photos where user_id = ?").param(userId).update();
        jdbc.sql("delete from career.profiles where user_id = ?").param(userId).update();
    }
}
