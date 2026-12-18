package tn.nextrole.career.apply;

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

/** SQL on career.applications and their events. Row-level security keeps each candidate to their own rows. */
@Repository
class ApplicationRepository {

    record Row(UUID id, UUID userId, String title, String company, String city, String url, String source, UUID jobId,
               String foundOn, String text, String language, JsonNode requirements, String contactEmail, String stage,
               LocalDate sentAt, String nextKind, OffsetDateTime nextAt, String nextNote, String notes,
               OffsetDateTime textChangedAt, JsonNode cv, JsonNode cvPlan, String cvLang, Integer cvFromVersion,
               OffsetDateTime cvMadeAt, String letter, String letterLang, boolean letterEdited, JsonNode letterProblems,
               OffsetDateTime letterMadeAt, JsonNode followUp, JsonNode prep, OffsetDateTime prepMadeAt,
               OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    record EventRow(UUID id, String kind, String text, OffsetDateTime at) {
    }

    record NewRow(String title, String company, String city, String url, String source, UUID jobId, String foundOn,
                  String text, String language, JsonNode requirements, String contactEmail) {
    }

    private static final String COLUMNS = """
            id, user_id, title, company, city, url, source, job_id, found_on, text, language, requirements::text as requirements,
            contact_email, stage, sent_at, next_kind, next_at, next_note, notes, text_changed_at, cv::text as cv,
            cv_plan::text as cv_plan, cv_lang, cv_from_version, cv_made_at, letter, letter_lang, letter_edited,
            letter_problems::text as letter_problems, letter_made_at, follow_up::text as follow_up, prep::text as prep,
            prep_made_at, created_at, updated_at""";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /**
     * What the person's own public repositories show, as « Progresser » read them (career.github_repos, RLS: their own rows):
     * the facts a CV for an offer may use besides the CV and the profile.
     */
    List<String> proven(UUID userId) {
        return proven(userId, java.util.Set.of());
    }

    /** The address of a repository as the profile and the analysis both write it. */
    static String address(String url) {
        return url == null ? "" : url.strip().toLowerCase(java.util.Locale.ROOT).replaceAll("(\\.git)?/*$", "");
    }

    /** What the code of each repository proved; one tied to an entry of the profile ({@code tied}) is said with that entry. */
    List<String> proven(UUID userId, java.util.Set<String> tied) {
        return jdbc.sql("select name, analysis::text as analysis from career.github_repos where user_id = ? and own and analysis is not null "
                        + "order by read_at desc limit 8")
                .param(userId)
                .query((rs, n) -> {
                    JsonNode a = json.readTree(rs.getString("analysis"));
                    if (tied.contains(address(a.path("url").asString("")))) {
                        return "";
                    }
                    StringBuilder b = new StringBuilder("Projet (code lu sur GitHub) : ").append(a.path("title").asString(rs.getString("name")));
                    String summary = a.path("summary").asString("");
                    if (!summary.isBlank()) {
                        b.append(". ").append(summary);
                    }
                    List<String> tools = a.path("technologies").valueStream().map(x -> x.asString("")).filter(x -> !x.isBlank()).limit(12).toList();
                    if (!tools.isEmpty()) {
                        b.append("\n  Outils : ").append(String.join(", ", tools));
                    }
                    a.path("features").forEach(f -> b.append("\n  Fait : ").append(f.path("text").asString("")));
                    a.path("bullets").forEach(f -> b.append("\n  Fait : ").append(f.path("text").asString("")));
                    List<String> practices = a.path("practices").valueStream().map(x -> x.asString("")).filter(x -> !x.isBlank()).toList();
                    if (!practices.isEmpty()) {
                        b.append("\n  Pratiques : ").append(String.join(", ", practices));
                    }
                    return b.toString();
                })
                .list().stream().filter(x -> !x.isEmpty()).toList();
    }

    /** What the code of a repository tied to an entry proved, in that entry's block: its features, each once. */
    java.util.Map<String, List<String>> provenByAddress(UUID userId) {
        java.util.Map<String, List<String>> out = new java.util.LinkedHashMap<>();
        jdbc.sql("select analysis::text as analysis from career.github_repos where user_id = ? and own and analysis is not null order by read_at desc limit 8")
                .param(userId)
                .query((rs, n) -> json.readTree(rs.getString("analysis")))
                .list()
                .forEach(a -> {
                    List<String> lines = new java.util.ArrayList<>();
                    a.path("features").forEach(f -> lines.add(f.path("text").asString("")));
                    a.path("bullets").forEach(f -> lines.add(f.path("text").asString("")));
                    out.putIfAbsent(address(a.path("url").asString("")), lines.stream().filter(l -> !l.isBlank()).distinct().toList());
                });
        return out;
    }

    ApplicationRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    List<Row> list(UUID userId) {
        return jdbc.sql("select " + COLUMNS + " from career.applications where user_id = ? order by updated_at desc limit 300")
                .param(userId)
                .query(this::applicationRow)
                .list();
    }

    Optional<Row> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from career.applications where id = ?").param(id).query(this::applicationRow).optional();
    }

