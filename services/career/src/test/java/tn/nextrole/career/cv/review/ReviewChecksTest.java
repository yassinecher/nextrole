package tn.nextrole.career.cv.review;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.cv.CvTree;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** What the code checks without the AI: contact, sections, titles, dates, length, template. */
class ReviewChecksTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    static ObjectNode goodCv() {
        StringBuilder bullets = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            bullets.append(i == 0 ? "" : ",").append("""
                    {"id":"b%d","text":"Développé une API REST en Java avec Spring Boot pour le module de paiement de l’équipe, testée avec JUnit et revue en équipe chaque semaine."}"""
                    .formatted(i));
        }
        return CvTree.clean(JSON.readTree("""
                {"design":{"template":"modern","pages":1},
                 "header":{"name":"Sarra Mansour","title":"Développeuse Java","email":"sarra@example.com","phone":"+216 20 000 000",
                           "location":"Tunis","links":[]},
                 "summary":"Développeuse Java, à l’aise avec Spring Boot et les API REST. Cherche un premier emploi à Tunis.",
                 "sections":[
                  {"id":"experience","type":"jobs","title":{"fr":"Expériences","en":"Experience"},"items":[
                    {"id":"vermeg","title":"Stagiaire développeuse Java","where":"Vermeg · Tunis","date":"02/2025 – 07/2025","bullets":[%s]},
                    {"id":"sofrecom","title":"Stagiaire","where":"Sofrecom","date":"07/2024 – 08/2024","bullets":[%s]}]},
                  {"id":"education","type":"education","title":"Formation","items":[
                    {"id":"esprit","degree":"Diplôme d’ingénieur en informatique","school":"ESPRIT","place":"Tunis","date":"09/2021 – 06/2026",
                     "text":"Option architecture des systèmes d’information, projets en équipe chaque semestre."}]},
                  {"id":"skills","type":"skills","title":"Compétences","items":[{"id":"s1","label":"Langages","terms":["Java","SQL","TypeScript"]},
                    {"id":"s2","label":"Frameworks","terms":["Spring Boot","Angular","JUnit"]}]},
                  {"id":"languages","type":"lines","title":"Langues","items":[{"id":"l1","text":"Arabe : langue maternelle"},
                    {"id":"l2","text":"Français : courant"},{"id":"l3","text":"Anglais : professionnel"}]}],
                 "hidden":{}}""".formatted(bullets, bullets)));
    }

    private static List<String> ids(ReviewChecks.Result r) {
        return r.findings().stream().map(ReviewChecks.Finding::id).toList();
    }

    @Test
    void aCompleteCvPassesEveryCheck() {
        ReviewChecks.Result r = ReviewChecks.run(goodCv(), "fr", "Développeuse Java");
        assertThat(ids(r)).isEmpty();
        assertThat(r.checks()).allMatch(ReviewChecks.Check::ok);
        assertThat(r.score("ats")).isEqualTo(100);
        assertThat(r.score("presentation")).isEqualTo(100);
    }

    @Test
    void contactSectionsTitlesDatesAndTemplateAreChecked() {
        ObjectNode cv = goodCv();
        ObjectNode header = (ObjectNode) cv.get("header");
        header.put("email", "");
        header.put("phone", "");
        ((ObjectNode) cv.get("design")).put("template", "creative");
        // a section with an unusual title, a job without a date, no languages
        ObjectNode jobs = (ObjectNode) cv.get("sections").get(0);
        jobs.put("title", "Mon aventure");
        ((ObjectNode) jobs.get("items").get(1)).put("date", "");
        ((ObjectNode) cv.get("hidden")).put("languages", true);

        ReviewChecks.Result r = ReviewChecks.run(cv, "fr", null);
        assertThat(ids(r)).contains("contact.email", "contact.phone", "titles.standard", "dates.missing", "section.languages",
                "template.ats");
        assertThat(r.findings()).allMatch(f -> !f.why().isBlank());
        assertThat(r.checks().stream().filter(c -> !c.ok()).map(ReviewChecks.Check::id))
                .contains("contact", "titles", "dates", "template", "sections");
        assertThat(r.score("ats")).isLessThan(50);
    }

    @Test
    void lengthAndTwoColumnsAreChecked() {
        ObjectNode cv = goodCv();
        ((ObjectNode) cv.get("design")).put("template", "modern").put("columns", 2);
        ReviewChecks.Result twoColumns = ReviewChecks.run(CvTree.clean(cv), "fr", null);
        assertThat(ids(twoColumns)).contains("template.columns");

        JsonNode tiny = CvTree.clean(JSON.readTree("""
                {"header":{"name":"Sarra","email":"sarra@example.com","phone":"1"},
                 "sections":[{"id":"x","type":"jobs","title":"Expériences","items":[{"id":"j","title":"Stage","date":"2025"}]}]}"""));
        ReviewChecks.Result r = ReviewChecks.run(tiny, "fr", "Développeuse Java");
        assertThat(ids(r)).contains("length.short", "section.education", "section.skills", "summary.missing", "experience.empty");
    }

    @Test
    void theTitleIsComparedWithTheTargetRole() {
        ReviewChecks.Result r = ReviewChecks.run(goodCv(), "fr", "Serveuse");
        assertThat(ids(r)).containsExactly("title.target");
    }
}
