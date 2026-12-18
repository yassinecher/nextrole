package tn.nextrole.career.apply;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * career.auto_apply (the settings), auto_apply_runs (each search), auto_apply_seen (every offer it judged and why) and
 * auto_apply_items (the applications it prepared). Row-level security keeps each person to their own rows.
 */
@Repository
class AutoApplyRepository {

    /**
     * @param mode         review (each mail waits for the person's yes) or auto
     * @param hour         from which hour the day's search may run, Tunis time
     * @param zone         tunisia or all
     * @param withoutEmail prepare the offers that give no address too: the person applies on their site
     * @param lang         offer (the offer's own language), fr or en
     * @param excluded     words that leave an offer out when its title has them
     * @param modes        onsite, hybrid, remote; empty: all
     * @param hours        any, full or part
     * @param fromHour     mails leave from this hour on, in {@code timezone}, the chosen {@code days} (1 is Monday)
     * @param perCompany   positions answered in one company in 90 days
     * @param cvMode       tailored (the CV is fitted to each offer) or file (the person's own PDF)
     * @param report       an e-mail with what was done, after each day with sendings
     * @param spontaneous  once the published offers are answered, one company a day whose work fits the person
     */
    record Settings(boolean enabled, String mode, int perDay, int hour, String zone, boolean withoutEmail, List<String> keywords,
                    List<String> cities, List<String> contracts, String lang, List<String> excluded, List<String> modes, String hours,
                    int fromHour, int toHour, List<Integer> days, String timezone, int perCompany, String cvMode, boolean report,
                    boolean spontaneous) {

        static final Settings DEFAULT = new Settings(false, "review", 3, 7, "tunisia", true, List.of(), List.of(), List.of(), "offer",
                List.of(), List.of(), "any", 9, 17, List.of(1, 2, 3, 4, 5), "Africa/Tunis", 3, "tailored", true, false);

        boolean auto() {
            return "auto".equals(mode);
        }

        boolean ownFile() {
            return "file".equals(cvMode);
        }
    }

    record Row(UUID userId, Settings settings, String pdfName, Integer pdfSize, OffsetDateTime pdfAt,
               OffsetDateTime runningSince, LocalDate lastRunOn, OffsetDateTime lastRunAt, JsonNode lastResult) {
    }

    record Pdf(String name, byte[] bytes) {
    }

    /**
     * One prepared application.
     *
     * @param channel mail (there is an address) or site (the person applies on the offer's page)
     * @param letter  null: no letter goes with the mail
     * @param fit     why this offer: {"why", "matched", "missing"}
     * @param contact where the address comes from: {"source", "url", "status", "others"}
     * @param sendAt  when a planned mail leaves
     * @param bounced the addresses a mail of this application came back from
     * @param type    offer (a published position) or spontaneous (the company has published none that fits)
     */
    record Item(UUID id, UUID userId, UUID jobId, UUID applicationId, String channel, String title, String company, String companyKey, String url,
                String to, String subject, String body, String letter, List<String> checkWords, Integer score, JsonNode fit, JsonNode contact,
                String status, String error, OffsetDateTime createdAt, OffsetDateTime approvedAt, OffsetDateTime sendAt, OffsetDateTime sentAt,
                List<String> bounced, String type, JsonNode talk) {

        /** True while its address is one a mail already came back from. */
        boolean toAnotherAddress() {
            return to != null && bounced.contains(to);
        }
    }

    record NewItem(UUID runId, UUID jobId, UUID applicationId, String channel, String title, String company, String companyKey, String url, String to,
                   String subject, String body, String letter, List<String> checkWords, Integer score, JsonNode fit, JsonNode contact, String error, String type) {
    }

    /** An offer a search judged. decision: kept or left. */
    record Seen(UUID jobId, String decision, String reason, String detail, Integer score) {
    }

    /** An offer left aside, as the person reads it. */
    record Left(UUID jobId, String title, String company, String location, String url, String source, String reason, String detail, Integer score,
                OffsetDateTime at) {
    }