    Optional<UUID> byJob(UUID userId, UUID jobId) {
        return jdbc.sql("select id from career.applications where user_id = ? and job_id = ?")
                .params(userId, jobId).query(UUID.class).optional();
    }

    /** The offers of the search already in the candidate's applications: job id → application id. */
    java.util.Map<UUID, UUID> appliedJobs(UUID userId) {
        java.util.Map<UUID, UUID> out = new java.util.HashMap<>();
        jdbc.sql("select job_id, id from career.applications where user_id = ? and job_id is not null")
                .param(userId)
                .query(rs -> {
                    out.put(rs.getObject("job_id", UUID.class), rs.getObject("id", UUID.class));
                });
        return out;
    }

    UUID create(UUID userId, NewRow r) {
        return jdbc.sql("""
                        insert into career.applications (user_id, title, company, city, url, source, job_id, found_on, text, language,
                                                         requirements, contact_email)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?) returning id""")
                .params(userId, r.title(), r.company(), r.city(), r.url(), r.source(), r.jobId(), r.foundOn(), r.text(),
                        r.language(), json.writeValueAsString(r.requirements()), r.contactEmail())
                .query(UUID.class)
                .single();
    }

    boolean updateFacts(UUID id, String title, String company, String city, String url, String text, boolean textChanged,
                        JsonNode requirements, String contactEmail) {
        return jdbc.sql("""
                        update career.applications set title = ?, company = ?, city = ?, url = ?, text = ?,
                               text_changed_at = case when ? then now() else text_changed_at end,
                               requirements = cast(? as jsonb), contact_email = ?, updated_at = now()
                        where id = ?""")
                .params(title, company, city, url, text, textChanged, json.writeValueAsString(requirements), contactEmail, id)
                .update() == 1;
    }

    boolean updateTrack(UUID id, String stage, LocalDate sentAt, String nextKind, OffsetDateTime nextAt, String nextNote,
                        String notes) {
        return jdbc.sql("""
                        update career.applications set stage = ?, sent_at = ?, next_kind = ?, next_at = ?, next_note = ?, notes = ?,
                               updated_at = now()
                        where id = ?""")
                .params(stage, sentAt, nextKind, nextAt, nextNote, notes, id)
                .update() == 1;
    }

    void saveCv(UUID id, JsonNode cv, JsonNode plan, String lang, int fromVersion) {
        jdbc.sql("""
                        update career.applications set cv = cast(? as jsonb), cv_plan = cast(? as jsonb), cv_lang = ?, cv_from_version = ?,
                               cv_made_at = now(), updated_at = now()
                        where id = ?""")
                .params(json.writeValueAsString(cv), json.writeValueAsString(plan), lang, fromVersion, id)
                .update();
    }

