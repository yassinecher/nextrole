package tn.nextrole.career.profile;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Where each information comes from, whether the person confirmed it, and how it was before. */
class ProfileDocTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void whatAFileSaysWaitsWhatThePersonAcceptsIsConfirmed() {
        ObjectNode fromCv = ProfileDoc.merge(ProfileDoc.empty(), JSON.readTree("""
                {"entries":[{"kind":"job","title":"Développeur Java","org":"Vermeg","dates":"2024"},
                            {"kind":"job","type":"freelance","title":"Développeur web","org":"Plusieurs clients","dates":"2018 - 2023"}],
                 "skills":[{"name":"Java"}]}"""), "cv");
        JsonNode job = fromCv.path("entries").get(0);
        assertThat(job.path("type").asString()).isEqualTo("employment");
        assertThat(job.path("typeSure").asBoolean()).isFalse();
        assertThat(job.path("confirmed").asBoolean()).isFalse();
        assertThat(fromCv.path("entries").get(1).path("type").asString()).isEqualTo("freelance");
        assertThat(fromCv.path("entries").get(1).path("typeSure").asBoolean()).isTrue();
        assertThat(fromCv.path("skills").get(0).path("confirmed").asBoolean()).isFalse();

        ObjectNode more = ProfileDoc.merge(fromCv, JSON.readTree("""
                {"entries":[{"kind":"project","type":"client","typeSure":true,"title":"Boutique en ligne","bullets":["Paiement en ligne"]}]}"""), "growth");
        JsonNode shop = more.path("entries").valueStream().filter(e -> "Boutique en ligne".equals(e.path("title").asString())).findFirst().orElseThrow();
        assertThat(shop.path("confirmed").asBoolean()).isTrue();
        assertThat(shop.path("source").asString()).isEqualTo("growth");
        assertThat(shop.path("type").asString()).isEqualTo("client");
    }

    @Test
    void anEntryWithMoreDetailKeepsHowItWasBefore() {
        ObjectNode doc = ProfileDoc.merge(ProfileDoc.empty(), JSON.readTree("""
                {"entries":[{"kind":"job","title":"Développeur web freelance","dates":"2018 - 2023","bullets":["Sites pour des restaurants"],"tools":["PHP"]}]}"""), "cv");
        String id = doc.path("entries").get(0).path("id").asString();
        ObjectNode more = ProfileDoc.merge(doc, JSON.readTree("""
                {"entries":[{"into":"%s","kind":"job","title":"Autre titre","org":"Plusieurs clients","bullets":["API de réservation"],"tools":["Spring Boot","PHP"]}]}"""
                .formatted(id)), "growth");
        assertThat(more.path("entries")).hasSize(1);
        JsonNode e = more.path("entries").get(0);
        assertThat(e.path("title").asString()).as("the title stays the person's").isEqualTo("Développeur web freelance");
        assertThat(e.path("org").asString()).isEqualTo("Plusieurs clients");
        assertThat(e.path("bullets").valueStream().map(b -> b.asString())).containsExactly("Sites pour des restaurants", "API de réservation");
        assertThat(e.path("tools").valueStream().map(b -> b.asString())).containsExactly("PHP", "Spring Boot");
        assertThat(e.path("source").asString()).as("where it first came from").isEqualTo("cv");
        assertThat(e.path("earlier")).hasSize(1);
        assertThat(e.path("earlier").get(0).path("bullets")).hasSize(1);
        assertThat(e.path("earlier").get(0).path("by").asString()).isEqualTo("growth");
        assertThat(ProfileDoc.clean(more)).as("read again, nothing is lost").isEqualTo(more);
    }

    @Test
    void whatThePageSendsNeverChangesTheHistory() {
        ObjectNode doc = ProfileDoc.merge(ProfileDoc.empty(), JSON.readTree("""
                {"entries":[{"kind":"job","title":"Développeur","org":"Vermeg","dates":"2024"}]}"""), "cv");
        ObjectNode page = doc.deepCopy();
        ((ObjectNode) page.path("entries").get(0)).put("title", "Développeur Java").putArray("earlier").addObject().put("title", "Directeur");
        ObjectNode saved = ProfileDoc.saved(doc, page);
        JsonNode e = saved.path("entries").get(0);
        assertThat(e.path("earlier")).hasSize(1);
        assertThat(e.path("earlier").get(0).path("title").asString()).isEqualTo("Développeur");
        assertThat(ProfileDoc.saved(saved, saved).path("entries").get(0).path("earlier")).as("nothing changed, nothing added").hasSize(1);
    }
}
