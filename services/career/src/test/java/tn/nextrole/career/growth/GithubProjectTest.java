package tn.nextrole.career.growth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** A repository as proof: what a file of the code shows, never what its README only announces. */
class GithubProjectTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String README = """
            # Gestion de stock

            Une application Spring Boot pour suivre le stock d'un magasin.

            ## Fonctionnalités
            - Connexion par rôle
            - [ ] Export comptable automatique

            ## Roadmap
            - Application mobile pour les vendeurs
            - Paiement en ligne avec Stripe

            ## Installer
            docker compose up
            """;
    private static final List<String> FILES = List.of("README.md", "pom.xml", "src/main/java/app/SecurityConfig.java", "src/main/java/app/StockController.java",
            "src/test/java/app/StockTest.java", "docker-compose.yml", ".env", "docs/architecture.md", "docs/secrets/cle.pem");

    private static GithubRead.Snapshot snapshot() {
        return new GithubRead.Snapshot(7, "lina-dev", "gestion-stock", "https://github.com/lina-dev/gestion-stock", "Suivi du stock", List.of(), Map.of("Java", 900L),
                List.of("Java", "Spring Boot", "Docker"), "", "", "2024-02-01T00:00:00Z", "2025-01-10T00:00:00Z", "2024-02-01T10:00:00Z", "2025-01-10T10:00:00Z",
                0, false, "main", false, FILES, README);
    }

    @Test
    void theAddressOfARepositoryHoweverItIsTyped() {
        assertThat(GithubProject.address("https://github.com/lina-dev/gestion-stock.git")).containsExactly("lina-dev", "gestion-stock");
        assertThat(GithubProject.address("Voici : github.com/lina-dev/gestion-stock/tree/main/src, voilà")).containsExactly("lina-dev", "gestion-stock");
        assertThat(GithubProject.address("Le dépôt est https://github.com/lina-dev/gestion-stock.")).containsExactly("lina-dev", "gestion-stock");
        assertThat(GithubProject.address("https://github.com/lina-dev")).isNull();
        assertThat(GithubProject.address("https://gitlab.com/lina-dev/gestion-stock")).isNull();
        assertThat(GithubProject.address(null)).isNull();
    }

    @Test
    void whatIsDoneAndWhatIsPromised() {
        String[] parts = GithubProject.split(README);
        assertThat(parts[0]).contains("Connexion par rôle", "docker compose up").doesNotContain("Stripe", "Export comptable");
        assertThat(parts[1]).contains("Stripe", "Application mobile", "Export comptable");
        assertThat(GithubProject.prompt(snapshot(), List.of("DB_PASSWORD=s3cr3t-value"))).contains("PRÉVU D'APRÈS LE README", "SecurityConfig.java")
                .doesNotContain("s3cr3t-value", ".env", "cle.pem");
        assertThat(GithubProject.extraFiles(FILES)).containsExactlyInAnyOrder("docker-compose.yml", "docs/architecture.md");
    }

    @Test
    void onlyAFileOfTheCodeProves() {
        GithubProject.Proof p = GithubProject.read(JSON.readTree("""
                {"title":"Gestion de stock d'un magasin","summary":"Une application Spring Boot pour suivre le stock d'un magasin.","architecture":"Une API Spring Boot et Docker.",
                 "features":[{"text":"Connexion par rôle","file":"src/main/java/app/SecurityConfig.java"},{"text":"Suivi du stock","file":"StockController.java"},
                   {"text":"Tableau des ventes","file":"README.md"},{"text":"Alertes de stock","file":"src/main/java/app/AlertService.java"},
                   {"text":"Paiement en ligne avec Stripe","file":"src/main/java/app/StockController.java"}],
                 "planned":[],"bullets":[{"text":"Développé une API Spring Boot pour le stock","file":"src/main/java/app/StockController.java"},
                   {"text":"Servi 500 magasins","file":"src/main/java/app/StockController.java"},{"text":"Déployé sur Kubernetes","file":"docker-compose.yml"}]}"""),
                snapshot(), List.of(), true, 1, 100, false, GithubRead.checks(snapshot(), LocalDate.of(2025, 2, 1)), null);
        assertThat(p.features().stream().map(GithubProject.Proved::text)).containsExactly("Connexion par rôle", "Suivi du stock");
        assertThat(p.features().get(1).file()).as("its real path").isEqualTo("src/main/java/app/StockController.java");
        assertThat(p.planned()).anyMatch(x -> x.contains("Stripe")).contains("Tableau des ventes", "Alertes de stock");
        assertThat(p.bullets().stream().map(GithubProject.Proved::text)).containsExactly("Développé une API Spring Boot pour le stock");
        assertThat(p.practices()).contains("Des tests", "Conteneurs Docker");
        assertThat(p.technologies()).containsExactly("Java", "Spring Boot", "Docker");

        // The AI silent: the repository's own words
        GithubProject.Proof alone = GithubProject.read(null, snapshot(), List.of(), true, 1, null, false, List.of(), "L'analyse reviendra plus tard.");
        assertThat(alone.title()).isEqualTo("Gestion stock");
        assertThat(alone.features()).isEmpty();
        assertThat(alone.planned()).isNotEmpty();
        assertThat(alone.note()).isNotBlank();
    }
}