    /** The CV made for this offer, changed without the AI (a line the person pinned): when it was made stays. */
    void replaceCv(UUID id, JsonNode cv) {
        jdbc.sql("update career.applications set cv = cast(? as jsonb), updated_at = now() where id = ?")
                .params(json.writeValueAsString(cv), id)
                .update();
    }

    void saveLetter(UUID id, String letter, String lang, JsonNode problems, boolean edited) {
        jdbc.sql("""
                        update career.applications set letter = ?, letter_lang = ?, letter_problems = cast(? as jsonb), letter_edited = ?,
                               letter_made_at = case when ? then letter_made_at else now() end, updated_at = now()
                        where id = ?""")
                .params(letter, lang, json.writeValueAsString(problems), edited, edited, id)
                .update();
        // The same letter waits with the mail of « Candidatures automatiques »
        jdbc.sql("update career.auto_apply_items set letter = ? where application_id = ? and letter is not null and status in ('review', 'planned', 'failed')")
                .params(letter, id)
                .update();
    }

    void saveFollowUp(UUID id, JsonNode followUp) {
        jdbc.sql("update career.applications set follow_up = cast(? as jsonb), updated_at = now() where id = ?")
                .params(json.writeValueAsString(followUp), id)
                .update();
    }

    void savePrep(UUID id, JsonNode prep) {
        jdbc.sql("update career.applications set prep = cast(? as jsonb), prep_made_at = now(), updated_at = now() where id = ?")
                .params(json.writeValueAsString(prep), id)
                .update();
    }

    boolean delete(UUID id) {
        return jdbc.sql("delete from career.applications where id = ?").param(id).update() == 1;
    }

    void event(UUID applicationId, UUID userId, String kind, String text) {
        jdbc.sql("insert into career.application_events (application_id, user_id, kind, text) values (?, ?, ?, ?)")
                .params(applicationId, userId, kind, text.length() > 300 ? text.substring(0, 300) : text)
                .update();
    }

    List<EventRow> events(UUID applicationId) {
        return jdbc.sql("select id, kind, text, at from career.application_events where application_id = ? order by at, id")
                .param(applicationId)
                .query((rs, n) -> new EventRow(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("text"),
                        rs.getObject("at", OffsetDateTime.class)))
                .list();
    }

    /** Every application of the candidate (account.user_deleted); their events go with them. */
    void deleteEverythingOf(UUID userId) {
        jdbc.sql("delete from career.applications where user_id = ?").param(userId).update();
    }

    private Row applicationRow(ResultSet rs, int n) throws SQLException {
        return new Row(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("title"),
                rs.getString("company"), rs.getString("city"), rs.getString("url"), rs.getString("source"),
                rs.getObject("job_id", UUID.class), rs.getString("found_on"), rs.getString("text"), rs.getString("language"),
                tree(rs.getString("requirements")), rs.getString("contact_email"), rs.getString("stage"),
                rs.getObject("sent_at", LocalDate.class), rs.getString("next_kind"), rs.getObject("next_at", OffsetDateTime.class),
                rs.getString("next_note"), rs.getString("notes"), rs.getObject("text_changed_at", OffsetDateTime.class),
                tree(rs.getString("cv")), tree(rs.getString("cv_plan")), rs.getString("cv_lang"),
                (Integer) rs.getObject("cv_from_version"), rs.getObject("cv_made_at", OffsetDateTime.class),
                rs.getString("letter"), rs.getString("letter_lang"), rs.getBoolean("letter_edited"),
                tree(rs.getString("letter_problems")), rs.getObject("letter_made_at", OffsetDateTime.class),
                tree(rs.getString("follow_up")), tree(rs.getString("prep")), rs.getObject("prep_made_at", OffsetDateTime.class),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class));
    }

    private JsonNode tree(String text) {
        return text == null ? null : json.readTree(text);
    }
}