    record Run(UUID id, boolean byPerson, OffsetDateTime startedAt, OffsetDateTime endedAt, JsonNode result) {
    }

    /** A company that got at least one mail. key: its page, empty when the offer hid its name. */
    record Company(String key, String name, int positions, String titles, String emails, OffsetDateTime lastAt, boolean answered) {
    }

    record Day(LocalDate day, int sent) {
    }

    private static final String SETTINGS = "user_id, enabled, mode, per_day, hour, zone, without_email, keywords::text as keywords, "
            + "cities::text as cities, contracts::text as contracts, lang, excluded::text as excluded, modes::text as modes, hours, from_hour, "
            + "to_hour, days::text as days, timezone, per_company, cv_mode, report, spontaneous, cv_pdf_name, octet_length(cv_pdf) as cv_pdf_size, "
            + "cv_pdf_at, running_since, last_run_on, last_run_at, last_result::text as last_result";
    private static final String ITEM = "id, user_id, job_id, application_id, channel, title, company, company_key, url, to_email, subject, body, letter, "
            + "check_words::text as check_words, score, fit::text as fit, contact::text as contact, status, error, created_at, approved_at, "
            + "send_at, sent_at, bounced, type, talk::text as talk";
    /** A run that started this long ago has died (a restart): it can be taken again. */
    private static final String RUN_IS_FREE = "(running_since is null or running_since < now() - interval '30 minutes')";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    AutoApplyRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // ---------------------------------------------------------------- settings and the person's own PDF

    Optional<Row> find(UUID userId) {
        return jdbc.sql("select " + SETTINGS + " from career.auto_apply where user_id = ?").param(userId).query(this::row).optional();
    }

    void save(UUID userId, Settings s) {
        jdbc.sql("""
                        insert into career.auto_apply (user_id, enabled, mode, per_day, hour, zone, without_email, keywords, cities,
                            contracts, lang, excluded, modes, hours, from_hour, to_hour, days, timezone, per_company, cv_mode, report,
                            spontaneous)
                        values (?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), cast(? as jsonb), ?, cast(? as jsonb), cast(? as jsonb),
                            ?, ?, ?, cast(? as jsonb), ?, ?, ?, ?, ?)
                        on conflict (user_id) do update set enabled = excluded.enabled, mode = excluded.mode,
                            per_day = excluded.per_day, hour = excluded.hour, zone = excluded.zone,
                            without_email = excluded.without_email, keywords = excluded.keywords, cities = excluded.cities,
                            contracts = excluded.contracts, lang = excluded.lang, excluded = excluded.excluded, modes = excluded.modes,
                            hours = excluded.hours, from_hour = excluded.from_hour, to_hour = excluded.to_hour, days = excluded.days,
                            timezone = excluded.timezone, per_company = excluded.per_company, cv_mode = excluded.cv_mode,
                            report = excluded.report, spontaneous = excluded.spontaneous, updated_at = now()""")
                .params(userId, s.enabled(), s.mode(), s.perDay(), s.hour(), s.zone(), s.withoutEmail(), list(s.keywords()), list(s.cities()),
                        list(s.contracts()), s.lang(), list(s.excluded()), list(s.modes()), s.hours(), s.fromHour(), s.toHour(), list(s.days()),
                        s.timezone(), s.perCompany(), s.cvMode(), s.report(), s.spontaneous())
                .update();
    }

    private String list(List<?> values) {
        return json.writeValueAsString(values);
    }

    void savePdf(UUID userId, String name, byte[] bytes) {
        jdbc.sql("""
                        insert into career.auto_apply (user_id, cv_pdf, cv_pdf_name, cv_pdf_at) values (?, ?, ?, now())
                        on conflict (user_id) do update set cv_pdf = excluded.cv_pdf, cv_pdf_name = excluded.cv_pdf_name,
                            cv_pdf_at = now(), updated_at = now()""")
                .params(userId, bytes, name)
                .update();
    }

