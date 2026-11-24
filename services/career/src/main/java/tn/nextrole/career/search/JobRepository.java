package tn.nextrole.career.search;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SQL on the shared offers of the deep search (career.jobs) and its runs (career.search_runs). */
@Repository
public class JobRepository {

    public record Job(UUID id, String key, String source, String zone, String title, String company, String location,
                      String url, String description, String employmentType, boolean remote, String applyEmail,
                      LocalDate postedAt, LocalDate validThrough, OffsetDateTime foundAt) {
    }

    record Run(UUID id, OffsetDateTime startedAt, OffsetDateTime finishedAt, boolean byAdmin, String status, int read,
               int added, int pages, JsonNode log, JsonNode sources) {
    }

    private static final String JOB = "id, key, source, zone, title, company, location, url, description, employment_type, remote, "
            + "apply_email, posted_at, valid_through, found_at";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    JobRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public Optional<Job> find(UUID id) {
        return jdbc.sql("select " + JOB + " from career.jobs where id = ?").param(id).query(this::jobRow).optional();
    }

    /** The offers found in the last {@code days} days, the newest first. */
    List<Job> recent(int days, int limit) {
        return jdbc.sql("select " + JOB + " from career.jobs where found_at > now() - make_interval(days => ?) "
                        + "and (valid_through is null or valid_through >= current_date) order by found_at desc limit ?")
                .params(days, limit)
                .query(this::jobRow)
                .list();
    }

    /** How many offers of the last {@code days} days are still open. */
    int countRecent(int days) {
        return jdbc.sql("select count(*) from career.jobs where found_at > now() - make_interval(days => ?) "
                        + "and (valid_through is null or valid_through >= current_date)")
                .param(days).query(Integer.class).single();
    }

    /** When the last run started, or null. */
    OffsetDateTime lastRunStart() {
        return jdbc.sql("select max(started_at) from career.search_runs").query(OffsetDateTime.class).list().stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
    }

    Set<String> knownKeys() {
        return new HashSet<>(jdbc.sql("select key from career.jobs").query(String.class).list());
    }

    /** Saves the offers not seen before; returns how many were new. */
    int insert(UUID runId, List<Sources.Found> jobs) {
        int added = 0;
        for (Sources.Found j : jobs) {
            added += jdbc.sql("""
                            insert into career.jobs (key, source, zone, title, company, location, url, description, employment_type,
                                                     remote, apply_email, posted_at, valid_through, run_id)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict (key) do nothing""")
                    .params(j.key(), j.source(), j.zone(), j.title(), j.company(), j.location(), j.url(), j.description(),
                            j.employmentType(), j.remote(), j.applyEmail(), j.postedAt(), j.validThrough(), runId)
                    .update();
        }
        return added;
    }

    record Counts(int jobs, int lastDay, int tunisia, int world) {
    }

    Counts counts() {
        return jdbc.sql("""
                        select count(*) as jobs, count(*) filter (where found_at > now() - interval '24 hours') as last_day,
                               count(*) filter (where zone = 'tunisia') as tunisia, count(*) filter (where zone = 'world') as world
                        from career.jobs""")
                .query((rs, n) -> new Counts(rs.getInt("jobs"), rs.getInt("last_day"), rs.getInt("tunisia"), rs.getInt("world")))
                .single();
    }

    /** Counts for the admin overview (S04), as system: no name, no content. */
    java.util.Map<String, Integer> overview() {
        return jdbc.sql("""
                        select (select count(*) from career.profiles) as profiles,
                               (select count(*) from career.cvs) as cvs,
                               (select count(*) from career.interviews where status = 'done') as interviews_done,
                               (select count(*) from career.applications) as applications,
                               (select count(*) from career.applications where sent_at is not null) as applications_sent,
                               (select count(*) from career.applications where cv is not null) as offer_cvs""")
                .query((rs, n) -> java.util.Map.of("profiles", rs.getInt("profiles"), "cvs", rs.getInt("cvs"),
                        "interviewsDone", rs.getInt("interviews_done"), "applications", rs.getInt("applications"),
                        "applicationsSent", rs.getInt("applications_sent"), "offerCvs", rs.getInt("offer_cvs")))
                .single();
    }

