package tn.nextrole.career;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.test.ServiceIntegrationTest;
import tools.jackson.databind.JsonNode;

/** The candidate's home (lot C): offers since the last visit, the best offers for the CV, the last things done. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class HomeFlowTest extends ServiceIntegrationTest {

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database(registry, "career");
        registry.add("career.search.auto-when-empty", () -> "false");
        registry.add("career.apify.token", () -> "");
    }

    @Autowired
    Rls rls;
    @Autowired
    JdbcClient jdbc;

    @Test
    void theHomeShowsNewAndBestOffersAndTheLastSteps() {
        UUID amine = UUID.randomUUID();
        String token = bearer(amine, "candidate", "career");
        String tag = "hx" + UUID.randomUUID().toString().substring(0, 6);
        rls.asSystem(() -> {
            job(tag + ":1", "Développeur Angular " + tag, "Angular, TypeScript et Docker.", 1);
            job(tag + ":2", "Développeur Angular senior " + tag, "Angular et Kubernetes.", 20);
            job(tag + ":3", "Boulanger " + tag, "Pain et viennoiseries.", 1);
        });
        var saved = put("/api/career/profile", JSON.readTree("""
                {"target":"Développeur Angular","skills":[{"name":"Angular"},{"name":"TypeScript"}]}"""), token);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);

        String since = URLEncoder.encode(OffsetDateTime.now().minusDays(5).toString(), StandardCharsets.UTF_8);
        JsonNode home = read(get("/api/career/home?since=" + since, token));
        assertThat(home.get("newest").toString()).contains("Développeur Angular " + tag).doesNotContain("senior " + tag);
        assertThat(home.get("fresh").asInt()).isGreaterThanOrEqualTo(2);
        // The best offers: close to the wanted job only, best match first, with the match
        JsonNode best = home.get("best");
        assertThat(best.toString()).contains("Développeur Angular " + tag).doesNotContain("Boulanger " + tag);
        assertThat(best.get(0).get("score").asInt()).isPositive();
        assertThat(home.get("activity")).isEmpty();

        // An offer taken from the search leaves the best offers and shows in the activity
        String jobId = best.get(0).get("id").asString();
        assertThat(post("/api/career/applications", Map.of("jobId", jobId), token).statusCode()).isEqualTo(201);
        JsonNode after = read(get("/api/career/home", token));
        assertThat(after.get("best").toString()).doesNotContain(jobId);
        assertThat(after.get("activity").get(0).get("text").asString()).contains("Offre ajoutée");
        assertThat(after.get("activity").get(0).get("kind").asString()).isEqualTo("added");

        // Nobody else sees that activity; a date that is not one falls back to the last 7 days
        JsonNode other = read(get("/api/career/home?since=hier", bearer(UUID.randomUUID(), "candidate", "career")));
        assertThat(other.get("activity")).isEmpty();
        assertThat(other.get("newest").toString()).doesNotContain("senior " + tag);
    }

    @Test
    void theFiguresComeFromTheCandidatesOwnApplications() {
        UUID me = UUID.randomUUID();
        String token = bearer(me, "candidate", "career");
        JsonNode empty = read(get("/api/career/stats", token));
        assertThat(empty.get("total").asInt()).isZero();
        assertThat(empty.get("responseRate").isNull()).isTrue();
        assertThat(empty.get("weeks").size()).isEqualTo(8);

        String[] stages = {"to_send", "sent", "interview", "rejected", "offer"};
        java.time.LocalDate tenDaysAgo = java.time.LocalDate.now(java.time.ZoneId.of("Africa/Tunis")).minusDays(10);
        for (String stage : stages) {
            var made = post("/api/career/applications", Map.of("title", "Poste " + stage, "company", "Société",
                    "text", "Nous cherchons un développeur Angular pour notre équipe à Tunis."), token);
            assertThat(made.statusCode()).as(made.body()).isEqualTo(201);
            String id = read(made).get("id").asString();
            if (!stage.equals("to_send")) {
                var track = put("/api/career/applications/" + id + "/track",
                        Map.of("stage", stage, "sentAt", tenDaysAgo.toString()), token);
                assertThat(track.statusCode()).as(track.body()).isEqualTo(200);
            }
        }
        JsonNode s = read(get("/api/career/stats", token));
        assertThat(s.get("total").asInt()).isEqualTo(5);
        assertThat(s.get("stages").get("interview").asInt()).isEqualTo(1);
        assertThat(s.get("stages").get("dropped").asInt()).isZero();
        assertThat(s.get("sent").asInt()).isEqualTo(4);
        // interview, refusal, offer: 3 answers out of 4 sent; 2 reached an interview
        assertThat(s.get("answered").asInt()).isEqualTo(3);
        assertThat(s.get("responseRate").asInt()).isEqualTo(75);
        assertThat(s.get("interviewRate").asInt()).isEqualTo(50);
        // Moved today, sent 10 days ago
        assertThat(s.get("daysToAnswer").asInt()).isEqualTo(10);
        JsonNode last = s.get("weeks").get(7);
        assertThat(last.get("added").asInt()).isEqualTo(5);
        long sentInWeeks = 0;
        for (JsonNode w : s.get("weeks")) {
            sentInWeeks += w.get("sent").asLong();
        }
        assertThat(sentInWeeks).isEqualTo(4);
        // Nobody else's figures
        assertThat(read(get("/api/career/stats", bearer(UUID.randomUUID(), "candidate", "career"))).get("total").asInt()).isZero();
        assertThat(get("/api/career/stats", null).statusCode()).isEqualTo(401);
    }

    @Test
    void offersExplainTheirScoreFilterOnStatedFactsAndHaveACompanyPage() {
        UUID me = UUID.randomUUID();
        String token = bearer(me, "candidate", "career");
        String tag = "px" + UUID.randomUUID().toString().substring(0, 6);
        rls.asSystem(() -> {
            offer(tag + ":tn", "Développeur Angular " + tag, "Société " + tag, "Tunis", "tunisia",
                    "Nous cherchons un développeur Angular et TypeScript avec au moins 3 ans d'expérience. Poste hybride, "
                            + "2 jours de télétravail. Salaire : 2 500 DT net par mois. Contact : rh." + tag + "@example.com");
            offer(tag + ":de", "Angular Engineer " + tag, "Berlin Labs " + tag, "Berlin, Germany", "world",
                    "We are looking for an Angular engineer with 5+ years of experience. Visa sponsorship and relocation "
                            + "package provided. You will work with our team on the platform.");
        });
        var saved = put("/api/career/profile", JSON.readTree("""
                {"target":"Développeur Angular","skills":[{"name":"Angular"}],"countries":["TN","XX"]}"""), token);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        assertThat(read(get("/api/career/profile", token)).toString()).contains("\"countries\":[\"TN\"]");

        JsonNode all = read(get("/api/career/search?q=" + tag, token));
        assertThat(all.get("total").asInt()).isEqualTo(2);
        // The preferred country first, and why the score is what it is
        JsonNode first = all.get("items").get(0);
        assertThat(first.get("title").asString()).startsWith("Développeur Angular");
        assertThat(first.get("inCountries").asBoolean()).isTrue();
        assertThat(first.get("facts").get("country").asString()).isEqualTo("TN");
        assertThat(first.get("facts").get("salary").asString()).isEqualTo("2 500 DT");
        assertThat(first.get("explain").toString()).contains("Compétences", "Dans un de vos pays");
        assertThat(first.get("matched").toString()).contains("Angular");
        assertThat(first.get("missing").toString()).contains("TypeScript");
        JsonNode second = all.get("items").get(1);
        assertThat(second.get("inCountries").asBoolean()).isFalse();
        assertThat(second.get("facts").get("sponsorship").asBoolean()).isTrue();
        // The menus count what the offers state
        JsonNode facets = all.get("facets");
        assertThat(facets.get("countries").toString()).contains("\"TN\"", "\"DE\"");
        assertThat(facets.get("sponsorship").asInt()).isEqualTo(1);
        assertThat(facets.get("salary").asInt()).isEqualTo(1);
        assertThat(facets.get("experience").toString()).contains("2-4", "5+");

        // Each filter keeps only the offers that state it
        assertThat(total(token, tag, "&country=DE")).isEqualTo(1);
        assertThat(total(token, tag, "&country=mine")).isEqualTo(1);
        assertThat(total(token, tag, "&sponsorship=true")).isEqualTo(1);
        assertThat(total(token, tag, "&relocation=true")).isEqualTo(1);
        assertThat(total(token, tag, "&salary=true")).isEqualTo(1);
        assertThat(total(token, tag, "&exp=2-4")).isEqualTo(1);
        assertThat(total(token, tag, "&mode=hybrid")).isEqualTo(1);
        assertThat(total(token, tag, "&lang=en")).isEqualTo(1);
        assertThat(total(token, tag, "&skill=Angular")).isEqualTo(2);
        assertThat(total(token, tag, "&mode=onsite")).isZero();
        // A bad value is ignored, not an error
        assertThat(total(token, tag, "&country=France&exp=99")).isEqualTo(2);

        // The employer's page: its public offers only, no e-mail
        JsonNode companies = read(get("/api/career/search/companies", token));
        String slug = null;
        for (JsonNode c : companies.get("items")) {
            if (c.get("name").asString().equals("Société " + tag)) {
                slug = c.get("slug").asString();
            }
        }
        assertThat(slug).isNotNull();
        var page = get("/api/career/search/companies/" + slug, token);
        assertThat(page.statusCode()).as(page.body()).isEqualTo(200);
        JsonNode company = read(page);
        assertThat(company.get("offers").asInt()).isEqualTo(1);
        assertThat(company.get("countries").toString()).contains("TN");
        assertThat(company.get("modes").toString()).contains("hybrid");
        assertThat(page.body()).doesNotContain("@example.com");
        assertThat(get("/api/career/search/companies/nobody-" + tag, token).statusCode()).isEqualTo(404);
        assertThat(get("/api/career/search/companies/" + slug, null).statusCode()).isEqualTo(401);
    }

    private int total(String token, String tag, String filters) {
        var r = get("/api/career/search?q=" + tag + filters, token);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return read(r).get("total").asInt();
    }

    private void offer(String key, String title, String company, String location, String zone, String description) {
        jdbc.sql("""
                        insert into career.jobs (key, source, zone, title, company, location, url, description, found_at)
                        values (?, 'Keejob', ?, ?, ?, ?, ?, ?, now() - interval '1 day')""")
                .params(key, zone, title, company, location, "https://jobs.example.com/" + key.replace(':', '-'), description)
                .update();
    }

    private void job(String key, String title, String description, int daysAgo) {
        jdbc.sql("""
                        insert into career.jobs (key, source, zone, title, location, url, description, found_at)
                        values (?, 'Keejob', 'tunisia', ?, 'Tunis', ?, ?, now() - make_interval(days => ?))""")
                .params(key, title, "https://jobs.example.com/" + key.replace(':', '-'), description, daysAgo)
                .update();
    }
}
