package tn.nextrole.career.cv;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Lot CV-2: the design of the CV is checked by the server, with a safe default for every option. */
class CvDesignTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static JsonNode design(String json) {
        return CvTree.clean(JSON.readTree("{\"design\":" + json + "}")).get("design");
    }

    @Test
    void twelveTemplatesEachSayingWhetherAnAtsReadsIt() {
        assertThat(CvDesign.TEMPLATES).hasSize(12);
        assertThat(CvTree.TEMPLATES).containsExactly("modern", "minimal", "corporate", "executive", "creative", "technical",
                "academic", "ats", "hospitality", "sales", "international", "european");
        assertThat(CvDesign.TEMPLATES).anyMatch(CvDesign.Template::ats).anyMatch(t -> !t.ats());
    }

    @Test
    void nothingGivenGivesTheDefaults() {
        assertThat(design("null").toString()).isEqualTo("""
                {"template":"modern","pages":1,"color":"#2f7053","font":"sans","size":"m","margins":"normal","spacing":"normal",\
                "columns":1,"icons":false,"photo":false}""");
    }

    @Test
    void theThreeOldNamesStillWork() {
        assertThat(design("{\"template\":\"original\"}").get("template").asString()).isEqualTo("modern");
        JsonNode classique = design("{\"template\":\"classique\",\"pages\":2}");
        assertThat(classique.get("template").asString()).isEqualTo("executive");
        assertThat(classique.get("font").asString()).isEqualTo("georgia");
        assertThat(classique.get("pages").asInt()).isEqualTo(2);
        JsonNode compact = design("{\"template\":\"compact\"}");
        assertThat(compact.get("template").asString()).isEqualTo("technical");
        assertThat(compact.get("columns").asInt()).isEqualTo(2);
        assertThat(compact.get("color").asString()).isEqualTo("#2f7053");
    }

    @Test
    void validOptionsAreKept() {
        JsonNode d = design("""
                {"template":"creative","pages":2,"color":"#8B1E3F","font":"times","size":"l","margins":"wide","spacing":"airy",
                 "columns":1,"icons":false,"photo":true}""");
        assertThat(d.toString()).isEqualTo("""
                {"template":"creative","pages":2,"color":"#8b1e3f","font":"times","size":"l","margins":"wide","spacing":"airy",\
                "columns":1,"icons":false,"photo":true}""");
    }

    @Test
    void unknownValuesFallBackToTheTemplatesDefaults() {
        JsonNode d = design("""
                {"template":"<script>","pages":7,"color":"red; background:url(x)","font":"Comic Sans","size":"xxl",
                 "margins":0,"spacing":"","columns":3,"icons":"yes","photo":"yes"}""");
        assertThat(d.toString()).isEqualTo("""
                {"template":"modern","pages":1,"color":"#2f7053","font":"sans","size":"m","margins":"normal","spacing":"normal",\
                "columns":1,"icons":false,"photo":false}""");
        JsonNode academic = design("{\"template\":\"academic\",\"font\":\"Wingdings\"}");
        assertThat(academic.get("font").asString()).isEqualTo("times");
        assertThat(academic.get("color").asString()).isEqualTo("#8b1e3f");
    }

    @Test
    void theAtsTemplateStaysOneColumnWithoutIconsOrPhoto() {
        JsonNode d = design("{\"template\":\"ats\",\"columns\":2,\"icons\":true,\"photo\":true}");
        assertThat(d.get("columns").asInt()).isEqualTo(1);
        assertThat(d.get("icons").asBoolean()).isFalse();
        assertThat(d.get("photo").asBoolean()).isFalse();
    }

    @Test
    void everyColourReadsOnWhite() {
        for (String c : CvDesign.PALETTE) {
            assertThat(contrast(c)).as(c).isGreaterThanOrEqualTo(CvDesign.MIN_CONTRAST);
            assertThat(design("{\"color\":\"" + c + "\"}").get("color").asString()).isEqualTo(c);
        }
        for (CvDesign.Template t : CvDesign.TEMPLATES) {
            assertThat(contrast(t.color())).as(t.id()).isGreaterThanOrEqualTo(CvDesign.MIN_CONTRAST);
        }
        // A light custom colour is darkened until it reads, in the same hue
        String yellow = design("{\"color\":\"#ffd700\"}").get("color").asString();
        assertThat(yellow).isNotEqualTo("#ffd700");
        assertThat(contrast(yellow)).isGreaterThanOrEqualTo(CvDesign.MIN_CONTRAST);
        assertThat(contrast(design("{\"color\":\"#ffffff\"}").get("color").asString())).isGreaterThanOrEqualTo(CvDesign.MIN_CONTRAST);
        // The web darkens the same way (cv-design.ts): the same answer for the same colour
        assertThat(CvDesign.readable("#ffd700")).isEqualTo(yellow);
        assertThat(CvDesign.readable("#ffffff")).isEqualTo("#6e6e6e");
    }

    @Test
    void theRestOfTheTreeIsUntouched() {
        JsonNode tree = CvTree.clean(JSON.readTree("""
                {"design":{"template":"hospitality"},"header":{"name":"Amine"},
                 "sections":[{"id":"skills","type":"skills","title":"Compétences","items":[]}],"hidden":{"skills":true}}"""));
        assertThat(tree.get("header").get("name").asString()).isEqualTo("Amine");
        assertThat(tree.get("sections").get(0).get("id").asString()).isEqualTo("skills");
        assertThat(tree.get("hidden").get("skills").asBoolean()).isTrue();
        assertThat(tree.get("design").get("icons").asBoolean()).isTrue();
    }

    private static double contrast(String hex) {
        return CvDesign.contrastWithWhite(Integer.parseInt(hex.substring(1, 3), 16), Integer.parseInt(hex.substring(3, 5), 16),
                Integer.parseInt(hex.substring(5, 7), 16));
    }
}