    /** Someone who sends their own PDF and takes it away stops the automation: a mail never leaves without a CV. */
    void deletePdf(UUID userId) {
        jdbc.sql("update career.auto_apply set cv_pdf = null, cv_pdf_name = null, cv_pdf_at = null, "
                + "enabled = enabled and cv_mode = 'tailored', updated_at = now() where user_id = ?").param(userId).update();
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

    UUID startRun(UUID userId, boolean byPerson) {
        return jdbc.sql("insert into career.auto_apply_runs (user_id, by_person) values (?, ?) returning id")
                .params(userId, byPerson)
                .query(UUID.class)
                .single();
    }

    /** again: a short failure, so the day's run is still to do (the schedule takes it again). */
    void finish(UUID userId, UUID runId, JsonNode result, boolean again) {
        String text = json.writeValueAsString(result);
        jdbc.sql("update career.auto_apply set running_since = null, last_result = cast(? as jsonb)"
                        + (again ? ", last_run_on = null" : "") + " where user_id = ?")
                .params(text, userId)
                .update();
        jdbc.sql("update career.auto_apply_runs set ended_at = now(), result = cast(? as jsonb) where id = ?").params(text, runId).update();
        jdbc.sql("delete from career.auto_apply_runs where user_id = ? and started_at < now() - interval '1 year'").param(userId).update();
    }

    List<Run> runs(UUID userId, int limit) {
        return jdbc.sql("select id, by_person, started_at, ended_at, result::text as result from career.auto_apply_runs where user_id = ? "
                        + "order by started_at desc limit ?")
                .params(userId, limit)
                .query((rs, n) -> new Run(rs.getObject("id", UUID.class), rs.getBoolean("by_person"), rs.getObject("started_at", OffsetDateTime.class),
                        rs.getObject("ended_at", OffsetDateTime.class), tree(rs.getString("result"))))
                .list();
    }

    // ---------------------------------------------------------------- the offers a run judged

    /** The last judgement of an offer replaces the one before; what is two months old is forgotten. */
    void seen(UUID userId, UUID runId, List<Seen> offers) {
        for (Seen s : offers) {
            jdbc.sql("""
                            insert into career.auto_apply_seen (user_id, job_id, run_id, decision, reason, detail, score)
                            select ?, j.id, ?, ?, ?, ?, ? from career.jobs j where j.id = ?
                            on conflict (user_id, job_id) do update set run_id = excluded.run_id, decision = excluded.decision,
                                reason = excluded.reason, detail = excluded.detail, score = excluded.score, at = now()""")
                    .params(userId, runId, s.decision(), s.reason(), s.detail() == null ? null : OfferCv.cut(s.detail(), 300), s.score(), s.jobId())
                    .update();
        }
        jdbc.sql("delete from career.auto_apply_seen where user_id = ? and at < now() - interval '60 days'").param(userId).update();
    }

    /** The offers the AI already read: left aside, or kept for another day with their score. They are not read again. */
    Map<UUID, Seen> read(UUID userId, int leftDays, int keptDays) {
        Map<UUID, Seen> out = new HashMap<>();
        jdbc.sql("""
                        select job_id, decision, reason, detail, score from career.auto_apply_seen
                        where user_id = ? and (reason = 'ai' and at > now() - make_interval(days => ?)
                                               or reason = 'later' and score is not null and detail <> '' and at > now() - make_interval(days => ?))""")
                .params(userId, leftDays, keptDays)
                .query(rs -> {
                    out.put(rs.getObject("job_id", UUID.class), new Seen(rs.getObject("job_id", UUID.class), rs.getString("decision"),
                            rs.getString("reason"), rs.getString("detail"), (Integer) rs.getObject("score")));
                });
        return out;
    }

    List<Left> left(UUID userId, int limit) {
        return jdbc.sql("""
                        select s.job_id, j.title, j.company, j.location, j.url, j.source, s.reason, s.detail, s.score, s.at
                        from career.auto_apply_seen s join career.jobs j on j.id = s.job_id
                        where s.user_id = ? and s.decision = 'left'
                        order by s.at::date desc, s.score desc nulls last limit ?""")
                .params(userId, limit)
                .query((rs, n) -> new Left(rs.getObject("job_id", UUID.class), rs.getString("title"), rs.getString("company"), rs.getString("location"),
                        rs.getString("url"), rs.getString("source"), rs.getString("reason"), rs.getString("detail"), (Integer) rs.getObject("score"),
                        rs.getObject("at", OffsetDateTime.class)))
                .list();
    }

    /** How many offers were judged and how many left aside in the last 30 days. */
    int[] judged(UUID userId) {
        return jdbc.sql("select count(*), count(*) filter (where decision = 'left') from career.auto_apply_seen where user_id = ? "
                        + "and at > now() - interval '30 days'")
                .param(userId)
                .query((rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)})
                .single();
    }

