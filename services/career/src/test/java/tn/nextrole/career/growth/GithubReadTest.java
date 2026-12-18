package tn.nextrole.career.growth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

/** What the code reads in a repository: nothing it does not show. */
class GithubReadTest {

    private static GithubRead.Snapshot snapshot(String description, String readme, List<String> files) {
        return new GithubRead.Snapshot(1, "lina-dev", "gestion-stock", "https://github.com/lina-dev/gestion-stock", description,
                List.of(), Map.of("Java", 900L), List.of("Java", "Spring Boot"), "", "", "2024-02-01T00:00:00Z",
                "2025-01-10T00:00:00Z", "2024-02-01T10:00:00Z", "2025-01-10T10:00:00Z", 0, false, "main", false, files, readme);
    }

    @Test
    void technologiesComeFromLanguagesDependenciesAndFiles() {
        assertThat(GithubRead.technologies(Map.of("Java", 900L, "TypeScript", 300L, "Makefile", 200L, "CSS", 5L),
                List.of("<artifactId>spring-boot-starter-web</artifactId>", "{\"dependencies\":{\"@angular/core\":\"22\"}}"),
                List.of("Dockerfile", ".github/workflows/ci.yml")))
                .containsExactly("Java", "TypeScript", "Spring Boot", "Angular", "Docker", "GitHub Actions");
        assertThat(GithubRead.dependencyFiles(List.of("web/package.json", "pom.xml", "a/b/pom.xml", "a/b/c/pom.xml", "node_modules/package.json",
                "web/node_modules/x/package.json")))
                .as("a monorepo's modules, two folders down at most").containsExactly("pom.xml", "web/package.json", "a/b/pom.xml");
        List<String> medianet = new java.util.ArrayList<>();
        for (String m : List.of("admin-ai-service", "api-gateway", "auth-service", "candidature-service", "eureka-server", "notification-service",
                "programme-service")) {
            medianet.add("backend/" + m + "/pom.xml");
        }
        medianet.addAll(List.of("backend/pitch-media-service/requirements.txt", "frontend/nextjs-backoffice/package.json",
                "frontend/nextjs-frontoffice/package.json"));
        assertThat(GithubRead.dependencyFiles(medianet)).as("eight Java services do not hide the front-ends").hasSize(8)
                .contains("backend/pitch-media-service/requirements.txt", "frontend/nextjs-backoffice/package.json", "frontend/nextjs-frontoffice/package.json");
        // MEDIANET: a small Python service beside a big TypeScript and Java code
        assertThat(GithubRead.technologies(Map.of("TypeScript", 9000L, "Java", 5000L, "Python", 200L), List.of(),
                List.of("backend/pitch-media-service/requirements.txt"))).contains("Python");
    }

    @Test
    void theProposalSaysOnlyWhatTheRepositorySays() {
        GithubRead.Proposal p = GithubRead.proposal(snapshot("", "# Gestion\n\n![ci](x.png)\n\nUne application pour suivre le stock d'un magasin.",
                List.of()));
        assertThat(p.title()).isEqualTo("gestion-stock");
        assertThat(p.text()).isEqualTo("Une application pour suivre le stock d'un magasin.");
        assertThat(p.dates()).isEqualTo("2024 – 2025");
        assertThat(p.tools()).containsExactly("Java", "Spring Boot");
    }

    @Test
    void checksSeeTestsCiAndReadme() {
        var bare = GithubRead.checks(snapshot("", "", List.of("src/Main.java")), LocalDate.of(2026, 12, 3));
        assertThat(bare).hasSize(9).noneMatch(GithubRead.Check::ok);
        var good = GithubRead.checks(snapshot("Stock", "## Installer\n\n`mvn spring-boot:run`",
                List.of("src/test/java/StockTest.java", ".github/workflows/ci.yml", "Dockerfile", "LICENSE")), LocalDate.of(2025, 2, 1));
        assertThat(good.stream().filter(GithubRead.Check::ok).map(GithubRead.Check::id))
                .containsExactly("install", "tests", "ci", "docker", "license", "activity");
    }

    @Test
    void secretsAndEmailsNeverReachTheAi() {
        assertThat(GithubRead.scrub("Contact lina@example.com, API_KEY=abc123 et ghp_abcdefghijklmnopqrstuvwxyz0123"))
                .doesNotContain("lina@", "abc123", "ghp_");
        assertThat(GithubRead.filesForAi(List.of("src/Main.java", ".env", "config/.env.prod", "key.pem", "node_modules/a.js")))
                .containsExactly("src/Main.java");
        assertThat(GithubRead.invented("Utilisé par 500 clients avec Kubernetes", "Java et Spring Boot")).contains("500", "Kubernetes");
        assertThat(GithubRead.invented("Une API en Java", "Java et Spring Boot")).isEmpty();
    }

    @Test
    void githubLimitsAreObeyed() {
        HttpHeaders h = new HttpHeaders();
        assertThat(GithubClient.waitUntil(h, 403)).as("a blocked repository, not the limit").isNull();
        h.set("x-ratelimit-remaining", "0");
        h.set("x-ratelimit-reset", "1900000000");
        assertThat(GithubClient.waitUntil(h, 403)).isEqualTo(Instant.ofEpochSecond(1900000001));
        h.set("retry-after", "120");
        assertThat(GithubClient.waitUntil(h, 429)).isBetween(Instant.now().plusSeconds(110), Instant.now().plusSeconds(121));
        assertThat(GithubClient.lastPage("<https://api.github.com/x?page=2>; rel=\"next\", <https://api.github.com/x?page=9>; rel=\"last\""))
                .isEqualTo("https://api.github.com/x?page=9");
    }
}
