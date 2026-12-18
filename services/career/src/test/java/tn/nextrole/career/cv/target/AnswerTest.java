package tn.nextrole.career.cv.target;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.growth.GithubProject;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** An answer becomes a project of the CV with the person's words only, and what is missing is asked back. */
class AnswerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String QUESTION = "Avez-vous développé des applications avec Next.js ?";
    private static final String SAID = "I developed a complete platform using Next.js, Spring Boot, PostgreSQL and Docker. It includes authentication, dashboards, "
            + "role-based permissions and deployment.";
    private static final List<JsonNode> PROFILE = List.of(JSON.readTree("{\"id\":\"e1\",\"kind\":\"job\",\"title\":\"Développeur\",\"org\":\"Vermeg\",\"type\":\"employment\"}"));
    private static final List<String> WORDS = Facts.vocabulary(List.of());

    private static JsonNode project() {
        return JSON.readTree("""
                {"text":"J'ai développé une plateforme complète avec Next.js, Spring Boot, PostgreSQL et Docker.",
                 "ask":"Quel était votre rôle dans l'architecture de la plateforme ?",
                 "entries":[{"into":"","kind":"project","type":"","title":"Plateforme web avec Next.js et Spring Boot","org":"","dates":"","text":"Une plateforme complète.",
                   "bullets":["Développé l'interface avec Next.js","Développé le côté serveur avec Spring Boot et PostgreSQL","Conçu l'API GraphQL","Déployé la plateforme avec Docker","Migré 40 services vers Kubernetes"],
                   "tools":["Next.js","Spring Boot","PostgreSQL","Docker","Kubernetes"]}],
                 "skills":[{"name":"Next.js","evidence":"plateforme"},{"name":"Docker","evidence":"déploiement"}],"languages":[]}""");
    }

    @Test
    void aProjectIsFoundWithoutAnythingMore() {
        Answer.Read r = Answer.read(project(), QUESTION, SAID, List.of(), PROFILE, WORDS);
        assertThat(r.improved()).startsWith("J'ai développé une plateforme complète");
        JsonNode e = r.adds().path("entries").get(0);
        assertThat(e.path("kind").asString()).as("a project is never a job").isEqualTo("project");
        assertThat(e.path("bullets").toString()).contains("Next.js", "Spring Boot", "Docker").doesNotContain("Kubernetes", "40", "GraphQL");
        assertThat(e.path("title").asString()).isEqualTo("Plateforme web avec Next.js et Spring Boot");
        assertThat(e.path("tools").toString()).contains("PostgreSQL").doesNotContain("Kubernetes");
        assertThat(e.path("type").asString("")).as("nobody has said for whom").isEmpty();

        // The setting first, then the repository, then the AI's own question; three at most
        List<Answer.Turn> thread = new ArrayList<>();
        Answer.Turn type = Answer.next(r.adds(), thread, r.ask(), null, PROFILE);
        assertThat(type.kind()).isEqualTo("type");
        assertThat(type.choices().stream().map(Answer.Choice::value)).contains("client", "personal", "academic", "into:e1");
        thread.add(type.said("client"));
        ObjectNode adds = Answer.settle(r.adds(), thread, null, PROFILE);
        assertThat(adds.path("entries").get(0).path("type").asString()).isEqualTo("client");
        assertThat(adds.path("entries").get(0).path("typeSure").asBoolean()).isTrue();
        Answer.Turn repo = Answer.next(adds, thread, r.ask(), null, PROFILE);
        assertThat(repo.kind()).isEqualTo("repo");
        thread.add(repo.skip());
        Answer.Turn detail = Answer.next(adds, thread, r.ask(), null, PROFILE);
        assertThat(detail.question()).contains("votre rôle");
        thread.add(detail.said("J'ai tout conçu seul."));
        assertThat(Answer.next(adds, thread, "Et encore une autre question ?", null, PROFILE)).isNull();
        assertThat(Answer.said(SAID, thread)).contains("tout conçu seul").doesNotContain("client");
    }

    @Test
    void moreAboutAKnownJobGoesIntoIt() {
        ObjectNode adds = Answer.read(project(), QUESTION, SAID, List.of(), PROFILE, WORDS).adds();
        Answer.type(adds, "into:e1", PROFILE);
        JsonNode e = adds.path("entries").get(0);
        assertThat(e.path("into").asString()).isEqualTo("e1");
        assertThat(e.path("title").asString()).isEqualTo("Développeur");
        assertThat(e.has("type")).as("the job keeps its own").isFalse();
    }

    /** The answer does not say the title of the profile's line again: the project was lost (seen online 2026-12-14). */
    @Test
    void theAiMayPutItIntoAKnownJobByItself() {
        JsonNode read = JSON.readTree("""
                {"text":"J'ai développé une application de gestion de commandes pour un client avec .NET 8, Entity Framework et SQL Server.","ask":"",
                 "entries":[{"into":"E1","kind":"job","type":"","title":"","org":"","dates":"","text":"Application de gestion de commandes pour un client.",
                   "bullets":["Conçu le schéma de la base SQL Server","Géré les migrations avec Entity Framework"],"tools":[".NET 8","Entity Framework","SQL Server"]}],
                 "skills":[],"languages":[]}""");
        JsonNode adds = Answer.read(read, "Dans quel projet avez-vous utilisé SQL Server (schéma, migrations) ?",
                "Oui, j’ai développé une application de gestion de commandes pour un client en freelance, avec .NET 8, Entity Framework et SQL Server. "
                        + "J’ai fait le schéma et les migrations.", List.of(), PROFILE, WORDS).adds();
        JsonNode e = adds.path("entries").get(0);
        assertThat(e.path("into").asString()).isEqualTo("e1");
        assertThat(e.path("bullets")).hasSize(2);
        assertThat(adds.path("skills").toString()).as("its tools are skills too").contains("Entity Framework", "SQL Server");
    }

    /** One word too many costs this word, not the title; a longer tool's name goes back to what was said. */
    @Test
    void aWordTooManyDoesNotCostTheLine() {
        JsonNode read = JSON.readTree("""
                {"text":"","ask":"","entries":[{"into":"","kind":"project","type":"client","title":"Application web de gestion de commandes","org":"","dates":"",
                   "text":"Application web de gestion de commandes pour un client.","bullets":["Géré les migrations avec Entity Framework","Développé une API GraphQL web"],
                   "tools":[".NET 8","Entity Framework Core","SQL Server","Azure DevOps"]}],"skills":[],"languages":[]}""");
        JsonNode e = Answer.read(read, "Dans quel projet avez-vous utilisé SQL Server ?", "J’ai développé une application de gestion de commandes pour un client "
                + "avec .NET 8, Entity Framework et SQL Server. J’ai fait les migrations.", List.of(), List.of(), WORDS).adds().path("entries").get(0);
        assertThat(e.path("title").asString()).isEqualTo("Application de gestion de commandes");
        assertThat(e.path("text").asString()).isEqualTo("Application de gestion de commandes pour un client.");
        assertThat(e.path("bullets")).hasSize(1);
        assertThat(e.path("tools").toString()).isEqualTo("[\".NET 8\",\"Entity Framework\",\"SQL Server\"]");
    }

    /** The examples of the question are not the person's work, and their project has the name they gave it (seen online 2026-12-14). */
    @Test
    void theWordsOfTheQuestionAreNotTheAnswer() {
        JsonNode read = JSON.readTree("""
                {"text":"J'ai conçu le schéma et géré les migrations. J'ai aussi optimisé les requêtes.","ask":"",
                 "entries":[{"into":"","kind":"project","type":"client","title":"Application ASP.NET Core de commandes","org":"","dates":"","text":"",
                   "bullets":["Conçu le schéma de la base SQL Server","Écrit et optimisé les requêtes d'accès aux données"],"tools":[".NET 8","SQL Server"]}],
                 "skills":[],"languages":[]}""");
        Answer.Read r = Answer.read(read, "Dans quel projet avez-vous utilisé SQL Server (schéma, requêtes, migrations, performances) ?",
                "Oui, j’ai développé une application de gestion de commandes pour un client en freelance, avec .NET 8. J’ai fait le schéma et les migrations.",
                List.of(), List.of(), WORDS);
        JsonNode e = r.adds().path("entries").get(0);
        assertThat(e.path("title").asString()).isEqualTo("Application de gestion de commandes");
        assertThat(e.path("bullets").toString()).contains("schéma").doesNotContain("requêtes");
        assertThat(r.improved()).isEqualTo("J'ai conçu le schéma et géré les migrations.");

        // A yes to a closed question says all of it
        read = JSON.readTree("""
                {"text":"J'ai conçu des API REST pour une clinique.","ask":"","entries":[{"into":"","kind":"project","type":"client","title":"","org":"","dates":"","text":"",
                   "bullets":["Conçu des API REST pour une clinique"],"tools":["REST"]}],"skills":[],"languages":[]}""");
        assertThat(Answer.read(read, "Avez-vous conçu des API REST ?", "Oui, pour une clinique.", List.of(), List.of(), WORDS).adds().path("entries").get(0).path("bullets")).hasSize(1);
    }

    @Test
    void inAnEmploymentTheCompanyIsAskedAndNeverItsCode() {
        ObjectNode adds = Answer.read(project(), QUESTION, SAID, List.of(), List.of(), WORDS).adds();
        List<Answer.Turn> thread = new ArrayList<>();
        thread.add(Answer.next(adds, thread, "", null, List.of()).said("employment"));
        adds = Answer.settle(adds, thread, null, List.of());
        assertThat(adds.path("entries").get(0).path("kind").asString()).isEqualTo("job");
        Answer.Turn company = Answer.next(adds, thread, "", null, List.of());
        assertThat(company.kind()).isEqualTo("company");
        thread.add(company.skip());
        assertThat(Answer.next(adds, thread, "", null, List.of())).as("an employer's repository is not asked for").isNull();
    }

    @Test
    void aNoAddsNothing() {
        JsonNode nothing = JSON.readTree("{\"text\":\"\",\"entries\":[],\"skills\":[],\"languages\":[],\"ask\":\"\"}");
        Answer.Read r = Answer.read(nothing, QUESTION, "Non, jamais.", List.of(), List.of(), WORDS);
        assertThat(r.improved()).isNull();
        assertThat(r.adds() == null || r.adds().path("entries").isEmpty()).isTrue();
        assertThat(Answer.no("Non")).isTrue();
        assertThat(Answer.no("non, pas encore")).isTrue();
        assertThat(Answer.no("Non seulement Docker, mais aussi tout le déploiement avec Kubernetes sur Azure")).isFalse();
    }

    @Test
    void aRepositoryProvesAProjectButNotAnotherPersonsWork() {
        ObjectNode adds = Answer.read(project(), QUESTION, SAID, List.of(), List.of(), WORDS).adds();
        GithubProject.Proof alone = proof(true, 1);
        ObjectNode with = Answer.withRepo(adds.deepCopy(), alone, false);
        assertThat(with.path("entries").get(0).path("repo").asString()).isEqualTo(alone.url());
        assertThat(with.path("entries").get(0).path("bullets").toString()).contains("Sécurisé les accès avec Keycloak");
        assertThat(with.path("skills").toString()).contains("Keycloak");

        GithubProject.Proof team = proof(false, 4);
        ObjectNode together = Answer.withRepo(adds.deepCopy(), team, false);
        assertThat(together.path("entries").get(0).path("bullets").toString()).as("the work of four people").doesNotContain("Keycloak");
        assertThat(together.path("entries").get(0).path("text").asString()).contains("4 contributeurs");
        assertThat(together.path("skills").toString()).doesNotContain("Keycloak");
        assertThat(together.path("entries").get(0).path("tools").toString()).as("tools of others are not theirs").doesNotContain("Keycloak");
        assertThat(Answer.another(SAID, team)).isFalse();
        assertThat(Answer.another("Une application avec .NET 8 et SQL Server", team)).as("a Java repository for a .NET project").isTrue();
        assertThat(Answer.another("Une base PostgreSQL avec Docker", team)).as("no language was named").isFalse();
        Answer.Turn part = Answer.next(together, List.of(new Answer.Turn("type", "?", List.of(), "personal", false)), "", team, List.of());
        together.path("entries").forEach(e -> ((ObjectNode) e).put("typeSure", true));
        part = part == null || !"part".equals(part.kind()) ? Answer.next(together, List.of(), "", team, List.of()) : part;
        assertThat(part.kind()).isEqualTo("part");
        assertThat(part.question()).contains("4 contributeurs").endsWith("?");
    }

    @Test
    void thePersonHasTheLastWord() {
        ObjectNode adds = Answer.read(project(), QUESTION, SAID, List.of(), List.of(), WORDS).adds();
        ObjectNode edited = Answer.edited(adds, null, List.of("Docker"), JSON.readTree("""
                {"title":"Plateforme de gestion","org":"Clinique El Amen","type":"client","dates":"2024","bullets":["Développé toute la plateforme"]}"""));
        JsonNode e = edited.path("entries").get(0);
        assertThat(e.path("title").asString()).isEqualTo("Plateforme de gestion");
        assertThat(e.path("type").asString()).isEqualTo("client");
        assertThat(e.path("bullets")).hasSize(1);
        assertThat(edited.path("skills")).hasSize(1);
    }

    private static GithubProject.Proof proof(boolean mine, int contributors) {
        return new GithubProject.Proof(1, "lina-dev", "plateforme", "https://github.com/lina-dev/plateforme", mine, contributors, mine ? 100 : 20, false,
                "Plateforme de gestion", "Une plateforme de gestion.", "", List.of("Java", "Spring Boot", "Keycloak"), List.of(), List.of(), List.of(),
                List.of(new GithubProject.Proved("Sécurisé les accès avec Keycloak", "src/Security.java")), "2024", null);
    }
}
