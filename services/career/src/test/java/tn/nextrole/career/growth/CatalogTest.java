package tn.nextrole.career.growth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The catalogue file of the repository, and the checks that keep a wrong entry out. */
class CatalogTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> ISSUERS = Set.of("AWS", "Microsoft", "NVIDIA", "Google Cloud", "Cisco", "Oracle", "CompTIA",
            "Red Hat", "ISTQB", "The Linux Foundation", "HashiCorp", "Scrum.org", "freeCodeCamp", "Kaggle", "MongoDB", "Databricks");

    @Test
    void theRepositoryFileIsValid() {
        List<Catalog.Entry> all = new Catalog().all();
        assertThat(all).hasSizeBetween(50, 90);
        for (Catalog.Entry e : all) {
            assertThat(e.url()).as(e.id()).startsWith("https://");
            assertThat(ISSUERS).as(e.id()).contains(e.issuer());
            assertThat(e.kindLabel()).isEqualTo(e.kind().label);
            assertThat(e.skills()).as(e.id()).isNotEmpty();
            assertThat(e.checkedOn()).as(e.id()).isBeforeOrEqualTo(LocalDate.now());
            assertThat(e.price()).as(e.id()).matches("gratuit|à vérifier|.*\\d+ (USD|EUR|TND).*");
            if (e.kind() == Catalog.Kind.completion) {
                assertThat(e.kindLabel()).isEqualTo("Attestation de suivi");
                assertThat(e.name().toLowerCase()).doesNotContain("certified", "certification");
            }
        }
        // Free starting points first, then the cheaper known prices, the unknown prices last
        assertThat(all.getFirst().free()).isTrue();
        assertThat(all.getLast().price()).isEqualTo("à vérifier");
        Double previous = 0.0;
        for (Catalog.Entry e : all) {
            Double amount = Catalog.amount(e.price());
            if (amount == null) {
                previous = Double.MAX_VALUE;
            } else {
                assertThat(amount).as(e.id()).isGreaterThanOrEqualTo(previous);
                previous = amount;
            }
        }
    }

    @Test
    void skillsFindTheirEntries() {
        Catalog catalog = new Catalog();
        assertThat(catalog.forSkill("Linux")).extracting(Catalog.Entry::id).contains("redhat-rh024-overview", "redhat-rhcsa");
        assertThat(catalog.forSkill("Docker")).as("related: containers").extracting(Catalog.Entry::id)
                .contains("redhat-ex188-cloud-native");
        assertThat(catalog.forSkill("Comptabilité")).isEmpty();
        assertThat(catalog.find("aws-cloud-practitioner")).get().extracting(Catalog.Entry::price).isEqualTo("100 USD");
    }

    @Test
    void aWrongEntryStopsTheLoad() {
        assertThatThrownBy(() -> load(entry("certif", "https://aws.amazon.com/x", "100 USD", "Exam"))).hasMessageContaining("bad kind");
        assertThatThrownBy(() -> load(entry("certification", "http://aws.amazon.com/x", "100 USD", "Exam")))
                .hasMessageContaining("https");
        assertThatThrownBy(() -> load(entry("certification", "https://exam-dumps.example.com/aws", "100 USD", "Exam")))
                .as("not the issuer's own site").hasMessageContaining("own site");
        assertThatThrownBy(() -> load(entry("certification", "", "100 USD", "Exam"))).hasMessageContaining("missing url");
        assertThatThrownBy(() -> load(entry("completion", "https://aws.amazon.com/x", "gratuit", "AWS Certified Course")))
                .as("a course badge is never a certification").hasMessageContaining("may not be named");
        assertThatThrownBy(() -> load(entry("certification", "https://aws.amazon.com/x", "about a hundred", "Exam")))
                .hasMessageContaining("price");
        assertThat(load(entry("certification", "https://aws.amazon.com/x", "", "Exam")).getFirst().price())
                .as("no price written: to check").isEqualTo("à vérifier");
    }

    private static List<Catalog.Entry> load(String entry) {
        return Catalog.load(JSON.readTree("{\"issuers\":{\"AWS\":[\"aws.amazon.com\"]},\"entries\":[" + entry + "]}"));
    }

    private static String entry(String kind, String url, String price, String name) {
        JsonNode e = JSON.createObjectNode().put("id", "x-1").put("name", name).put("issuer", "AWS").put("kind", kind)
                .put("level", "Débutant").put("prep", "1 h").put("price", price).put("url", url).put("checkedOn", "2026-12-01")
                .set("skills", JSON.createArrayNode().add("AWS"));
        return e.toString();
    }
}
