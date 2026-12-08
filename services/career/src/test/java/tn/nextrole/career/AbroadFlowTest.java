package tn.nextrole.career;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.platform.test.ServiceIntegrationTest;
import tools.jackson.databind.JsonNode;

/**
 * Working abroad: every step has an official https source, a country without a checked source says so, and the
 * ticks are the candidate's own.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class AbroadFlowTest extends ServiceIntegrationTest {

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database(registry, "career");
        registry.add("career.search.auto-when-empty", () -> "false");
        registry.add("career.apify.token", () -> "");
    }

    @Test
    void checklistsComeFromOfficialSourcesAndTheTicksStayPrivate() {
        String me = bearer(UUID.randomUUID(), "candidate", "career");
        String other = bearer(UUID.randomUUID(), "candidate", "career");

        JsonNode list = read(get("/api/career/abroad", me));
        assertThat(list.get("checked").asString()).isEqualTo("2026-12-08");
        assertThat(list.get("countries").toString()).contains("\"code\":\"FR\"", "\"code\":\"DE\"", "\"code\":\"CA\"", "\"code\":\"BE\"");

        // Every step names a source of its country, and every source is an official https page.
        for (JsonNode row : list.get("countries")) {
            JsonNode c = read(get("/api/career/abroad/" + row.get("code").asString(), me)).get("country");
            java.util.Set<String> ids = new java.util.HashSet<>();
            for (JsonNode s : c.get("sources")) {
                assertThat(s.get("url").asString()).startsWith("https://");
                ids.add(s.get("id").asString());
            }
            for (JsonNode step : c.get("steps")) {
                assertThat(ids).contains(step.get("source").asString());
            }
        }
        // Belgium: no checked source, so no step at all, and the page says what is missing.
        JsonNode belgium = read(get("/api/career/abroad/BE", me)).get("country");
        assertThat(belgium.get("steps").size()).isZero();
        assertThat(belgium.get("missing").toString()).contains("visa");
        JsonNode france = read(get("/api/career/abroad/FR", me));
        assertThat(france.get("centres").asString()).contains("TLScontact", "site officiel");

        // Ticks: known steps and advice only, per candidate.
        assertThat(put("/api/career/abroad/FR/steps/situation", JSON.readTree("{\"done\":true}"), me).statusCode()).isEqualTo(200);
        assertThat(put("/api/career/abroad/FR/steps/conseil-budget", JSON.readTree("{\"done\":true}"), me).statusCode()).isEqualTo(200);
        assertThat(put("/api/career/abroad/FR/steps/inventee", JSON.readTree("{\"done\":true}"), me).statusCode()).isEqualTo(404);
        assertThat(get("/api/career/abroad/ZZ", me).statusCode()).isEqualTo(404);
        assertThat(read(get("/api/career/abroad/FR", me)).get("done").toString()).contains("situation", "conseil-budget");
        assertThat(read(get("/api/career/abroad/FR", other)).get("done").size()).isZero();
        JsonNode untick = read(put("/api/career/abroad/FR/steps/situation", JSON.readTree("{\"done\":false}"), me));
        assertThat(untick.get("done").toString()).doesNotContain("\"situation\"");
        assertThat(get("/api/career/abroad", null).statusCode()).isEqualTo(401);
    }
}
