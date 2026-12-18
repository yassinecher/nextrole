package tn.nextrole.career.cv.target;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.apply.OfferCv;
import tn.nextrole.career.cv.CvLibrary;
import tn.nextrole.career.cv.CvTree;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Lot CV-5 without the database: the AI's plan is written here (no AI is called) and the code must
 * keep only what the facts say.
 */
class TargetCvTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String JOB = "11111111-1111-4111-8111-111111111111";
    private static final String PROJECT = "22222222-2222-4222-8222-222222222222";
    private static final String SCHOOL = "33333333-3333-4333-8333-333333333333";

    /** An IT engineer: one internship, one project, a school; no restaurant, no sales. */
    private static final JsonNode ENGINEER = JSON.readTree("""
            {"target": "Ingénieur logiciel Java",
             "entries": [
               {"id": "%s", "kind": "job", "title": "Stagiaire développeur Java", "org": "Vermeg", "place": "Tunis", "dates": "2024 - 2025",
                "bullets": ["Développé une API REST en Java avec Spring Boot pour 3 agences",
                            "Travaillé en équipe de 4 avec Scrum",
                            "Présenté l’application aux utilisateurs chaque semaine"],
                "tools": ["Java", "Spring Boot"]},
               {"id": "%s", "kind": "project", "title": "Application de covoiturage", "dates": "2023",
                "bullets": ["Construit une application Angular et Spring Boot avec PostgreSQL et Docker"], "tools": ["Angular", "Docker"]},
               {"id": "%s", "kind": "education", "title": "Diplôme d’ingénieur en informatique", "org": "ESPRIT", "dates": "2021 - 2026"}],
             "skills": [{"name": "Java", "group": "Langages"}, {"name": "Spring Boot", "group": "Frameworks"},
                        {"name": "Angular", "group": "Frameworks"}, {"name": "Docker", "group": "Outils"}],
             "languages": [{"name": "Arabe", "level": "native"}, {"name": "Français", "level": "fluent"}, {"name": "Anglais", "level": "professional"}]}
            """.formatted(JOB, PROJECT, SCHOOL));

    @Test
    void anEngineerGetsARestaurantCvWithoutInventedHospitality() {
        ObjectNode base = CvLibrary.sectionsOf(ENGINEER, "fr");
        String scrum = bullet(base, "Scrum");
        String users = bullet(base, "utilisateurs");
        String api = bullet(base, "API REST");
        JsonNode plan = JSON.readTree("""
                {"summary": "Ingénieur avec une expérience du service en salle et de la caisse.",
                 "rewrite": [{"id": "%s", "text": "Travaillé chaque jour en équipe de 4, en se répartissant les tâches"},
                             {"id": "%s", "text": "Servi les clients au restaurant pendant le stage"}],
                 "transferable": [{"id": "teamwork", "proof": "%s"}, {"id": "customers", "proof": "%s"},
                                  {"id": "pressure", "proof": "%s"}, {"id": "teleport", "proof": "%s"}],
                 "hide": [],
                 "questions": [{"key": "served_customers", "question": "Avez-vous déjà servi des clients ?",
                                "why": "Une expérience de service compte beaucoup pour un restaurant.", "kind": "entry"},
                               {"key": "Bad Key!", "question": "pas une question", "why": "", "kind": "fact"}],
                 "gaps": ["Expérience en restauration"]}
                """.formatted(scrum, api, scrum, users, api, scrum));
        TargetCv.Goal goal = new TargetCv.Goal("serveur dans un restaurant", "hospitality", "serveur dans un restaurant", null, null, null);
        String from = TargetCv.sectorOf(base, ENGINEER);
        assertThat(from).isEqualTo("tech");

        TargetCv.Built built = TargetCv.build(base, "fr", ENGINEER, goal, from, plan, TargetCv.vocabulary(base, ENGINEER));

        assertThat(built.change()).isTrue();
        JsonNode tree = built.tree();
        String visible = visibleText(tree);
        assertThat(visible).doesNotContain("service en salle", "caisse", "Servi les clients", "restaurant pendant");
        assertThat(CvTree.pick(tree.path("header").get("title"), "fr")).isEqualTo("Serveur dans un restaurant");
        assertThat(CvTree.pick(tree.get("summary"), "fr")).isEqualTo("Objectif : serveur dans un restaurant.");
        assertThat(tree.path("design").path("template").asString()).isEqualTo("hospitality");
        // Transferable skills first, each with a fact that shows it; the others refused
        JsonNode first = tree.path("sections").get(0);
        assertThat(first.path("id").asString()).isEqualTo("key-skills");
        assertThat(first.toString()).contains("Travail en équipe", "Contact avec les clients").doesNotContain("Calme sous pression");
        assertThat(built.view().path("transferable").toString()).contains("équipe de 4", "utilisateurs");
        assertThat(built.view().path("notes").toString()).contains("Calme sous pression", "résumé");
        // The reworded bullet keeps the same facts; the invented one is refused, and the code bullet set aside
        assertThat(visible).contains("en se répartissant les tâches", "utilisateurs").doesNotContain("API REST");
        assertThat(OfferCv.allText(tree)).contains("Développé une API REST en Java avec Spring Boot pour 3 agences");
        // Programming set aside (hidden, not deleted), experience before the projects
        assertThat(tree.path("hidden").path(PROJECT).asBoolean(false)).isTrue();
        assertThat(OfferCv.allText(tree)).contains("Application de covoiturage");
        assertThat(visible).doesNotContain("PostgreSQL");
        assertThat(sectionTypes(tree)).startsWith("skills", "jobs", "education");
        // One valid question kept
        assertThat(built.questions()).extracting(TargetCv.Question::key).containsExactly("served_customers");
        assertThat(built.view().path("gaps").toString()).contains("Expérience en restauration");
    }

    @Test
    void aJavaCvComesFromRealJavaFactsOnly() {
        ObjectNode base = CvLibrary.sectionsOf(ENGINEER, "fr");
        String api = bullet(base, "API REST");
        String offer = """
                Développeur Java Spring Boot. Vous maîtrisez Java, Spring Boot et Kubernetes.
                3 ans d’expérience minimum, Bac+5, anglais courant. Permis B souhaité.""";
        JsonNode plan = JSON.readTree("""
                {"summary": "Ingénieur Java avec Spring Boot et Kubernetes.",
                 "terms_first": ["Java", "Spring Boot", "Kubernetes"],
                 "rewrite": [{"id": "%s", "text": "Développé une API REST en Java avec Spring Boot pour 5 agences"}],
                 "gaps": ["Kubernetes"]}
                """.formatted(api));
        TargetCv.Goal goal = new TargetCv.Goal("Développeur Java", "tech", null, "Développeur Java Spring Boot", "Banque", offer);
        List<String> vocabulary = TargetCv.vocabulary(base, ENGINEER);
        TargetCv.Built built = TargetCv.build(base, "fr", ENGINEER, goal, TargetCv.sectorOf(base, ENGINEER), plan, vocabulary);

        assertThat(built.change()).isFalse();
        String text = OfferCv.allText(built.tree());
        assertThat(text).contains("Java", "Spring Boot", "pour 3 agences").doesNotContain("Kubernetes", "5 agences");
        assertThat(built.tree().path("design").path("template").asString()).isEqualTo("technical");
        assertThat(built.view().path("gaps").toString()).contains("Kubernetes");
        assertThat(built.view().path("skills").toString()).contains("{\"name\":\"Kubernetes\",\"ok\":false}");

        JsonNode compare = TargetCv.compare(built.tree(), ENGINEER, goal.offerTitle(), offer, vocabulary);
        assertThat(compare.path("matched").toString()).contains("Java", "Spring Boot");
        assertThat(compare.path("missing").toString()).contains("Kubernetes");
        assertThat(compare.path("unmet").toString()).contains("3 ans d’expérience", "Kubernetes", "permis de conduire")
                .doesNotContain("Bac+5 ;", "Anglais");
        assertThat(compare.path("note").asString()).contains("jamais ajoutée");
    }

    @Test
    void inventedFactsAreFound() {
        String source = "Stagiaire développeur Java chez Vermeg. Travaillé en équipe de 4.";
        List<String> vocabulary = TargetCv.vocabulary(JSON.createObjectNode(), JSON.createObjectNode());
        assertThat(TargetCv.invented("Travaillé en équipe de 4 chez Vermeg.", source, vocabulary)).isEmpty();
        assertThat(TargetCv.invented("Stagiaire chez Sopra, en équipe.", source, vocabulary)).contains("Sopra");
        assertThat(TargetCv.invented("Travaillé en équipe de 6.", source, vocabulary)).contains("6");
        assertThat(TargetCv.invented("Une API pour 5 agences.", "Stage 2024 - 2025. Une API pour 3 agences.", vocabulary)).contains("5");
        assertThat(TargetCv.invented("Développeur Java et Python.", source, vocabulary)).contains("Python");
        assertThat(TargetCv.invented("Développeur Java certifié.", source, vocabulary)).contains("certification");
        assertThat(TargetCv.invented("Expérience du service en salle.", source, vocabulary)).contains("service en salle");
        assertThat(TargetCv.invented("Formé aux règles HACCP.", source, vocabulary)).contains("HACCP");
    }

    @Test
    void questionsAreNotAskedTwiceAndAnswersBecomeProposals() {
        List<TargetCv.Question> asked = List.of(
                new TargetCv.Question("served_customers", "Avez-vous déjà servi des clients ?", "", "entry"),
                new TargetCv.Question("customers_again", "Avez-vous déjà servi des clients ?", "", "entry"),
                new TargetCv.Question("driving", "Avez-vous le permis de conduire ?", "", "fact"));
        assertThat(TargetCv.fresh(asked, List.of("served_customers"), List.of("avez-vous déjà servi des clients ?")))
                .extracting(TargetCv.Question::key).containsExactly("driving");

        List<String> vocabulary = TargetCv.vocabulary(JSON.createObjectNode(), JSON.createObjectNode());
        assertThat(TargetCv.proposal(JSON.readTree("{\"entries\":[],\"skills\":[]}"), "Avez-vous déjà servi des clients ?", "Non.", vocabulary))
                .isNull();
        ObjectNode p = TargetCv.proposal(JSON.readTree("""
                {"entries": [{"kind": "job", "title": "Serveur", "org": "Café Zitouna", "dates": "été 2023", "text": "Service des clients"},
                             {"kind": "job", "title": "Barista", "org": "Starbucks", "dates": "2019"}],
                 "skills": [{"name": "Service client"}, {"name": "HACCP"}]}"""),
                "Avez-vous déjà servi des clients ?", "Oui, l’été 2023 au Café Zitouna à Sousse, j’ai servi les clients en terrasse.",
                vocabulary);
        assertThat(p.toString()).contains("Café Zitouna", "été 2023", "Service client").doesNotContain("Starbucks", "Barista", "HACCP");
        // The AI down: the answer is kept as the candidate's own words
        assertThat(TargetCv.proposal(null, "Q ?", "J’aide mon oncle à la boutique le samedi.", vocabulary).path("quote").asString())
                .contains("boutique");
    }

    @Test
    void theSectorOfAGoal() {
        assertThat(Sectors.guess("serveur dans un restaurant")).isEqualTo("hospitality");
        assertThat(Sectors.guess("Vendeuse en boutique")).isEqualTo("sales");
        assertThat(Sectors.guess("Développeur Java")).isEqualTo("tech");
        assertThat(Sectors.guess("astronaute")).isEqualTo("other");
    }

    // ---------------------------------------------------------------- helpers

    private static String bullet(JsonNode tree, String part) {
        for (JsonNode s : tree.path("sections")) {
            for (JsonNode i : s.path("items")) {
                for (JsonNode b : i.path("bullets")) {
                    if (CvTree.pick(b.get("text"), "fr").contains(part)) {
                        return b.path("id").asString();
                    }
                }
            }
        }
        throw new AssertionError("no bullet with " + part);
    }

    private static String visibleText(JsonNode tree) {
        ObjectNode copy = (ObjectNode) tree.deepCopy();
        JsonNode hidden = copy.path("hidden");
        for (JsonNode s : copy.path("sections")) {
            var items = (tools.jackson.databind.node.ArrayNode) s.path("items");
            for (int i = items.size() - 1; i >= 0; i--) {
                JsonNode item = items.get(i);
                if (hidden.path(item.path("id").asString()).asBoolean(false)) {
                    items.remove(i);
                    continue;
                }
                if (item.path("bullets").isArray()) {
                    var bullets = (tools.jackson.databind.node.ArrayNode) item.path("bullets");
                    for (int b = bullets.size() - 1; b >= 0; b--) {
                        if (hidden.path(bullets.get(b).path("id").asString()).asBoolean(false)) {
                            bullets.remove(b);
                        }
                    }
                }
            }
        }
        return OfferCv.allText(copy);
    }

    private static List<String> sectionTypes(JsonNode tree) {
        List<String> out = new java.util.ArrayList<>();
        tree.path("sections").forEach(s -> out.add(s.path("type").asString()));
        return out;
    }
}
