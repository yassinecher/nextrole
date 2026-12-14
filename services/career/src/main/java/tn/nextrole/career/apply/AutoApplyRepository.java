package tn.nextrole.career.apply;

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

/** career.auto_apply and career.auto_apply_items; row-level security keeps each person to their own rows. */
@Repository
class AutoApplyRepository {

    /**
     * @param mode         review (each mail waits for the person) or auto
     * @param hour         the hour of the daily run, Tunis time
     * @param zone         tunisia or all
     * @param withoutEmail prepare the letter of the offers that give no address too
     * @param lang         offer (the offer's own language), fr or en
     */
    record Settings(boolean enabled, String mode, int perDay, int hour, String zone, boolean withoutEmail, List<String> keywords,
                    List<String> cities, List<String> contracts, String lang) {

        static final Settings DEFAULT = new Settings(false, "review", 3, 9, "tunisia", true, List.of(), List.of(), List.of(), "offer");

        boolean auto() {
            return "auto".equals(mode);
        }
    }

    record Row(UUID userId, Settings settings, String pdfName, Integer pdfSize, OffsetDateTime pdfAt,
               OffsetDateTime runningSince, LocalDate lastRunOn, OffsetDateTime lastRunAt, JsonNode lastResult) {
    }

    record Pdf(String name, byte[] bytes) {
    }

    /** channel: mail (the offer gives an address) or site (the person applies on the offer's page). */
    record Item(UUID id, UUID jobId, UUID applicationId, String channel, String title, String company, String url, String to,
                String subject, String body, List<String> checkWords, String status, String error, OffsetDateTime createdAt,
                OffsetDateTime sentAt) {
    }

    record NewItem(UUID jobId, UUID applicationId, String channel, String title, String company, String url, String to,
                   String subject, String body, List<String> checkWords, String status) {
    }

    private static final String SETTINGS = "user_id, enabled, mode, per_day, hour, zone, without_email, keywords::text as keywords, "
            + "cities::text as cities, contracts::text as contracts, lang, cv_pdf_name, octet_length(cv_pdf) as cv_pdf_size, "
            + "cv_pdf_at, running_since, last_run_on, last_run_at, last_result::text as last_result";
    private static final String ITEM = "id, job_id, application_id, channel, title, company, url, to_email, subject, body, "
            + "check_words::text as check_words, status, error, created_at, sent_at";
    /** A run that started this long ago has died (a restart): it can be taken again. */
    private static final String RUN_IS_FREE = "(running_since is null or running_since < now() - interval '30 minutes')";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    AutoApplyRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // ---------------------------------------------------------------- settings and the CV

    Optional<Row> find(UUID userId) {
        return jdbc.sql("select " + SETTINGS + " from career.auto_apply where user_id = ?").param(userId).query(this::row).optional();
    }

    void save(UUID userId, Settings s) {
        jdbc.sql("""
                        insert into career.auto_apply (user_id, enabled, mode, per_day, hour, zone, without_email, keywords, cities,
                            contracts, lang)
                        values (?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), cast(? as jsonb), ?)
                        on conflict (user_id) do update set enabled = excluded.enabled, mode = excluded.mode,
                            per_day = excluded.per_day, hour = excluded.hour, zone = excluded.zone,
                            without_email = excluded.without_email, keywords = excluded.keywords, cities = excluded.cities,
                            contracts = excluded.contracts, lang = excluded.lang, updated_at = now()""")
                .params(userId, s.enabled(), s.mode(), s.perDay(), s.hour(), s.zone(), s.withoutEmail(),
                        json.writeValueAsString(s.keywords()), json.writeValueAsString(s.cities()),
                        json.writeValueAsString(s.contracts()), s.lang())
                .update();
    }

    void savePdf(UUID userId, String name, byte[] bytes) {
        jdbc.sql("""
                        insert into career.auto_apply (user_id, cv_pdf, cv_pdf_name, cv_pdf_at) values (?, ?, ?, now())
                        on conflict (user_id) do update set cv_pdf = excluded.cv_pdf, cv_pdf_name = excluded.cv_pdf_name,
                            cv_pdf_at = now(), updated_at = now()""")
                .params(userId, bytes, name)
                .update();
    }

