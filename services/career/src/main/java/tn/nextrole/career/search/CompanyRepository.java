package tn.nextrole.career.search;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SQL on career.company_sites and career.company_contacts: the same for every member, written by the service only. */
@Repository
class CompanyRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    CompanyRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Optional<CompanyContacts.Company> find(String key) {
        return jdbc.sql("select name, site, site_source, hours::text as hours, status, checked_at, careers from career.company_sites where key = ?")
                .param(key)
                .query((rs, n) -> new CompanyContacts.Company(key, rs.getString("name"), true, rs.getString("site"), rs.getString("site_source"),
                        rs.getString("hours") == null ? null : json.readTree(rs.getString("hours")), rs.getString("status"),
                        rs.getObject("checked_at", OffsetDateTime.class), contacts(key), rs.getString("careers")))
                .optional();
    }

    /** Its careers site was read: where it is (kept when none was found this time), and when. */
    void careers(String key, String name, String url) {
        jdbc.sql("""
                        insert into career.company_sites (key, name, status, checked_at, careers, offers_at)
                        values (?, ?, 'unreachable', now() - interval '1 year', ?, now())
                        on conflict (key) do update set careers = coalesce(excluded.careers, career.company_sites.careers), offers_at = now()""")
                .params(key, name, url)
                .update();
    }

    /** The companies whose site is known and whose careers pages were not read this week, the never read first. */
    List<String[]> toCrawl(int days, int limit) {
        return jdbc.sql("""
                        select key, name from career.company_sites
                        where coalesce(site, '') <> '' and (offers_at is null or offers_at < now() - make_interval(days => ?))
                        order by offers_at nulls first, checked_at desc limit ?""")
                .params(days, limit)
                .query((rs, n) -> new String[] {rs.getString("key"), rs.getString("name")})
                .list();
    }

    private List<CompanyContacts.Contact> contacts(String key) {
        return jdbc.sql("select email, kind, source_kind, source_url, status, found_at from career.company_contacts where company_key = ? "
                        + "order by (kind = 'recruitment') desc, found_at limit 8")
                .param(key)
                .query((rs, n) -> new CompanyContacts.Contact(rs.getString("email"), rs.getString("kind"), rs.getString("source_kind"),
                        rs.getString("source_url"), rs.getString("status"), rs.getObject("found_at", OffsetDateTime.class)))
                .list();
    }

    /** The result of a search: the addresses seen again keep their first date; one that was refused stays refused. */
    void save(String key, String name, String site, String siteSource, JsonNode hours, String status, List<CompanyContacts.Contact> contacts) {
        jdbc.sql("""
                        insert into career.company_sites (key, name, site, site_source, hours, status, checked_at)
                        values (?, ?, ?, ?, cast(? as jsonb), ?, now())
                        on conflict (key) do update set name = excluded.name, site = coalesce(excluded.site, career.company_sites.site),
                            site_source = coalesce(excluded.site_source, career.company_sites.site_source),
                            hours = coalesce(excluded.hours, career.company_sites.hours), status = excluded.status, checked_at = now()""")
                .params(key, Text.cut(name, 200), site == null ? null : Text.cut(site, 300), siteSource,
                        hours == null ? null : json.writeValueAsString(hours), status)
                .update();
        for (CompanyContacts.Contact c : contacts) {
            jdbc.sql("""
                            insert into career.company_contacts (company_key, email, kind, source_kind, source_url, status)
                            values (?, ?, ?, ?, ?, ?)
                            on conflict (company_key, email) do update set checked_at = now(), kind = excluded.kind,
                                source_kind = excluded.source_kind, source_url = excluded.source_url,
                                status = case when career.company_contacts.status = 'refused' then 'refused' else excluded.status end""")
                    .params(key, c.email(), c.kind(), c.source(), Text.cut(c.sourceUrl(), 800), c.status())
                    .update();
        }
    }

    /** What its own site says it does, with the day it was read. */
    Optional<CompanyReader.Profile> profile(String key) {
        return jdbc.sql("select profile::text as profile, profile_at from career.company_sites where key = ? and profile is not null").param(key)
                .query((rs, n) -> {
                    JsonNode p = json.readTree(rs.getString("profile"));
                    return new CompanyReader.Profile(p.path("industry").asString(""), p.path("about").asString(""), words(p.path("technologies")),
                            words(p.path("roles")), words(p.path("pages")), rs.getObject("profile_at", OffsetDateTime.class));
                }).optional();
    }

    private static List<String> words(JsonNode list) {
        return list.valueStream().map(x -> x.asString("")).filter(x -> !x.isBlank()).toList();
    }

    void profile(String key, JsonNode profile) {
        jdbc.sql("update career.company_sites set profile = cast(? as jsonb), profile_at = now() where key = ?")
                .params(json.writeValueAsString(profile), key).update();
    }

    /** The companies that publish an address for applications, which no mail came back from. */
    List<String> withRecruitment() {
        // A job board's own address is never an employer's; a company with its own careers site takes applications there
        return jdbc.sql("""
                        select company_key from career.company_contacts where kind = 'recruitment' and status = 'published'
                          and email !~* '@([a-z0-9-]+\\.)*(keejob|tanitjobs|tunisietravail|emploi|emploitunisie|linkedin|indeed|bayt|optioncarriere|farojob|jobi|glassdoor|welcometothejungle)\\.'
                        union select key from career.company_sites where careers is not null""")
                .query(String.class).list();
    }

    /** A web search about this company was made within these days. */
    boolean searchedOnTheWeb(String key, int days) {
        return jdbc.sql("select exists (select 1 from career.company_sites where key = ? and web_at > now() - make_interval(days => ?))")
                .params(key, days).query(Boolean.class).single();
    }

    void searchedOnTheWeb(String key) {
        jdbc.sql("update career.company_sites set web_at = now() where key = ?").param(key).update();
    }

    int webSearches(String month) {
        return jdbc.sql("select coalesce(max(n), 0) from career.web_searches where month = ?").param(month).query(Integer.class).single();
    }

    /** One more web search this month; false once {@code max} were made. */
    boolean takeWebSearch(String month, int max) {
        if (max <= 0) {
            return false;
        }
        return jdbc.sql("insert into career.web_searches (month, n) values (?, 1) on conflict (month) do update set n = career.web_searches.n + 1 "
                + "where career.web_searches.n < ?").params(month, max).update() == 1;
    }

    boolean isRefused(String email) {
        return jdbc.sql("select exists (select 1 from career.company_contacts where email = ? and status = 'refused')").param(email)
                .query(Boolean.class).single();
    }

    /** An address that only an offer gave is written down too; the company still has to be looked for. */
    void refused(String key, String name, String email, String sourceUrl) {
        int known = jdbc.sql("update career.company_contacts set status = 'refused', checked_at = now() where email = ?").param(email).update();
        if (known == 0) {
            jdbc.sql("insert into career.company_sites (key, name, status, checked_at) values (?, ?, 'unreachable', now() - interval '1 year') "
                    + "on conflict (key) do nothing").params(key, Text.cut(name == null || name.isBlank() ? key : name, 200)).update();
            jdbc.sql("insert into career.company_contacts (company_key, email, kind, source_kind, source_url, status) values (?, ?, 'general', 'offer', ?, 'refused')")
                    .params(key, email, Text.cut(sourceUrl == null ? "" : sourceUrl, 800)).update();
        }
    }
}
