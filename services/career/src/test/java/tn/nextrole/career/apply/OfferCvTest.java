package tn.nextrole.career.apply;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.cv.CvTree;
import tn.nextrole.career.path.Experience;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The CV for one offer is written for the job (the user's rule, 2026-12-15): sold, never bought, and nothing invented. */
class OfferCvTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode CV = JSON.readTree("""
            {"header":{"name":"Amira Ben Salah","title":"Développeuse Full Stack"},
             "summary":"Développeuse full stack, 8 ans de projets pour des clients.",
             "sections":[
              {"id":"jobs","type":"jobs","title":"Expérience","items":[
                {"id":"job-free","title":"Développeuse Full-Stack Freelance","where":"Freelance","date":"2019 – aujourd’hui",
                 "bullets":[{"id":"b1","text":"Développement avec React, Angular et Node.js pour divers clients."}]}]},
              {"id":"projects","type":"projects","title":"Projets","items":[
                {"id":"p-shop","name":"GamingGear – E-commerce PC","terms":["Next.js","PostgreSQL"],
                 "bullets":[{"id":"b2","text":"Développé une boutique avec configurateur PC, commandes et factures, avec Next.js et PostgreSQL."}]},
                {"id":"p-bat","name":"Batigo – Gestion de chantiers","terms":["Spring Boot","Angular"],
                 "bullets":[{"id":"b3","text":"Conçu une solution BTP (tâches, incidents, prédiction budget, rapports PDF) avec Spring Boot et Angular."}]}]},
              {"id":"skills","type":"skills","title":"Compétences","items":[{"id":"s1","label":"Technique","terms":["Angular","React","Spring Boot","Node.js"]}]}]}""");
    private static final String FACTS = "- Batigo · Gestion de chantiers : prédiction budget avec un modèle en Python\n  Outils : Python, FastAPI, Spring Boot\n"
            + "Compétences : Python, FastAPI, Docker";
    private static final OfferCv.Offer AI_JOB = new OfferCv.Offer("Ingénieur IA (H/F) - CDI", "Alpha", "Tunis",
            "Nous recrutons un ingénieur IA : Machine Learning, Python, FastAPI, Docker. 3 ans d’expérience.");
    private static final List<String> ASKED = List.of("Machine Learning", "Python", "FastAPI", "Docker");
    private static final List<String> WORDS = Facts.vocabulary(List.of("Angular", "React", "Spring Boot", "Node.js", "Next.js", "PostgreSQL", "Python",
            "FastAPI", "Docker", "Machine Learning", "TensorFlow"));
    private static final Experience.Total FREELANCER = new Experience.Total(8, 0, 8, 0, 0);
    private static final Experience.Total FOR_THIS_JOB = FREELANCER.forOffer(Experience.asked(AI_JOB.title(), AI_JOB.text()));

    @Test
    void everythingSpeaksAboutTheJobWithTheFactsOfTheProfile() {
        JsonNode ai = JSON.readTree("""
                {"title":"Ingénieur IA","summary":"Développeuse full stack qui a conçu une **prédiction budget** en **Python** avec **FastAPI**. Je souhaite apprendre le deep learning.",
                 "inferred":[{"skill":"Machine Learning","because":"prédiction budget avec un modèle en Python"},
                             {"skill":"Kubernetes","because":"prédiction budget"},{"skill":"Docker","because":"conteneurs partout"}],
                 "items":[{"id":"p-bat","bullets":["Conçu une **prédiction budget** des chantiers (**Machine Learning**) avec un modèle en **Python**.",
                                                   "Développé les services avec Spring Boot et **FastAPI**."]},
                          {"id":"p-shop","bullets":["Développé un module de recommandation avec TensorFlow."]},
                          {"id":"job-free","bullets":["Développé des modèles de **Machine Learning** (prédiction, classification) en **Python** avec **FastAPI**.",
                                                      "Développé des applications **Angular** et **React** pour des clients."]}]}""");
        OfferCv.Plan plan = OfferCv.build(CV, "fr", AI_JOB, ASKED, ai, WORDS, FACTS, FOR_THIS_JOB);
        JsonNode tree = plan.tree();
        String view = plan.view().toString();

        assertThat(CvTree.pick(tree.path("header").get("title"), "fr")).isEqualTo("Ingénieur IA");
        assertThat(CvTree.pick(tree.get("summary"), "fr")).as("a seller's words only")
                .isEqualTo("Développeuse full stack qui a conçu une prédiction budget en **Python** avec **FastAPI**.");
        JsonNode batigo = tree.path("sections").get(1).path("items").findValue("bullets");
        assertThat(OfferCv.allText(tree)).contains("Conçu une prédiction budget des chantiers (Machine Learning) avec un modèle en Python.",
                "Développé les services avec Spring Boot et FastAPI.");
        assertThat(batigo).isNotNull();
        assertThat(OfferCv.allText(tree)).as("TensorFlow is in no fact: the shop keeps its own line")
                .contains("Développé une boutique avec configurateur PC").doesNotContain("TensorFlow");
        // The freelance work: the line with tools of another project goes, the line of its own tools stays; only asked skills in bold
        assertThat(OfferCv.allText(tree)).contains("Développé des applications Angular et React pour des clients.").doesNotContain("classification");
        assertThat(tree.toString()).contains("Développé des applications Angular et React pour des clients.");
        assertThat(plan.view().path("notes").toString()).contains("elles sont retirées");
        assertThat(view).contains("Tiré de vos projets", "Machine Learning (« prédiction budget avec un modèle en Python »)")
                .doesNotContain("Kubernetes", "conteneurs");
        // Every skill asked and shown: among the skills, first, and in bold in the lines
        JsonNode terms = tree.path("sections").get(2).path("items").get(0).path("terms");
        assertThat(terms.get(0).asString()).isEqualTo("Machine Learning");
        assertThat(terms.toString()).contains("Python", "FastAPI", "Docker");
        assertThat(view).contains("Ajouté à vos compétences").contains("Compétences demandées mises en avant, en gras");
        assertThat(plan.view().path("gaps")).isEmpty();
    }

    @Test
    void noYearOfFreelanceForAJobThatIsNotAFreelanceMission() {
        JsonNode ai = JSON.readTree("""
                {"summary":"Développeuse full stack avec 8 ans d’expérience en **Python**.",
                 "items":[{"id":"job-free","bullets":["Livré pendant 8 ans des applications React et Angular pour des clients."]}]}""");
        OfferCv.Plan plan = OfferCv.build(CV, "fr", AI_JOB, ASKED, ai, WORDS, FACTS, FOR_THIS_JOB);
        assertThat(CvTree.pick(plan.tree().get("summary"), "fr")).startsWith("Développeuse full stack, 8 ans de projets");
        assertThat(OfferCv.allText(plan.tree())).contains("Développement avec React, Angular et Node.js pour divers clients.");
        // The same for a freelance mission: these years count
        OfferCv.Offer mission = new OfferCv.Offer("Développeur Python Freelance", "Alpha", "", "Mission freelance : Python, FastAPI. 5 ans d’expérience.");
        OfferCv.Plan freelance = OfferCv.build(CV, "fr", mission, List.of("Python"), ai, WORDS, FACTS,
                FREELANCER.forOffer(Experience.asked(mission.title(), mission.text())));
        assertThat(CvTree.pick(freelance.tree().get("summary"), "fr")).isEqualTo("Développeuse full stack avec 8 ans d’expérience en **Python**.");
    }

    @Test
    void withoutTheAiTheTitleIsTheJobAndTheAskedSkillsAreInBold() {
        OfferCv.Plan plan = OfferCv.build(CV, "fr", new OfferCv.Offer("Développeur Angular / Spring Boot (H/F) - Tunis", "Beta", "", "Angular et Spring Boot."),
                List.of("Angular", "Spring Boot"), null, WORDS, FACTS, FOR_THIS_JOB);
        assertThat(CvTree.pick(plan.tree().path("header").get("title"), "fr")).isEqualTo("Développeur Angular / Spring Boot");
        assertThat(OfferCv.allText(plan.tree())).contains("Conçu une solution BTP");
        assertThat(plan.tree().toString()).contains("avec **Spring Boot** et **Angular**.");
    }

    @Test
    void theJobTitleAndTheBold() {
        assertThat(OfferCv.jobTitle("Ingénieur IA (H/F) - CDI")).isEqualTo("Ingénieur IA");
        assertThat(OfferCv.jobTitle("Développeur .NET F/H")).isEqualTo("Développeur .NET");
        assertThat(OfferCv.jobTitle("Senior Full Stack Engineer – Remote")).isEqualTo("Senior Full Stack Engineer");
        assertThat(OfferCv.bold("Avec Spring Boot 3 et Java 21, en Java.", List.of("Java", "Spring Boot"))).isEqualTo("Avec **Spring Boot** 3 et **Java** 21, en Java.");
        assertThat(OfferCv.bold("Écrit en **JavaScript** et **Java 21**.", List.of("Java", "JavaScript"))).isEqualTo("Écrit en **JavaScript** et **Java 21**.");
        assertThat(OfferCv.bold("API .NET et C#.", List.of(".NET", "C#"))).isEqualTo("API **.NET** et **C#**.");
        assertThat(OfferCv.selling("Je conçois des API. Je cherche un poste stable. I am looking for growth.")).isEqualTo("Je conçois des API.");
        OfferCv.Offer job = new OfferCv.Offer("Ingénieur IA", "Alpha", "", "Entraîner des modèles de classification et de prédiction.");
        assertThat(OfferCv.fromTheOffer("Développé des modèles de classification et une prédiction budget en Python.", job, "prédiction budget, Python"))
                .containsExactly("classification");
        assertThat(OfferCv.fromTheOffer("Entraîné une prédiction budget.", job, "prédiction budget")).isEmpty();
        // A level is claimed, not shown: the sentence goes
        JsonNode ai = JSON.readTree("""
                {"summary":"Développeuse full stack : Angular et Spring Boot sur Batigo. Elle maîtrise aussi Python et Docker. Il a fait des API."}""");
        assertThat(CvTree.pick(OfferCv.build(CV, "fr", AI_JOB, ASKED, ai, WORDS, FACTS, FOR_THIS_JOB).tree().get("summary"), "fr"))
                .isEqualTo("Développeuse full stack : Angular et Spring Boot sur Batigo.");
    }

    @Test
    void aLetterTellsEachToolWithTheWorkThatUsedIt() {
        String letter = "Votre poste demande Python et Docker. Sur le projet Batigo, j'ai entraîné un modèle en Python (scikit-learn) avec FastAPI "
                + "et Docker. Sur Batigo, la prédiction budget est appelée depuis Angular via Spring Boot. Le site e-commerce GamingGear tourne en "
                + "Next.js avec docker-compose, c'est-à-dire en conteneurs. En freelance, j'ai livré des applications React et Angular en back-end "
                + "et front-end, du déploiement Docker à la production.";
        List<String> found = OfferCv.unstated(letter, CV, FACTS, OfferCv.allText(CV) + "\n" + FACTS, AI_JOB, WORDS);
        assertThat(found).containsExactlyInAnyOrder("scikit-learn", "docker-compose", "Docker (Batigo – Gestion de chantiers)",
                "Docker (GamingGear – E-commerce PC)", "Docker (Développeuse Full-Stack Freelance)");
        // A fact of Batigo told with the shop
        assertThat(OfferCv.unstated("Sur GamingGear, j'ai conçu la prédiction budget en Next.js.", CV, FACTS, OfferCv.allText(CV) + "\n" + FACTS, AI_JOB, WORDS))
                .containsExactly("prédiction (GamingGear – E-commerce PC)", "budget (GamingGear – E-commerce PC)");
        // The offer's tasks told as done, a level claimed: not facts; the same words about the job are
        assertThat(OfferCv.unstated("Votre poste demande la classification. J'ai entraîné des modèles de classification. Je maîtrise Python.",
                CV, FACTS, OfferCv.allText(CV) + "\n" + FACTS, new OfferCv.Offer("IA", "A", "", "Classification de documents en Python."), WORDS))
                .containsExactly("classification", "maîtrise");
    }

    @Test
    void aBudgetPredictionIsMachineLearningWhateverTheAiSays() {
        OfferCv.Plan plan = OfferCv.build(CV, "fr", AI_JOB, ASKED, JSON.readTree("""
                {"items":[{"id":"p-bat","bullets":["Intégré une prédiction budget (Machine Learning) dans Batigo avec Spring Boot."]}]}"""),
                WORDS, FACTS, FOR_THIS_JOB);
        assertThat(plan.view().toString()).contains("Machine Learning (« prédiction »)");
        // A technique no fact of Batigo says: the line goes
        assertThat(OfferCv.techniques("Implémenté la prédiction budget (régression).", "Batigo : prédiction budget")).containsExactly("régression");
        assertThat(OfferCv.allText(plan.tree())).contains("Intégré une prédiction budget (Machine Learning) dans Batigo avec Spring Boot.");
        // In a letter: a tool of no project is not told as work; a sentence about two projects names only their tools
        String source = OfferCv.allText(CV) + "\n" + FACTS;
        assertThat(OfferCv.unstated("J'ai entraîné le modèle avec TensorFlow.", CV, FACTS, source, AI_JOB, WORDS)).containsExactly("TensorFlow (aucun projet)");
        assertThat(OfferCv.unstated("Sur Batigo et GamingGear, j'ai utilisé Docker et Next.js.", CV, FACTS, source, AI_JOB, WORDS))
                .containsExactly("Docker (GamingGear – E-commerce PC / Batigo – Gestion de chantiers)");
    }

    /** MEDIANET (2026-12-15): an agent that calls tools through OpenRouter, a RAG, a language model are generative AI; a chart is not. */
    @Test
    void anAgentOrARagReadInTheCodeIsGenerativeAi() {
        assertThat(OfferCv.shownBy("LLM", "Code lu sur GitHub : Un assistant IA qui exécute des outils avec OpenRouter")).isTrue();
        assertThat(OfferCv.shownBy("IA générative", "Recherche dans les documents par l'IA (RAG)")).isTrue();
        assertThat(OfferCv.shownBy("GenAI", "Agent IA d’administration du site")).isTrue();
        assertThat(OfferCv.shownBy("LLM", "Notation des pitchs par un modèle de langage")).isTrue();
        assertThat(OfferCv.shownBy("LLM", "Tableau de bord des candidatures avec graphiques")).isFalse();
        assertThat(OfferCv.shownBy("LLM", "Un drag and drop des fichiers")).isFalse();
    }

    @Test
    void theTwoAnswersMakeOnePlan() {
        JsonNode plan = ApplicationService.merged(List.of(JSON.readTree("{\"title\":\"A\",\"inferred\":[{\"skill\":\"X\"}]}"),
                JSON.readTree("{\"items\":[],\"inferred\":[{\"skill\":\"Y\"}],\"title\":\"B\"}")));
        assertThat(plan.path("title").asString()).isEqualTo("A");
        assertThat(plan.path("inferred")).hasSize(2);
        assertThat(plan.has("items")).isTrue();
        assertThat(ApplicationService.merged(List.of())).isNull();
    }

    /** The user, 2026-12-16: the CV of an offer talked more about a project than about the main internship. */
    @Test
    void theExperiencesWeighMoreThanTheProjects() {
        JsonNode cv = JSON.readTree("""
                {"header":{"name":"Lina"},"sections":[
                  {"id":"jobs","type":"jobs","title":"Expérience","items":[
                    {"id":"job-pfe","title":"Développeuse Full-Stack – PFE","where":"MEDIANET","date":"2025",
                     "bullets":[{"id":"b1","text":"Conçu une plateforme en microservices avec Spring Boot et Angular."},
                                {"id":"b2","text":"Développé un assistant IA qui appelle les outils de la plateforme."},
                                {"id":"b3","text":"Déployé les services avec Docker et GitHub Actions."},
                                {"id":"b4","text":"Écrit les tests JUnit des services."}]}]},
                  {"id":"projects","type":"projects","title":"Projets","items":[
                    {"id":"p-shop","name":"GamingGear","terms":["Next.js"],
                     "bullets":[{"id":"b5","text":"Développé une boutique avec Next.js et PostgreSQL."}]}]}]}""");
        JsonNode ai = JSON.readTree("""
                {"items":[{"id":"p-shop","bullets":["Développé une boutique avec Next.js.","Conçu le configurateur PC avec PostgreSQL.",
                   "Développé les commandes.","Développé les factures."]},
                 {"id":"job-pfe","bullets":["Conçu une plateforme en microservices avec Spring Boot et Angular pour un incubateur."]}]}""");
        OfferCv.Plan plan = OfferCv.build(cv, "fr", AI_JOB, List.of("Spring Boot", "Docker"), ai, WORDS, "", FOR_THIS_JOB);
        JsonNode jobs = plan.tree().path("sections").get(0).path("items").get(0).path("bullets");
        JsonNode shop = plan.tree().path("sections").get(1).path("items").get(0).path("bullets");
        assertThat(shop).hasSize(OfferCv.MAX_PROJECT_LINES);
        assertThat(jobs).as(jobs.toString()).hasSize(3);
        assertThat(jobs.toString()).contains("pour un incubateur", "assistant IA", "Docker").doesNotContain("Conçu une plateforme en microservices avec Spring Boot et Angular.\"");

        List<String> lines = new java.util.ArrayList<>(List.of("Conçu une plateforme en microservices avec Spring Boot"));
        OfferCv.topUp(lines, List.of("Conçu une plateforme en microservices Spring Boot.", "Écrit les tests."));
        assertThat(lines).containsExactly("Conçu une plateforme en microservices avec Spring Boot", "Écrit les tests.");
    }

    @Test
    void aCvForAnOfferFitsOnOnePageTheMainExperienceKeepsItsLines() {
        StringBuilder jobs = new StringBuilder();
        for (int j = 0; j < 4; j++) {
            jobs.append(j == 0 ? "" : ",").append("{\"id\":\"j").append(j).append("\",\"title\":\"Développeur Java ").append(j)
                    .append("\",\"where\":\"Société ").append(j).append(" · Tunis\",\"date\":\"202").append(j).append("\",\"bullets\":[");
            for (int b = 0; b < 7; b++) {
                jobs.append(b == 0 ? "" : ",").append("{\"id\":\"j").append(j).append("b").append(b).append("\",\"text\":\"Développé une API Java Spring Boot ")
                        .append("pour la gestion des commandes, avec des tests JUnit, une base PostgreSQL et un déploiement Docker sur Azure, module ").append(b).append("\"}");
            }
            jobs.append("],\"terms\":[\"Java\",\"Spring Boot\"]}");
        }
        StringBuilder projects = new StringBuilder();
        for (int p = 0; p < 6; p++) {
            projects.append(p == 0 ? "" : ",").append("{\"id\":\"p").append(p).append("\",\"name\":\"Projet ").append(p).append("\",\"bullets\":[");
            for (int b = 0; b < 4; b++) {
                projects.append(b == 0 ? "" : ",").append("{\"id\":\"p").append(p).append("b").append(b).append("\",\"text\":\"Construit une application Angular ")
                        .append("et Spring Boot pour suivre les ventes, avec des graphiques et des exports PDF, partie ").append(b).append("\"}");
            }
            projects.append("]}");
        }
        JsonNode cv = tools.jackson.databind.json.JsonMapper.builder().build().readTree("""
                {"header":{"name":"Sarra Mansour","title":"Développeuse Java"},"summary":"Développeuse Java et Spring Boot.","sections":[
                 {"id":"experience","type":"jobs","title":"Expériences","items":[%s]},
                 {"id":"projects","type":"projects","title":"Projets","items":[%s]},
                 {"id":"skills","type":"skills","title":"Compétences","items":[{"id":"s1","label":"Back","terms":["Java","Spring Boot","Angular"]}]}]}
                """.formatted(jobs, projects));
        assertThat(tn.nextrole.career.pdf.CvPdf.of(cv, "fr").pages()).as("too long on purpose").isGreaterThan(1);

        OfferCv.Plan plan = OfferCv.build(cv, "fr", new OfferCv.Offer("Développeur Java", "Alpha", "Tunis", "Java, Spring Boot, Angular."),
                List.of("Java", "Spring Boot", "Angular"), null, List.of("Java", "Spring Boot", "Angular"));
        assertThat(tn.nextrole.career.pdf.CvPdf.of(plan.tree(), "fr").pages()).isEqualTo(1);
        JsonNode hidden = plan.tree().path("hidden");
        long mainLines = plan.tree().path("sections").get(0).path("items").get(0).path("bullets").valueStream()
                .filter(b -> !hidden.path(b.path("id").asString("")).asBoolean(false)).count();
        assertThat(mainLines).as("the main experience keeps three lines at least").isGreaterThanOrEqualTo(3);
        assertThat(plan.view().path("notes").toString()).contains("Pour tenir sur une page");
    }
    @Test
    void aPinnedLineIsInEveryCvForAnOffer() {
        JsonNode cv = JSON.readTree("""
                {"header":{"name":"Lina"},"sections":[
                  {"id":"jobs","type":"jobs","title":"Expérience","items":[
                    {"id":"job-pfe","title":"Développeuse Full-Stack – PFE","where":"MEDIANET","date":"2025",
                     "terms":["Spring Boot","Angular","RabbitMQ","Docker"],
                     "bullets":[{"id":"b1","text":"Conçu une plateforme en microservices avec Spring Boot et Angular."},
                                {"id":"b2","text":"Développé un assistant IA qui appelle les outils de la plateforme."},
                                {"id":"b3","text":"Déployé les services avec Docker et GitHub Actions."},
                                {"id":"b4","keep":true,"text":"Mis en place une architecture événementielle avec **RabbitMQ** entre les microservices."}]}]}]}""");
        assertThat(CvTree.clean(cv).toString()).as("the pin is kept on the main CV").contains("\"keep\":true");
        // The AI wrote four lines for the job and forgot RabbitMQ
        JsonNode ai = JSON.readTree("""
                {"items":[{"id":"job-pfe","bullets":["Conçu une plateforme en microservices avec **Spring Boot** et Angular.",
                   "Développé un assistant IA pour la plateforme.","Déployé les services avec **Docker**.","Développé les écrans Angular."]}],
                 "hide":["b4"]}""");
        OfferCv.Plan plan = OfferCv.build(cv, "fr", AI_JOB, List.of("Spring Boot", "Docker"), ai, WORDS, "", FOR_THIS_JOB);
        JsonNode jobs = plan.tree().path("sections").get(0).path("items").get(0).path("bullets");
        assertThat(jobs).as(jobs.toString()).hasSize(OfferCv.MAX_EXPERIENCE_LINES);
        assertThat(jobs.toString()).contains("RabbitMQ", "\"keep\":true").doesNotContain("Développé les écrans Angular");

        // Told again by the AI with its tool: the AI's line is the kept one, nothing is added
        JsonNode told = JSON.readTree("""
                {"items":[{"id":"job-pfe","bullets":["Conçu une plateforme en microservices avec **Spring Boot**.",
                   "Mis en place une architecture événementielle avec RabbitMQ entre les microservices Spring Boot."]}]}""");
        JsonNode again = OfferCv.build(cv, "fr", AI_JOB, List.of("Spring Boot"), told, WORDS, "", FOR_THIS_JOB).tree()
                .path("sections").get(0).path("items").get(0).path("bullets");
        assertThat(again.toString().split("RabbitMQ", -1)).as(again.toString()).hasSize(2);

        // A CV made for an offer before the pin gets the line without the AI
        JsonNode before = JSON.readTree("""
                {"header":{"name":"Lina"},"hidden":{},"sections":[
                  {"id":"jobs","type":"jobs","title":"Expérience","items":[
                    {"id":"job-pfe","title":"Développeuse Full-Stack – PFE","where":"MEDIANET","date":"2025",
                     "bullets":[{"id":"o1","text":{"fr":"Conçu une plateforme en microservices avec Spring Boot."}},
                                {"id":"o2","text":{"fr":"Développé un pipeline de Machine Learning en Python avec FastAPI."}},
                                {"id":"o3","text":{"fr":"Implémenté 270 endpoints REST avec des permissions."}},
                                {"id":"o4","text":{"fr":"Déployé les services avec Docker."}}]}]}]}""");
        JsonNode after = OfferCv.withPinned(before, cv, "fr", AI_JOB.text());
        assertThat(after).isNotNull();
        assertThat(after.toString()).as(after.toString()).contains("RabbitMQ", "Machine Learning en Python", "Docker")
                .doesNotContain("270 endpoints");
        JsonNode lines = after.path("sections").get(0).path("items").get(0).path("bullets");
        assertThat(lines.get(lines.size() - 1).toString()).as("the line the offer asks least goes last").contains("Docker");
        assertThat(OfferCv.withPinned(after, cv, "fr", AI_JOB.text())).as("once is enough").isNull();
    }
}