    /** Without its CV the automation stops: a mail never leaves without it. */
    void deletePdf(UUID userId) {
        jdbc.sql("update career.auto_apply set cv_pdf = null, cv_pdf_name = null, cv_pdf_at = null, enabled = false, "
                + "updated_at = now() where user_id = ?").param(userId).update();
    }

    Optional<Pdf> pdf(UUID userId) {
        return jdbc.sql("select cv_pdf_name, cv_pdf from career.auto_apply where user_id = ? and cv_pdf is not null")
                .param(userId)
                .query((rs, n) -> new Pdf(rs.getString(1), rs.getBytes(2)))
                .optional();
    }

    // ---------------------------------------------------------------- runs

    /** Those whose hour has come today and who have not had their run yet. */
    List<UUID> due(int hour, LocalDate today) {
        return jdbc.sql("select user_id from career.auto_apply where enabled and hour <= ? "
                        + "and (last_run_on is null or last_run_on < ?) and " + RUN_IS_FREE + " order by hour, user_id limit 200")
                .params(hour, today)
                .query(UUID.class)
                .list();
    }

    /**
     * Takes the run of this person, or says that someone else has it (two replicas, two clicks). The day's run counts as
     * done once taken: a scheduled one is refused when the day already had its run.
     */
    boolean take(UUID userId, boolean scheduled, LocalDate today) {
        String sql = "update career.auto_apply set running_since = now(), last_run_at = now(), last_run_on = ? where user_id = ? and "
                + RUN_IS_FREE + (scheduled ? " and enabled and (last_run_on is null or last_run_on < ?)" : "");
        JdbcClient.StatementSpec update = scheduled ? jdbc.sql(sql).params(today, userId, today) : jdbc.sql(sql).params(today, userId);
        return update.update() == 1;
    }

    /** again: a short failure, so the day's run is still to do (the schedule takes it again). */
    void finish(UUID userId, JsonNode result, boolean again) {
        jdbc.sql("update career.auto_apply set running_since = null, last_result = cast(? as jsonb)"
                        + (again ? ", last_run_on = null" : "") + " where user_id = ?")
                .params(json.writeValueAsString(result), userId)
                .update();
    }

    // ---------------------------------------------------------------- items

    /** Applications prepared since then that count in the day's number (waiting, leaving or gone). */
    int countSince(UUID userId, OffsetDateTime since) {
        return jdbc.sql("select count(*) from career.auto_apply_items where user_id = ? and created_at >= ? and status <> 'skipped'")
                .params(userId, since)
                .query(Integer.class)
                .single();
    }

    int waiting(UUID userId) {
        return jdbc.sql("select count(*) from career.auto_apply_items where user_id = ? and status in ('review', 'failed')")
                .param(userId)
                .query(Integer.class)
                .single();
    }

    Set<UUID> jobsOf(UUID userId) {
        return new HashSet<>(jdbc.sql("select job_id from career.auto_apply_items where user_id = ? and job_id is not null")
                .param(userId)
                .query(UUID.class)
                .list());
    }

    List<Item> since(UUID userId, OffsetDateTime since) {
        return jdbc.sql("select " + ITEM + " from career.auto_apply_items where user_id = ? and created_at >= ?")
                .params(userId, since)
                .query(this::toItem)
                .list();
    }

    UUID add(UUID userId, NewItem i) {
        return jdbc.sql("""
                        insert into career.auto_apply_items (user_id, job_id, application_id, channel, title, company, url, to_email,
                            subject, body, check_words, status)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?) returning id""")
                .params(userId, i.jobId(), i.applicationId(), i.channel(), i.title(), i.company(), i.url(), i.to(), i.subject(),
                        i.body(), json.writeValueAsString(i.checkWords()), i.status())
                .query(UUID.class)
                .single();
    }

    /** What waits for the person first, then the newest. */
    List<Item> items(UUID userId, int limit) {
        return jdbc.sql("select " + ITEM + " from career.auto_apply_items where user_id = ? "
                        + "order by (status in ('review', 'failed', 'sending')) desc, created_at desc limit ?")
                .params(userId, limit)
                .query(this::toItem)
                .list();
    }