    // ---------------------------------------------------------------- runs

    UUID startRun(boolean byAdmin) {
        return jdbc.sql("insert into career.search_runs (by_admin, status) values (?, 'running') returning id")
                .param(byAdmin)
                .query(UUID.class)
                .single();
    }

    void progress(UUID runId, List<String> log) {
        jdbc.sql("update career.search_runs set log = cast(? as jsonb) where id = ?")
                .params(json.writeValueAsString(log), runId)
                .update();
    }

    void finishRun(UUID runId, String status, int read, int added, int pages, List<String> log, JsonNode sources) {
        jdbc.sql("""
                        update career.search_runs set status = ?, read = ?, added = ?, pages = ?, log = cast(? as jsonb),
                               sources = cast(? as jsonb), finished_at = now()
                        where id = ?""")
                .params(status, read, added, pages, json.writeValueAsString(log), json.writeValueAsString(sources), runId)
                .update();
    }

    /** A run left « running » by a stopped pod is closed as failed when the next one starts. */
    void closeStale() {
        jdbc.sql("update career.search_runs set status = 'failed', finished_at = now() "
                + "where status in ('queued', 'running') and started_at < now() - interval '2 hours'").update();
    }

    List<Run> runs(int limit) {
        return jdbc.sql("select id, started_at, finished_at, by_admin, status, read, added, pages, log::text as log, "
                        + "sources::text as sources from career.search_runs order by started_at desc limit ?")
                .param(limit)
                .query((rs, n) -> new Run(rs.getObject("id", UUID.class), rs.getObject("started_at", OffsetDateTime.class),
                        rs.getObject("finished_at", OffsetDateTime.class), rs.getBoolean("by_admin"), rs.getString("status"),
                        rs.getInt("read"), rs.getInt("added"), rs.getInt("pages"), json.readTree(rs.getString("log")),
                        json.readTree(rs.getString("sources"))))
                .list();
    }

    /** The words the members look for: their target jobs and keywords (as system, no name). */
    List<String> memberKeywords() {
        return jdbc.sql("""
                        select distinct trim(k) as k from (
                          select regexp_split_to_table(coalesce(doc->>'target', '') || ',' || coalesce(doc->>'alsoOpen', ''), '[,;/]') as k
                          from career.profiles
                          union all
                          select jsonb_array_elements_text(case when jsonb_typeof(doc->'keywords') = 'array' then doc->'keywords' else '[]'::jsonb end)
                          from career.profiles) words
                        where length(trim(k)) between 2 and 60 limit 300""")
                .query(String.class)
                .list();
    }

    int members() {
        return jdbc.sql("select count(*) from career.profiles").query(Integer.class).single();
    }

    /** True when a member works remotely or accepts it: the remote-job APIs are read then. */
    boolean someoneRemote() {
        return jdbc.sql("select exists (select 1 from career.profiles where doc->'workModes' @> '[\"remote\"]'::jsonb)")
                .query(Boolean.class)
                .single();
    }

    private Job jobRow(ResultSet rs, int n) throws SQLException {
        return new Job(rs.getObject("id", UUID.class), rs.getString("key"), rs.getString("source"), rs.getString("zone"),
                rs.getString("title"), rs.getString("company"), rs.getString("location"), rs.getString("url"),
                rs.getString("description"), rs.getString("employment_type"), rs.getBoolean("remote"), rs.getString("apply_email"),
                rs.getObject("posted_at", LocalDate.class), rs.getObject("valid_through", LocalDate.class),
                rs.getObject("found_at", OffsetDateTime.class));
    }
}
