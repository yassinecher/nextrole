package tn.nextrole.career.apply;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.path.Evidence;
import tn.nextrole.career.path.PathService;
import tn.nextrole.career.search.CompanyReader;

/** A spontaneous application needs a real match between what a company does and what the CV shows. */
class SpontaneousTest {

    private static final Evidence CV = Evidence.of("Développé une plateforme avec Java, Spring Boot, Angular, PostgreSQL et Docker", List.of());
    private static final List<PathService.Wanted> JOBS = List.of(
            new PathService.Wanted(null, "Développeur Full Stack", List.of("Software Engineer", "Ingénieur Full Stack"), List.of("Java", "Spring Boot", "Angular", "Docker")),
            new PathService.Wanted(null, "Ingénieur DevOps", List.of("DevOps"), List.of("Docker", "Kubernetes", "Terraform")));

    @Test
    void theJobThatFitsTheCompanyIsChosen() {
        Spontaneous.Aim aim = Spontaneous.choose(JOBS, List.of("Java", "Spring Boot", "Angular", "Azure"), List.of("Ingénieur Full Stack"), CV);
        assertThat(aim.title()).isEqualTo("Développeur Full Stack");
        assertThat(aim.role()).isEqualTo("Ingénieur Full Stack");
        assertThat(aim.shown()).containsExactly("Java", "Spring Boot", "Angular");
        assertThat(Spontaneous.why(aim)).contains("Ingénieur Full Stack", "Java, Spring Boot, Angular").doesNotContain("Azure");
    }

    @Test
    void nothingInCommonMeansNoMail() {
        assertThat(Spontaneous.choose(JOBS, List.of("Excel", "SAP"), List.of("Comptable"), CV)).isNull();
        assertThat(Spontaneous.choose(JOBS, List.of(), List.of(), CV)).isNull();
        assertThat(Spontaneous.choose(JOBS, List.of("Java"), List.of(), CV)).as("one word in common is not a match").isNull();
        assertThat(Spontaneous.choose(List.of(), List.of("Java", "Spring Boot"), List.of(), CV)).isNull();
    }

    @Test
    void theTextSaysItIsSpontaneousAndWhatTheCompanySays() {
        CompanyReader.Profile p = new CompanyReader.Profile("Services informatiques", "RED TIC développe des logiciels.", List.of("Java"), List.of("Ingénieur Full Stack"),
                List.of("https://redtic.test"), OffsetDateTime.now());
        assertThat(Spontaneous.technologies(p, List.of("java", "Docker"))).containsExactly("Java", "Docker");
        assertThat(Spontaneous.technologies(p, List.of("Docker", "Qualité", "Angular"))).as("a software company").containsExactly("Java", "Docker", "Angular");
        assertThat(Spontaneous.text("Développeur Full Stack", "RED TIC", "https://redtic.test", p, List.of("Java", "Docker")))
                .startsWith("Candidature spontanée").contains("RED TIC développe des logiciels.", "Java, Docker", "Métier visé : Développeur Full Stack");
        assertThat(Spontaneous.jobs(JOBS, List.of("développeur full stack", "Chef de projet", " ")).stream().map(PathService.Wanted::title))
                .containsExactly("Développeur Full Stack", "Ingénieur DevOps", "Chef de projet");
    }
}
