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

    private void job(String key, String title, String description, int daysAgo) {
        jdbc.sql("""
                        insert into career.jobs (key, source, zone, title, location, url, description, found_at)
                        values (?, 'Keejob', 'tunisia', ?, 'Tunis', ?, ?, now() - make_interval(days => ?))""")
                .params(key, title, "https://jobs.example.com/" + key.replace(':', '-'), description, daysAgo)
                .update();
    }
}