    Optional<Item> item(UUID id) {
        return jdbc.sql("select " + ITEM + " from career.auto_apply_items where id = ?").param(id).query(this::toItem).optional();
    }

    /** Takes a waiting mail for sending, with the person's last words; false when it already left (two clicks). */
    boolean takeForSending(UUID id, String to, String subject, String body) {
        return jdbc.sql("update career.auto_apply_items set status = 'sending', to_email = ?, subject = ?, body = ?, error = null, "
                        + "decided_at = now() where id = ? and channel = 'mail' and status in ('review', 'failed')")
                .params(to, subject, body, id)
                .update() == 1;
    }

    void sent(UUID id, String messageId) {
        jdbc.sql("update career.auto_apply_items set status = 'sent', message_id = ?, sent_at = now(), error = null where id = ?")
                .params(messageId == null || messageId.isBlank() ? null : messageId, id)
                .update();
    }

    /** status: review (nothing left: the person can fix it and send again) or failed (it may have left: to check in Gmail). */
    void notSent(UUID id, String status, String error) {
        jdbc.sql("update career.auto_apply_items set status = ?, error = ? where id = ?")
                .params(status, error.length() > 200 ? error.substring(0, 200) : error, id)
                .update();
    }

    /** « J’ai postulé » on the offer's site; false when the answer was already given. */
    boolean appliedOnSite(UUID id) {
        return jdbc.sql("update career.auto_apply_items set status = 'sent', decided_at = now(), sent_at = now() "
                        + "where id = ? and channel = 'site' and status = 'review'")
                .param(id)
                .update() == 1;
    }

    boolean skip(UUID id) {
        return jdbc.sql("update career.auto_apply_items set status = 'skipped', decided_at = now(), error = null "
                        + "where id = ? and status in ('review', 'failed')")
                .param(id)
                .update() == 1;
    }

    /** A mail that was leaving when the service stopped: nobody knows if it left, so the person checks in Gmail. */
    void endStuckSendings(UUID userId) {
        jdbc.sql("update career.auto_apply_items set status = 'failed', error = 'unconfirmed' where user_id = ? "
                        + "and status = 'sending' and coalesce(decided_at, created_at) < now() - interval '10 minutes'")
                .param(userId)
                .update();
    }

    // ---------------------------------------------------------------- rows

    private Row row(ResultSet rs, int n) throws SQLException {
        Settings s = new Settings(rs.getBoolean("enabled"), rs.getString("mode"), rs.getInt("per_day"), rs.getInt("hour"),
                rs.getString("zone"), rs.getBoolean("without_email"), strings(rs.getString("keywords")),
                strings(rs.getString("cities")), strings(rs.getString("contracts")), rs.getString("lang"));
        String result = rs.getString("last_result");
        return new Row(rs.getObject("user_id", UUID.class), s, rs.getString("cv_pdf_name"),
                rs.getObject("cv_pdf_size", Integer.class), rs.getObject("cv_pdf_at", OffsetDateTime.class),
                rs.getObject("running_since", OffsetDateTime.class), rs.getObject("last_run_on", LocalDate.class),
                rs.getObject("last_run_at", OffsetDateTime.class), result == null ? null : json.readTree(result));
    }

    private Item toItem(ResultSet rs, int n) throws SQLException {
        return new Item(rs.getObject("id", UUID.class), rs.getObject("job_id", UUID.class),
                rs.getObject("application_id", UUID.class), rs.getString("channel"), rs.getString("title"),
                rs.getString("company"), rs.getString("url"), rs.getString("to_email"), rs.getString("subject"),
                rs.getString("body"), strings(rs.getString("check_words")), rs.getString("status"), rs.getString("error"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("sent_at", OffsetDateTime.class));
    }

    private List<String> strings(String text) {
        if (text == null) {
            return List.of();
        }
        JsonNode node = json.readTree(text);
        return node.isArray() ? node.valueStream().map(v -> v.asString("")).filter(v -> !v.isBlank()).toList() : List.of();
    }
}