    // ---------------------------------------------------------------- items

    /** Applications prepared since then that count in the day's number (waiting, planned, leaving or gone). */
    int countSince(UUID userId, OffsetDateTime since) {
        return jdbc.sql("select count(*) from career.auto_apply_items where user_id = ? and created_at >= ? and status <> 'skipped'")
                .params(userId, since)
                .query(Integer.class)
                .single();
    }

    Map<String, Integer> byStatus(UUID userId) {
        Map<String, Integer> out = new HashMap<>();
        jdbc.sql("select status, count(*) as n from career.auto_apply_items where user_id = ? group by status")
                .param(userId)
                .query(rs -> {
                    out.put(rs.getString("status"), rs.getInt("n"));
                });
        return out;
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
                        insert into career.auto_apply_items (user_id, run_id, job_id, application_id, channel, title, company, company_key, url,
                            to_email, subject, body, letter, check_words, score, fit, contact, status, error, type)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, cast(? as jsonb), cast(? as jsonb), 'review', ?, ?)
                        returning id""")
                .params(userId, i.runId(), i.jobId(), i.applicationId(), i.channel(), i.title(), i.company(), i.companyKey(), i.url(), i.to(),
                        i.subject(), i.body(), i.letter(), list(i.checkWords()), i.score(), text(i.fit()), text(i.contact()), i.error(), i.type())
                .query(UUID.class)
                .single();
    }

    /** What waits for the person first, then what is planned, then the newest. */
    List<Item> items(UUID userId, int limit) {
        return jdbc.sql("select " + ITEM + " from career.auto_apply_items where user_id = ? "
                        + "order by (status in ('review', 'failed', 'sending')) desc, (status = 'planned') desc, "
                        + "case when status = 'planned' then send_at end, created_at desc limit ?")
                .params(userId, limit)
                .query(this::toItem)
                .list();
    }

    Optional<Item> item(UUID id) {
        return jdbc.sql("select " + ITEM + " from career.auto_apply_items where id = ?").param(id).query(this::toItem).optional();
    }

    /** The queued mail of one application of « Candidatures », if it has one. */
    Optional<Item> ofApplication(UUID applicationId) {
        return jdbc.sql("select " + ITEM + " from career.auto_apply_items where application_id = ? order by created_at desc limit 1")
                .param(applicationId).query(this::toItem).optional();
    }

    /** The mail as the person left it; false when it already left. */
    boolean write(UUID id, String to, String subject, String body, String letter, List<String> checkWords, JsonNode contact) {
        return jdbc.sql("update career.auto_apply_items set to_email = ?, subject = ?, body = ?, letter = ?, check_words = cast(? as jsonb), "
                        + "contact = cast(? as jsonb) where id = ? and channel = 'mail' and status in ('review', 'failed', 'planned')")
                .params(to, subject, body, letter, list(checkWords), text(contact), id)
                .update() == 1;
    }

    /** The score of the CV and the letter, kept in its fit. */
    void quality(UUID id, JsonNode quality) {
        jdbc.sql("update career.auto_apply_items set fit = jsonb_set(coalesce(fit, '{}'::jsonb), '{quality}', cast(? as jsonb)) where id = ?")
                .params(text(quality), id).update();
    }

    /** The conversation of « Retravailler avec l’IA » for one application. */
    void talked(UUID id, JsonNode talk) {
        jdbc.sql("update career.auto_apply_items set talk = cast(? as jsonb) where id = ?").params(text(talk), id).update();
    }

    /** What the letter states that the CV does not show, measured again (the person confirmed a fact). */
    void checked(UUID id, List<String> checkWords) {
        jdbc.sql("update career.auto_apply_items set check_words = cast(? as jsonb) where id = ?").params(list(checkWords), id).update();
    }

    /** Written again with what the person added to their profile: it waits for their yes, even when it was planned. */
    boolean remade(UUID id, String subject, String body, String letter, List<String> checkWords, JsonNode fit) {
        return jdbc.sql("update career.auto_apply_items set subject = ?, body = ?, letter = ?, check_words = cast(? as jsonb), fit = cast(? as jsonb), "
                        + "status = 'review', send_at = null, approved_at = null, error = case when error = 'check_address' then error end "
                        + "where id = ? and status in ('review', 'failed', 'planned')")
                .params(subject, body, letter, list(checkWords), text(fit), id)
                .update() == 1;
    }

    /**
     * The letter changed in « Candidatures »: the queued mail carries it too, and waits for a new yes. A site item keeps the
     * letter as its text.
     */
    boolean newLetter(UUID applicationId, String letter, List<String> checkWords) {
        return jdbc.sql("update career.auto_apply_items set letter = ?, body = case when channel = 'site' then ? else body end, "
                        + "check_words = cast(? as jsonb), status = 'review', send_at = null, approved_at = null "
                        + "where application_id = ? and status in ('review', 'failed', 'planned') and letter is distinct from ?")
                .params(letter, letter, list(checkWords), applicationId, letter)
                .update() == 1;
    }

    /** An offer without an address gets the one the person found: it becomes a mail, which waits for their yes. */
    boolean addressed(UUID id, String to, String subject, String body, String letter, List<String> checkWords, JsonNode contact) {
        return jdbc.sql("update career.auto_apply_items set channel = 'mail', to_email = ?, subject = ?, body = ?, letter = ?, "
                        + "check_words = cast(? as jsonb), contact = cast(? as jsonb), status = 'review', error = null "
                        + "where id = ? and channel = 'site' and status in ('review', 'failed')")
                .params(to, subject, body, letter, list(checkWords), text(contact), id)
                .update() == 1;
    }

    /** byPerson: their yes to this very mail; otherwise « Envoi automatique », which they can still stop. */
    boolean plan(UUID id, OffsetDateTime sendAt, boolean byPerson) {
        return jdbc.sql("update career.auto_apply_items set status = 'planned', send_at = ?, error = null, "
                        + "approved_at = case when ? then coalesce(approved_at, now()) else approved_at end "
                        + "where id = ? and channel = 'mail' and to_email is not null and status in ('review', 'failed', 'planned')")
                .params(sendAt, byPerson, id)
                .update() == 1;
    }

    /** A mail Gmail could not take today leaves later: the person's yes still holds. */
    void later(UUID id, OffsetDateTime sendAt) {
        jdbc.sql("update career.auto_apply_items set status = 'planned', send_at = ? where id = ? and status = 'sending'").params(sendAt, id).update();
    }

    /** Takes a mail out of the plan: it waits for the person again. */
    boolean hold(UUID id) {
        return jdbc.sql("update career.auto_apply_items set status = 'review', send_at = null, approved_at = null "
                        + "where id = ? and status = 'planned'")
                .param(id)
                .update() == 1;
    }

    /** « Envoi automatique » turned off: what it planned by itself waits for the person; what they approved still leaves. */
    void holdUnapproved(UUID userId) {
        jdbc.sql("update career.auto_apply_items set status = 'review', send_at = null where user_id = ? and status = 'planned' and approved_at is null")
                .param(userId)
                .update();
    }

    List<Item> planned(UUID userId) {
        return jdbc.sql("select " + ITEM + " from career.auto_apply_items where user_id = ? and status = 'planned' order by send_at")
                .param(userId)
                .query(this::toItem)
                .list();
    }

    /** The planned mails whose moment has come, for every person (as system). */
    List<Item> dueMails(int limit) {
        return jdbc.sql("select " + ITEM + " from career.auto_apply_items where status = 'planned' and send_at <= now() order by send_at limit ?")
                .param(limit)
                .query(this::toItem)
                .list();
    }

    /** What left these last days and what is planned, this mail aside: its moment keeps away from them. */
    List<SendPlan.Taken> taken(UUID userId, UUID but, int days) {
        return jdbc.sql("""
                        select coalesce(sent_at, send_at) as at, company_key from career.auto_apply_items
                        where user_id = ? and id <> ? and channel = 'mail' and coalesce(sent_at, send_at) is not null
                          and (status = 'planned' or status in ('sent', 'sending', 'failed') and coalesce(sent_at, send_at) > now() - make_interval(days => ?))""")
                .params(userId, but, days)
                .query((rs, n) -> new SendPlan.Taken(rs.getObject("at", OffsetDateTime.class).toInstant(), rs.getString("company_key")))
                .list();
    }

    /** Takes a mail for sending: from {@code planned} at its moment, or waiting when the person sends it now. Never twice. */
    boolean takeForSending(UUID id, boolean planned) {
        return jdbc.sql("update career.auto_apply_items set status = 'sending', error = null, decided_at = now(), "
                        + "approved_at = " + (planned ? "approved_at" : "coalesce(approved_at, now())")
                        + " where id = ? and channel = 'mail' and to_email is not null and status in (" + (planned ? "'planned'" : "'review', 'failed', 'planned'") + ")")
                .param(id)
                .update() == 1;
    }

    /** files: what really left, as it was that day. */
    void sent(UUID id, String messageId, JsonNode files) {
        jdbc.sql("update career.auto_apply_items set status = 'sent', message_id = ?, sent_at = now(), error = null, "
                        + "sent_files = cast(? as jsonb) where id = ?")
                .params(messageId == null || messageId.isBlank() ? null : messageId, text(files), id)
                .update();
    }

    Optional<JsonNode> sentFiles(UUID id) {
        return jdbc.sql("select sent_files::text from career.auto_apply_items where id = ? and sent_files is not null")
                .param(id)
                .query(String.class)
                .optional()
                .map(json::readTree);
    }

    /** status: review (nothing left: the person can fix it and send again) or failed (it may have left: to check in Gmail). */
    void notSent(UUID id, String status, String error) {
        jdbc.sql("update career.auto_apply_items set status = ?, error = ?, send_at = null, "
                        + "approved_at = case when ? = 'review' then null else approved_at end where id = ?")
                .params(status, error.length() > 200 ? error.substring(0, 200) : error, status, id)
                .update();
    }

    /** « J’ai postulé » on the offer's site; false when the answer was already given. */
    boolean appliedOnSite(UUID id) {
        return jdbc.sql("update career.auto_apply_items set status = 'sent', decided_at = now(), sent_at = now() "
                        + "where id = ? and channel = 'site' and status = 'review'")
                .param(id)
                .update() == 1;
    }

    /** The mail came back: it waits again, for another address. */
    boolean bounced(UUID id) {
        return jdbc.sql("update career.auto_apply_items set status = 'review', error = 'bounced', send_at = null, approved_at = null, sent_at = null, "
                        + "bounced = array_append(array_remove(bounced, to_email), to_email) "
                        + "where id = ? and channel = 'mail' and status = 'sent' and cardinality(bounced) < 10")
                .param(id)
                .update() == 1;
    }

    /** The addresses this person's mails came back from. */
    Set<String> refusedFor(UUID userId) {
        return new HashSet<>(jdbc.sql("select distinct unnest(bounced) from career.auto_apply_items where user_id = ?").param(userId)
                .query(String.class).list());
    }

    /** How many people's mails came back from this address (as system): one word is not enough to close it for everyone. */
    int toldRefused(String email) {
        return jdbc.sql("select count(distinct user_id) from career.auto_apply_items where ? = any(bounced)").param(email).query(Integer.class).single();
    }

    /** « Remettre en attente »: a skipped application waits again; without an address to keep, on the offer's page. */
    boolean restore(UUID id, boolean keepAddress) {
        return jdbc.sql("update career.auto_apply_items set status = 'review', decided_at = null, error = null, send_at = null, "
                        + "channel = case when ? then channel else 'site' end, to_email = case when ? then to_email else null end "
                        + "where id = ? and status = 'skipped'")
                .param(keepAddress).param(keepAddress).param(id)
                .update() == 1;
    }

    boolean skip(UUID id) {
        return jdbc.sql("update career.auto_apply_items set status = 'skipped', decided_at = now(), error = null, send_at = null "
                        + "where id = ? and status in ('review', 'failed', 'planned')")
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

    // ---------------------------------------------------------------- overview and report

    List<Company> companies(UUID userId, int limit) {
        return jdbc.sql("""
                        select min(i.company_key) as key, min(i.company) as name, count(*) as positions, string_agg(distinct i.title, ' · ') as titles,
                               string_agg(distinct i.to_email, ', ') as emails, max(i.sent_at) as last_at,
                               bool_or(a.stage in ('interview', 'offer', 'rejected')) as answered
                        from career.auto_apply_items i left join career.applications a on a.id = i.application_id
                        where i.user_id = ? and i.status = 'sent'
                        group by case when i.company_key = '' then i.id::text else i.company_key end
                        order by last_at desc limit ?""")
                .params(userId, limit)
                .query((rs, n) -> new Company(rs.getString("key"), rs.getString("name"), rs.getInt("positions"), rs.getString("titles"), rs.getString("emails"),
                        rs.getObject("last_at", OffsetDateTime.class), rs.getBoolean("answered")))
                .list();
    }

    /** Applications of these items that got an answer, and those that led to an interview or an offer. */
    int[] answers(UUID userId) {
        return jdbc.sql("""
                        select count(*) filter (where a.stage in ('interview', 'offer', 'rejected')),
                               count(*) filter (where a.stage in ('interview', 'offer'))
                        from career.auto_apply_items i join career.applications a on a.id = i.application_id
                        where i.user_id = ? and i.status = 'sent'""")
                .param(userId)
                .query((rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)})
                .single();
    }

    List<Day> sentByDay(UUID userId, int days) {
        return jdbc.sql("""
                        select d::date as day, count(i.id) as sent
                        from generate_series((now() at time zone 'Africa/Tunis')::date - (? - 1), (now() at time zone 'Africa/Tunis')::date, interval '1 day') d
                        left join career.auto_apply_items i on i.user_id = ? and i.status = 'sent'
                             and (i.sent_at at time zone 'Africa/Tunis')::date = d::date
                        group by d order by d""")
                .params(days, userId)
                .query((rs, n) -> new Day(rs.getObject("day", LocalDate.class), rs.getInt("sent")))
                .list();
    }

    /**
     * Those whose sendings are over for now: something left or failed and is not reported yet, nothing else is planned before
     * tomorrow, and the last one left a while ago (as system).
     */
    List<UUID> toReport(int quietMinutes) {
        return jdbc.sql("""
                        select i.user_id from career.auto_apply_items i
                        where i.reported_at is null and i.status in ('sent', 'failed') and coalesce(i.sent_at, i.decided_at) > now() - interval '7 days'
                        group by i.user_id
                        having max(coalesce(i.sent_at, i.decided_at)) < now() - make_interval(mins => ?)
                           and not exists (select 1 from career.auto_apply_items p where p.user_id = i.user_id and p.status in ('planned', 'sending')
                                           and coalesce(p.send_at, now()) < date_trunc('day', now() at time zone 'Africa/Tunis' + interval '1 day') at time zone 'Africa/Tunis')
                        limit 100""")
                .param(quietMinutes)
                .query(UUID.class)
                .list();
    }

    /** Takes what the next report says, in the transaction that asks for it: two replicas never send it twice. */
    List<Item> takeForReport(UUID userId) {
        List<UUID> ids = jdbc.sql("update career.auto_apply_items set reported_at = now() where user_id = ? and reported_at is null "
                        + "and status in ('sent', 'failed') returning id")
                .param(userId)
                .query(UUID.class)
                .list();
        return ids.isEmpty() ? List.of() : jdbc.sql("select " + ITEM + " from career.auto_apply_items where id = any(?) order by coalesce(sent_at, created_at)")
                .param(ids.toArray(UUID[]::new))
                .query(this::toItem)
                .list();
    }

    // ---------------------------------------------------------------- rows

    private Row row(ResultSet rs, int n) throws SQLException {
        Settings s = new Settings(rs.getBoolean("enabled"), rs.getString("mode"), rs.getInt("per_day"), rs.getInt("hour"),
                rs.getString("zone"), rs.getBoolean("without_email"), strings(rs.getString("keywords")),
                strings(rs.getString("cities")), strings(rs.getString("contracts")), rs.getString("lang"), strings(rs.getString("excluded")),
                strings(rs.getString("modes")), rs.getString("hours"), rs.getInt("from_hour"), rs.getInt("to_hour"),
                json.readTree(rs.getString("days")).valueStream().map(d -> d.asInt(1)).toList(), rs.getString("timezone"), rs.getInt("per_company"),
                rs.getString("cv_mode"), rs.getBoolean("report"), rs.getBoolean("spontaneous"));
        return new Row(rs.getObject("user_id", UUID.class), s, rs.getString("cv_pdf_name"),
                rs.getObject("cv_pdf_size", Integer.class), rs.getObject("cv_pdf_at", OffsetDateTime.class),
                rs.getObject("running_since", OffsetDateTime.class), rs.getObject("last_run_on", LocalDate.class),
                rs.getObject("last_run_at", OffsetDateTime.class), tree(rs.getString("last_result")));
    }

    private Item toItem(ResultSet rs, int n) throws SQLException {
        return new Item(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getObject("job_id", UUID.class),
                rs.getObject("application_id", UUID.class), rs.getString("channel"), rs.getString("title"), rs.getString("company"),
                rs.getString("company_key"), rs.getString("url"), rs.getString("to_email"), rs.getString("subject"), rs.getString("body"),
                rs.getString("letter"), strings(rs.getString("check_words")), (Integer) rs.getObject("score"), tree(rs.getString("fit")),
                tree(rs.getString("contact")), rs.getString("status"), rs.getString("error"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("approved_at", OffsetDateTime.class), rs.getObject("send_at", OffsetDateTime.class),
                rs.getObject("sent_at", OffsetDateTime.class), List.of((String[]) rs.getArray("bounced").getArray()), rs.getString("type"),
                tree(rs.getString("talk")));
    }

    private JsonNode tree(String text) {
        return text == null ? null : json.readTree(text);
    }

    private String text(JsonNode node) {
        return node == null ? null : json.writeValueAsString(node);
    }

    private List<String> strings(String text) {
        if (text == null) {
            return List.of();
        }
        JsonNode node = json.readTree(text);
        return node.isArray() ? node.valueStream().map(v -> v.asString("")).filter(v -> !v.isBlank()).toList() : List.of();
    }
}
