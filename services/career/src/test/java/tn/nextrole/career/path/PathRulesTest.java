package tn.nextrole.career.path;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.growth.Catalog;
import tn.nextrole.career.growth.Market;
import tn.nextrole.career.growth.Resources;
import tn.nextrole.career.search.MarketOffers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The rules of « Mes métiers », without a database or an AI: what the code decides by itself. */
class PathRulesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String FACTS = """
            Développeur Full Stack. Stage PFE chez Vermeg : API REST avec Spring Boot et PostgreSQL, front Angular, pipelines
            GitHub Actions, images Docker. Projet : plateforme de microservices avec RabbitMQ. Compétences : Java, Angular, JUnit.""";

    private static final Evidence ME = Evidence.of(FACTS, List.of());

    @Test
    void aSkillIsShownByItsNameItsOtherNamesOrAToolThatNeedsIt() {
        assertThat(ME.find("Java").by()).isEqualTo("Java");
        assertThat(ME.find("SQL").by()).isEqualTo("PostgreSQL");
        assertThat(ME.find("CI/CD").by()).isEqualTo("GitHub Actions");
        assertThat(ME.find("Tests unitaires").by()).isEqualTo("JUnit");
        assertThat(ME.find("Conteneurisation").by()).isEqualTo("Docker");
        assertThat(ME.find("TypeScript").by()).isEqualTo("Angular");
        assertThat(ME.shows("Kubernetes")).isFalse();
        assertThat(ME.shows("Python")).isFalse();
        assertThat(Evidence.of("Expert JavaScript", List.of()).shows("Java")).as("JavaScript is not Java").isFalse();
        assertThat(Evidence.of(FACTS, List.of("Kubernetes")).shows("K8s")).as("a finished step counts").isTrue();
        assertThat(Evidence.same("k8s", "Kubernetes")).isTrue();
        assertThat(Evidence.same("Java", "JavaScript")).isFalse();
    }

    @Test
    void theYearsComeFromTheDatesAndAnInternshipCountsForHalf() {
        YearMonth today = YearMonth.of(2026, 12);
        assertThat(Experience.months("02/2026 – 08/2026", "Développeur", today)).isEqualTo(7);
        assertThat(Experience.months("02/2026 – 08/2026", "Stagiaire PFE", today)).isEqualTo(3.5);
        assertThat(Experience.months("Depuis janvier 2025", "Développeur", today)).isEqualTo(24);
        assertThat(Experience.months("2021 - 2023", "Développeur", today)).isEqualTo(24);
        assertThat(Experience.months("", "Développeur", today)).isZero();
        JsonNode profile = JSON.readTree("""
                {"entries":[{"kind":"job","title":"Développeur","dates":"01/2024 - 12/2025"},{"kind":"project","title":"X","dates":"2010 - 2020"}]}""");
        assertThat(Experience.years(null, profile, today)).isEqualTo(2.0);
    }

    @Test
    void theReadinessIsComputedAndNeverHidesAJob() {
        List<Readiness.Need> java = List.of(new Readiness.Need("Java", true), new Readiness.Need("Spring Boot", true),
                new Readiness.Need("SQL", true), new Readiness.Need("REST", true), new Readiness.Need("Docker", false));
        Readiness.Result ready = Readiness.of(java, ME, 1, 1, Map.of("Java", 12));
        assertThat(ready.level()).isEqualTo(Readiness.Level.ready);
        assertThat(ready.score()).isEqualTo(100);
        assertThat(ready.needs().getFirst().offers()).isEqualTo(12);

        List<Readiness.Need> ml = List.of(new Readiness.Need("Python", true), new Readiness.Need("Machine Learning", true),
                new Readiness.Need("Statistiques", true), new Readiness.Need("Pandas", true), new Readiness.Need("SQL", false));
        Readiness.Result far = Readiness.of(ml, ME, 0.5, 1, Map.of());
        assertThat(far.level()).isEqualTo(Readiness.Level.long_term);
        assertThat(far.missing()).extracting(Readiness.Row::name).containsExactly("Python", "Machine Learning", "Statistiques", "Pandas");

        assertThat(Readiness.level(0.6, 0)).isEqualTo(Readiness.Level.minor);
        assertThat(Readiness.level(0.9, 1.2)).isEqualTo(Readiness.Level.minor);
        assertThat(Readiness.level(0.9, 2)).isEqualTo(Readiness.Level.prepare);
        assertThat(Readiness.level(0.4, 0)).isEqualTo(Readiness.Level.prepare);
        assertThat(Readiness.level(1, 4)).isEqualTo(Readiness.Level.long_term);
    }

    @Test
    void theAiJobsAreCheckedByTheCode() {
        JsonNode ai = JSON.readTree("""
                {"paths":[
                  {"title":"Développeur Back-end Java (H/F) Senior","why":"Vous avez fait des API REST avec Spring Boot et PostgreSQL.",
                   "keywords":["Java Developer","Stage Java","Développeur Java"],"years":1,"weeks":0,"next":["Architecte logiciel"],
                   "needs":[{"name":"Java","core":true},{"name":"Spring Boot","core":true},{"name":"SQL","core":true},{"name":"Kafka","core":false},{"name":"java","core":true}]},
                  {"title":"Ingénieur DevOps","why":"Vous avez géré 12 serveurs Kubernetes chez Google.","years":2,"weeks":90,
                   "needs":[{"name":"Docker","core":true},{"name":"Kubernetes","core":true},{"name":"CI/CD","core":true},{"name":"Terraform","core":true}]},
                  {"title":"Stagiaire PFE Java","why":"x","needs":[{"name":"Java","core":true},{"name":"SQL","core":true},{"name":"Git","core":true}]},
                  {"title":"Développeur back-end Java","why":"doublon","needs":[{"name":"Java","core":true},{"name":"SQL","core":true},{"name":"Git","core":true}]},
                  {"title":"Data Analyst","why":"sans besoin","needs":[{"name":"SQL","core":true}]}],
                 "questions":[{"key":"ml_project","question":"Avez-vous déjà entraîné un modèle ?","why":"Utile","kind":"skill"},
                              {"key":"x","question":"Pas une question","why":"","kind":"skill"}]}""");
        Analysis.Read read = Analysis.read(ai, FACTS, Facts.vocabulary(List.of()), ME, List.of(), null);

        assertThat(read.paths()).extracting(Analysis.Path::title).containsExactly("Développeur Back-end Java", "Ingénieur DevOps");
        Analysis.Path java = read.paths().getFirst();
        assertThat(java.why()).startsWith("Vous avez fait des API REST");
        assertThat(java.keywords()).containsExactly("Développeur Back-end Java", "Java Developer", "Développeur Java");
        assertThat(java.needs()).hasSize(4);
        Analysis.Path devops = read.paths().get(1);
        assertThat(devops.why()).as("a reason that invents a fact is written again").isEqualTo("Votre profil montre déjà : Docker, CI/CD.");
        assertThat(devops.weeks()).as("two missing skills: twelve weeks at most").isEqualTo(12);
        assertThat(read.questions()).hasSize(1);

        assertThat(Analysis.read(ai, FACTS, Facts.vocabulary(List.of()), ME, List.of("ingenieur-devops"), null).paths())
                .as("a job already in the list is not proposed again").hasSize(1);
    }

    @Test
    void titlesLoseTheLevelAndStudentOffersAreNotJobs() {
        assertThat(Analysis.title("Développeur React.js confirmé (H/F)")).isEqualTo("Développeur React.js");
        assertThat(Analysis.title("Stage de fin d'études Angular")).isNull();
        assertThat(Analysis.title("PFE - IA")).isNull();
        assertThat(Analysis.key("Développeur C# / .NET")).isEqualTo("developpeur-c-sharp-dotnet");
        assertThat(Analysis.titles("Développeur Full Stack, Développeur Java et Stage IA", "QA")).containsExactly("Développeur Full Stack",
                "Développeur Java");
    }

    @Test
    void theRoadmapOnlyHoldsWhatExists() {
        Catalog catalog = read("/growth/certifications.json", Catalog.class);
        Resources resources = read("/growth/resources.json", Resources.class);
        List<Readiness.Need> needs = List.of(new Readiness.Need("Docker", true), new Readiness.Need("Kubernetes", true),
                new Readiness.Need("Terraform", true), new Readiness.Need("Linux", true), new Readiness.Need("Python", false));
        Readiness.Result fit = Readiness.of(needs, ME, 0.5, 1, Map.of());
        List<Roadmap.Candidate> candidates = Roadmap.candidates(fit, catalog, List.of("nous cherchons un profil cka", "terraform"));
        assertThat(candidates).extracting(c -> c.entry().id()).contains("lf-kcna", "lf-cka", "hashicorp-terraform-associate");
        assertThat(candidates.getFirst().entry().id()).as("the one real offers ask for comes first").isEqualTo("lf-cka");

        JsonNode ai = JSON.readTree("""
                {"learn":[{"skill":"K8s","goal":"Déployer une application avec un Deployment et un Service.","weeks":4},
                          {"skill":"Cobol","goal":"Rien à voir ici du tout.","weeks":4}],
                 "certifications":[{"id":"lf-kcna","essential":true,"why":"Elle prouve les bases de Kubernetes pour ce métier."},
                                   {"id":"certif-inventee","essential":true,"why":"x"}],
                 "projects":[{"title":"Déployer une API sur Kubernetes","why":"Vous partez de vos API Spring Boot.","skills":["Docker","Kubernetes","Magie"],
                              "steps":["Écrire le Dockerfile de l'API","Créer un cluster local","Déployer avec un manifeste"],"result":"Un dépôt GitHub","weeks":3},
                             {"title":"Vous avez déjà construit un cluster","skills":["Docker"],"steps":["a","b","c"],"weeks":3}],
                 "questions":[{"key":"linux","question":"Avez-vous déjà administré un serveur Linux ?","why":"","kind":"skill"}]}""");
        Roadmap.Made made = Roadmap.read(ai, fit, candidates, resources, 2);
        List<Roadmap.Step> learn = made.steps().stream().filter(s -> s.stage() == Roadmap.LEARN).toList();
        assertThat(learn).extracting(Roadmap.Step::title).as("every missing skill, the indispensable first")
                .containsExactly("Kubernetes", "Terraform", "Linux", "Python");
        assertThat((List<?>) learn.getFirst().detail().get("resources")).first().isEqualTo("k8s-basics");
        assertThat(made.steps().stream().filter(s -> "certification".equals(s.kind()))).extracting(Roadmap.Step::ref)
                .containsExactly("lf-kcna");
        assertThat(made.steps().stream().filter(s -> "project".equals(s.kind()))).singleElement()
                .satisfies(p -> assertThat(p.detail().get("skills")).isEqualTo(List.of("Docker", "Kubernetes")));
        assertThat(made.steps()).extracting(Roadmap.Step::kind).contains("cv", "interview", "apply");
        assertThat(made.questions()).hasSize(1);

        Roadmap.Made silent = Roadmap.read(null, fit, candidates, resources, 2);
        assertThat(silent.steps().stream().filter(s -> "learn".equals(s.kind()))).hasSize(4);
        assertThat(silent.steps().stream().filter(s -> "project".equals(s.kind()))).isEmpty();
    }

    @Test
    void theInterviewKeepsOnlyUsableQuestionsAndShowsTheWeakPoints() {
        Readiness.Result fit = Readiness.of(List.of(new Readiness.Need("Java", true), new Readiness.Need("Kubernetes", true)), ME, 1, 1, Map.of());
        StringBuilder b = new StringBuilder("{\"questions\":[");
        for (int i = 0; i < 5; i++) {
            b.append("{\"kind\":\"technical\",\"skill\":\"Java\",\"question\":\"Question technique numéro ").append(i)
                    .append(" ?\",\"why\":\"w\",\"answer\":\"Une réponse assez longue pour être gardée par le code.\"},");
        }
        b.append("{\"kind\":\"behavioural\",\"skill\":\"\",\"question\":\"Parlez d'un conflit dans une équipe ?\",\"why\":\"w\",")
                .append("\"answer\":\"Chez Google en 2019, vous avez dirigé 40 personnes et tout résolu.\"},{\"kind\":\"poeme\",\"question\":\"x\"}]}");
        var interview = InterviewPrep.read(JSON.readTree(b.toString()), fit, FACTS, Facts.vocabulary(List.of()));
        assertThat(interview.path("questions")).hasSize(6);
        assertThat(interview.path("questions").get(5).path("answer").asString()).startsWith("Choisissez un vrai moment");
        assertThat(InterviewPrep.mark(interview, 0, "review")).isTrue();
        assertThat(InterviewPrep.mark(interview, 1, "known")).isTrue();
        assertThat(InterviewPrep.mark(interview, 9, "known")).isFalse();
        assertThat(InterviewPrep.weak(interview, fit)).containsExactly("Java", "Kubernetes");
        assertThat(InterviewPrep.count(interview, "known")).isEqualTo(1);
        assertThat(InterviewPrep.read(JSON.readTree("{\"questions\":[]}"), fit, FACTS, List.of())).isNull();
    }

    @Test
    void anOfferBelongsToAJobByTheWordsThatMakeIt() {
        assertThat(MarketOffers.names("Développeur Java (H/F)", List.of("Développeur Java / Spring Boot"))).isTrue();
        assertThat(MarketOffers.names("Développeur JavaScript", List.of("Développeur Java"))).isFalse();
        assertThat(MarketOffers.names("Développeur PHP Symfony", List.of("Développeur Java"))).isFalse();
        assertThat(MarketOffers.names("Full Stack Engineer – Remote", List.of("Développeur Full Stack"))).isTrue();
        assertThat(MarketOffers.names("Full Remote Java Dev", List.of("Développeur Full Stack"))).isFalse();
        assertThat(MarketOffers.names("Software Engineer", List.of("Ingénieur logiciel"))).isTrue();
        assertThat(MarketOffers.names("Ingénieur mécanique", List.of("Ingénieur logiciel"))).isFalse();
        assertThat(MarketOffers.names("Machine Learning Engineer", List.of("Ingénieur Machine Learning"))).isTrue();
    }

    @Test
    void withoutTheAiAJobComesFromTheOffersAndNeverFromAList() {
        Market.Needs none = Market.needs(List.of("Soudeur"), List.of());
        assertThat(Analysis.fromMarket("Soudeur", none, ME)).isNull();
    }

    private static <T> T read(String file, Class<T> type) {
        try {
            var c = type.getDeclaredConstructor();
            c.setAccessible(true);
            return c.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(file, e);
        }
    }
}
