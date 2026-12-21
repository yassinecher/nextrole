package tn.nextrole.career.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** LinkedIn and Indeed offers as Apify's actors give them; no call to Apify. */
class ApifyTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 25);

    @Test
    void linkedinItemsBecomeOffers() {
        JsonNode items = JSON.readTree("""
                [{"id":"4100","title":"Développeur Full Stack","companyName":"Vermeg","location":"Tunis, Tunisia",
                  "link":"https://www.linkedin.com/jobs/view/4100","descriptionText":"Angular, Spring Boot",
                  "employmentType":"Full-time","postedAt":"2099-11-24","workRemoteAllowed":false},
                 {"id":"4101","title":"","link":"https://www.linkedin.com/jobs/view/4101"},
                 {"id":"4102","title":"Old offer","link":"https://www.linkedin.com/jobs/view/4102","postedAt":"2020-01-01"}]
                """);
        List<Sources.Found> found = Sources.linkedinJobs(items, 30);
        assertThat(found).hasSize(1);
        Sources.Found f = found.getFirst();
        assertThat(f.key()).isEqualTo("linkedin:4100");
        assertThat(f.source()).isEqualTo("LinkedIn");
        assertThat(f.zone()).isEqualTo("tunisia");
        assertThat(f.company()).isEqualTo("Vermeg");
        assertThat(f.description()).contains("Spring Boot");
    }

    @Test
    void indeedItemsBecomeOffers() {
        JsonNode items = JSON.readTree("""
                [{"id":"ab1","positionName":"Comptable","company":"Fiduciaire","location":"Sfax","url":"https://tn.indeed.com/viewjob?jk=ab1",
                  "description":"Sage","jobType":["CDI"],"postedAt":"3 days ago"},
                 {"error":"FOUND_NO_RESULTS","errorDescription":"none"}]
                """);
        List<Sources.Found> found = Sources.indeedJobs(items, 30, TODAY);
        assertThat(found).hasSize(1);
        assertThat(found.getFirst().key()).isEqualTo("indeed:ab1");
        assertThat(found.getFirst().zone()).isEqualTo("tunisia");
        assertThat(found.getFirst().postedAt()).isEqualTo(TODAY.minusDays(3));
        assertThat(Text.contracts(found.getFirst().employmentType(), found.getFirst().title())).containsExactly("cdi");
    }

    @Test
    void relativeDates() {
        assertThat(Sources.relativeDate("Today", TODAY)).isEqualTo(TODAY);
        assertThat(Sources.relativeDate("Just posted", TODAY)).isEqualTo(TODAY);
        assertThat(Sources.relativeDate("30+ days ago", TODAY)).isEqualTo(TODAY.minusDays(30));
        assertThat(Sources.relativeDate("il y a 2 jours", TODAY)).isEqualTo(TODAY.minusDays(2));
        assertThat(Sources.relativeDate("5 hours ago", TODAY)).isEqualTo(TODAY);
        assertThat(Sources.relativeDate("", TODAY)).isNull();
    }

    @Test
    void fewSearchesAndOneLinkedinUrlEach() {
        assertThat(Apify.searches(List.of(), 3)).containsExactly("");
        assertThat(Apify.searches(List.of("Java", "Java", " ", "Angular", "DevOps", "React"), 3)).containsExactly("Java", "Angular", "DevOps");
        assertThat(Apify.linkedinUrl("Full stack", 24))
                .isEqualTo("https://www.linkedin.com/jobs/search/?keywords=Full+stack&location=Tunisia&f_TPR=r86400");
    }

    /** Diagnosis of 2026-12-21: LinkedIn searched 3 titles out of 61, always the same. All of them now, in turns. */
    @Test
    void everyTitleIsSearchedInTurnAndTheVagueOnesNever() {
        List<String> titles = List.of("Engineer", "Développeur Java", "Ingénieur DevOps", "Développeur Angular", "Data Engineer", "Développeur Java");
        List<String> day0 = Apify.rotated(titles, 2, 2, 0);
        assertThat(day0).containsExactly("\"Développeur Java\" OR \"Ingénieur DevOps\"", "\"Développeur Angular\" OR \"Data Engineer\"");
        assertThat(String.join(" ", day0)).doesNotContain("\"Engineer\"");
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (long day = 0; day < 4; day++) {
            seen.addAll(Apify.rotated(titles, 1, 1, day));
        }
        assertThat(seen).containsExactlyInAnyOrder("Développeur Java", "Ingénieur DevOps", "Développeur Angular", "Data Engineer");
        assertThat(Apify.rotated(List.of(), 3, 7, 5)).containsExactly("");
        assertThat(Apify.rotated(List.of("Engineer"), 3, 7, 5)).as("only vague words: kept rather than nothing").containsExactly("Engineer");
    }
}
