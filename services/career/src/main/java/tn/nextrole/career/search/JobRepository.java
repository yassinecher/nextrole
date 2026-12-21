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

    /** These offers, in no order; an unknown id is missing. */
    public List<Job> all(java.util.Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : jdbc.sql("select " + JOB + " from career.jobs where id = any(?)")
                .param(ids.toArray(UUID[]::new))
                .query(this::jobRow)
                .list();
    }

    /** The newest offer of a company, closed or not; the sites write its name in several ways. */
    Optional<Job> newestOf(String companyKey) {
        return of(Set.of(companyKey), 400, 1).stream().findFirst();
    }

    /** The offers of these companies ({@link Companies#key}) in the last {@code days} days, closed ones too, the newest first. */
    public List<Job> of(Set<String> companyKeys, int days, int limit) {
        String[] names = jdbc.sql("select distinct company from career.jobs where found_at > now() - make_interval(days => ?) and company <> ''")
                .param(days).query(String.class).list().stream().filter(n -> companyKeys.contains(Companies.key(n))).toArray(String[]::new);
        return names.length == 0 ? List.of() : jdbc.sql("select " + JOB + " from career.jobs where company = any(?) "
                        + "and found_at > now() - make_interval(days => ?) order by found_at desc limit ?")
                .params(names, days, limit)
                .query(this::jobRow)
                .list();
    }

    /** The offers found in the last {@code days} days, the newest first. */
    List<Job> recent(int days, int limit) {
        return jdbc.sql("select " + JOB + " from career.jobs where found_at > now() - make_interval(days => ?) "
                        + "and closed_at is null and (valid_through is null or valid_through >= current_date) order by found_at desc limit ?")
                .params(days, limit)
                .query(this::jobRow)
                .list();
    }

    /**
     * A fingerprint of the open offers {@link #recent} would read: how many, the newest, and a hash of
     * their short fields. Cheap (no description read); a new value means the offers changed.
     */
    String state(int days) {
        return jdbc.sql("""
                        select count(*) || ':' || coalesce(max(found_at)::text, '') || ':' || coalesce(sum(hashtext(
                                 id::text || '|' || title || '|' || company || '|' || location || '|' || zone || '|' || source || '|'
                                 || url || '|' || employment_type || '|' || remote::text || '|' || coalesce(posted_at::text, '')
                                 || '|' || coalesce(valid_through::text, '') || '|' || length(description)::text))::text, '0')
                        from career.jobs where found_at > now() - make_interval(days => ?)
                          and closed_at is null and (valid_through is null or valid_through >= current_date)""")
                .param(days).query(String.class).single();
    }

    /** When the last run ended, or null. */
    String lastRunEnd() {
        return jdbc.sql("select finished_at from career.search_runs order by started_at desc limit 1")
                .query(OffsetDateTime.class).list().stream().filter(java.util.Objects::nonNull).map(OffsetDateTime::toString)
                .findFirst().orElse(null);
    }

    /** How many offers of the last {@code days} days are still open. */
    int countRecent(int days) {
        return jdbc.sql("select count(*) from career.jobs where found_at > now() - make_interval(days => ?) "
                        + "and closed_at is null and (valid_through is null or valid_through >= current_date)")
                .param(days).query(Integer.class).single();
    }

    /** An offer to check again: still open at its source? */
    record ToCheck(UUID id, String source, String url) {
    }

    /**
     * Open offers of the checked sources found more than {@code afterDays} days ago and not checked in
     * the last 3 days, the longest unchecked first.
     */
    List<ToCheck> toCheck(List<String> sources, int afterDays, int maxAgeDays, int limit) {
        if (sources.isEmpty() || limit <= 0) {
            return List.of();
        }
        return jdbc.sql("""
                        select id, source, url from career.jobs
                        where closed_at is null and source = any(?) and found_at < now() - make_interval(days => ?)
                          and found_at > now() - make_interval(days => ?)
                          and (checked_at is null or checked_at < now() - interval '3 days')
                        order by coalesce(checked_at, found_at) limit ?""")
                .params(sources.toArray(String[]::new), afterDays, maxAgeDays, limit)
                .query((rs, n) -> new ToCheck(rs.getObject("id", UUID.class), rs.getString("source"), rs.getString("url")))
                .list();
    }

    /** The open offers of a source that its full list of active offers no longer has: closed. How many. */
    int closeMissing(String source, Set<String> activeKeys) {
        return jdbc.sql("""
                        update career.jobs set closed_at = now(), checked_at = now()
                        where closed_at is null and source = ? and not (key = any(?))""")
                .params(source, activeKeys.toArray(String[]::new))
                .update();
    }

    /**
     * Offers that cannot be read again (LinkedIn is never opened from here): closed once their end date passed, or this many days
     * after they were published. How many.
     */
    int closeAged(int days) {
        return jdbc.sql("""
                        update career.jobs set closed_at = now()
                        where closed_at is null
                          and (valid_through < current_date or coalesce(posted_at, found_at::date) < current_date - ?)""")
                .param(days)
                .update();
    }

    /** The result of a check: closed now, or still open (with the end date the page gave). */
    void checked(UUID id, boolean closed, LocalDate validThrough) {
        jdbc.sql("""
                        update career.jobs set checked_at = now(), closed_at = case when ? then now() else closed_at end,
                               valid_through = coalesce(?, valid_through)
                        where id = ?""")
                .params(closed, validThrough, id)
                .update();
    }

    /** The summaries kept for these offers. */
    /** Why the automatic search left each offer aside for this person: its reason and its own words (last 30 days). */
    java.util.Map<UUID, String[]> leftAside(UUID userId) {
        java.util.Map<UUID, String[]> out = new java.util.HashMap<>();
        jdbc.sql("""
                        select distinct on (job_id) job_id, reason, detail from career.auto_apply_seen
                        where user_id = ? and decision = 'left' and reason not in ('later', 'company', 'duplicate', 'no_contact') and at > now() - interval '30 days'
                        order by job_id, at desc""")
                .param(userId)
                .query((rs, n) -> out.put(rs.getObject("job_id", UUID.class), new String[] {rs.getString("reason"), rs.getString("detail")}))
                .list();
        return out;
    }

    java.util.Map<UUID, String> summaries(java.util.Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Map<UUID, String> out = new java.util.HashMap<>();
        jdbc.sql("select job_id, summary from career.job_summaries where job_id = any(?)")
                .param(ids.toArray(UUID[]::new))
                .query((rs, n) -> out.put(rs.getObject("job_id", UUID.class), rs.getString("summary")))
                .list();
        return out;
    }

    /** « Pourquoi elle vous va » kept for this member and this version of their profile. */
    java.util.Map<UUID, String> fits(UUID userId, String version, java.util.Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Map<UUID, String> out = new java.util.HashMap<>();
        jdbc.sql("select job_id, why from career.job_fits where user_id = ? and version = ? and job_id = any(?)")
                .params(userId, version, ids.toArray(UUID[]::new))
                .query((rs, n) -> out.put(rs.getObject("job_id", UUID.class), rs.getString("why")))
                .list();
        return out;
    }

    /** Kept once: the first summary of an offer stays. Written as system (the summary has nothing personal). */
    void saveSummary(UUID jobId, String summary) {
        jdbc.sql("insert into career.job_summaries (job_id, summary) values (?, ?) on conflict (job_id) do nothing")
                .params(jobId, summary)
                .update();
    }

    void saveFit(UUID userId, UUID jobId, String version, String why) {
        jdbc.sql("""
                        insert into career.job_fits (user_id, job_id, version, why) values (?, ?, ?, ?)
                        on conflict (user_id, job_id) do update set version = excluded.version, why = excluded.why, created_at = now()""")
                .params(userId, jobId, version, why)
                .update();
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
                                                     remote, apply_email, posted_at, valid_through, run_id, company_page, company_site)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict (key) do nothing""")
                    .params(j.key(), j.source(), j.zone(), j.title(), j.company(), j.location(), j.url(), j.description(),
                            j.employmentType(), j.remote(), j.applyEmail(), j.postedAt(), j.validThrough(), runId, j.companyPage(),
                            j.companySite())
                    .update();
        }
        return added;
    }

    /** Where the offer's site says more of the company. */
    record CompanyLinks(String page, String site) {
    }

    CompanyLinks companyLinks(UUID id) {
        return jdbc.sql("select company_page, company_site from career.jobs where id = ?").param(id)
                .query((rs, n) -> new CompanyLinks(rs.getString(1), rs.getString(2))).optional().orElse(null);
    }

    void companyPage(UUID id, String page) {
        jdbc.sql("update career.jobs set company_page = ? where id = ?").params(Text.cut(page, 400), id).update();
    }

    /** The newest open offers that give no address themselves: their companies' contacts are looked for. */
    List<Job> withoutContact(int limit) {
        return jdbc.sql("select " + JOB + " from career.jobs where apply_email is null and company <> '' and closed_at is null "
                        + "and (valid_through is null or valid_through >= current_date) and found_at > now() - interval '30 days' "
                        + "order by found_at desc limit ?")
                .param(limit)
                .query(this::jobRow)
                .list();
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

    /** The words the members look for: their target jobs, their keywords and the jobs chosen in « Mes métiers » (as system, no name). */
    List<String> memberKeywords() {
        return jdbc.sql("""
                        select distinct trim(k) as k from (
                          select regexp_split_to_table(coalesce(doc->>'target', '') || ',' || coalesce(doc->>'alsoOpen', ''), '[,;/]') as k
                          from career.profiles
                          union all
                          select jsonb_array_elements_text(case when jsonb_typeof(doc->'keywords') = 'array' then doc->'keywords' else '[]'::jsonb end)
                          from career.profiles
                          union all
                          select jsonb_array_elements_text(case when jsonb_typeof(analysis->'keywords') = 'array' then analysis->'keywords' else '[]'::jsonb end)
                          from career.paths where status = 'chosen'
                          union all
                          select jsonb_array_elements_text(keywords) from career.auto_apply where enabled) words
                        where length(trim(k)) between 2 and 60 limit 300""")
                .query(String.class)
                .list();
    }

    int members() {
        return jdbc.sql("select count(*) from career.profiles").query(Integer.class).single();
    }

    /** True when a member works remotely or accepts it: the remote-job APIs are read then. */
    boolean someoneRemote() {
        // The profile, or the automatic applications set for remote work or for the whole world
        return jdbc.sql("""
                        select exists (select 1 from career.profiles where doc->'workModes' @> '["remote"]'::jsonb)
                            or exists (select 1 from career.auto_apply where enabled and (zone in ('all', 'world') or modes @> '["remote"]'::jsonb))""")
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
