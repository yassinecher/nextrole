package tn.nextrole.career.apply;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The score of an application: measured on the CV and the letter, never on what the AI says of them. */
class QualityTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> SHOWN = List.of("Java", "Spring Boot", "Angular", "Docker");

    private static JsonNode cv(String title, String summary, int mainLines, int projectLines, String bullet) {
        StringBuilder jobs = new StringBuilder();
        for (int n = 0; n < mainLines; n++) {
            jobs.append(n == 0 ? "" : ",").append("{\"text\":\"").append(bullet).append("\"}");
        }
        StringBuilder projects = new StringBuilder();
        for (int n = 0; n < projectLines; n++) {
            projects.append(n == 0 ? "" : ",").append("{\"text\":\"Construit une boutique en **Angular**.\"}");
        }
        return JSON.readTree("""
                {"header":{"title":"%s"},"summary":"%s","sections":[
                 {"type":"jobs","items":[{"title":"Développeur","bullets":[%s]}]},
                 {"type":"projects","items":[{"name":"Boutique","bullets":[%s]}]},
                 {"type":"skills","items":[{"terms":["Java","Spring Boot","Angular","Docker"]}]}]}
                """.formatted(title, summary, jobs, projects));
    }

    private static String letter(int words, String company, String skills) {
        return "Madame, Monsieur,\n\n" + company + " cherche un développeur. " + skills + " " + "mot ".repeat(words / 3) + "\n\n"
                + "mot ".repeat(words / 3) + "\n\n" + "mot ".repeat(words / 3) + "\n\nJe suis disponible pour un entretien.\n\nCordialement\n\nYassine";
    }

    @Test
    void aCvMadeForTheJobAndAFittingLetterReachTheScore() {
        JsonNode cv = cv("Développeur Full Stack Java", "Développeur **Java** et **Spring Boot**, avec **Angular** et **Docker**.", 4, 2,
                "Développé une API **Java** **Spring Boot** déployée avec **Docker**.");
        Quality.Score q = Quality.of(cv, "fr", "Développeur Full Stack", "Tendanz", SHOWN, letter(240, "Tendanz", "Java, Spring Boot et Angular."),
                "Bonjour, " + "mot ".repeat(70), List.of());
        assertThat(q.cv()).isGreaterThanOrEqualTo(Quality.GOOD);
        assertThat(q.letter()).isGreaterThanOrEqualTo(Quality.GOOD);
        assertThat(q.good()).isTrue();
    }

    @Test
    void whatIsMissingIsSaidToTheAiAndLowersTheScore() {
        // A project longer than the experience, a skill the person has that the CV forgets, a title of another job
        JsonNode cv = cv("Data Analyst", "", 1, 3, "Développé une API **Java** avec **Spring Boot**.");
        List<String> shown = List.of("Java", "Spring Boot", "Angular", "Docker", "PostgreSQL");
        Quality.Score q = Quality.of(cv, "fr", "Développeur Full Stack", "Tendanz", shown, letter(500, "Une entreprise", "Java."), null,
                List.of("Kubernetes", "2027", "Tendanz", "capable"));
        assertThat(q.cv()).isLessThan(Quality.GOOD);
        assertThat(q.letter()).isLessThan(Quality.GOOD);
        assertThat(q.parts()).isEqualTo(Talk.Parts.BOTH);
        String ask = q.ask();
        assertThat(ask).contains("PostgreSQL").contains("titre du poste").contains("expérience principale").contains("au plus 320 mots")
                .contains("Nommez l’entreprise").contains("Kubernetes");
        assertThat(ask).as("a year, the company and a plain word are not claims").doesNotContain("2027").doesNotContain("capable");
    }

    @Test
    void aSkillThePersonDoesNotHaveNeverLowersTheScore() {
        JsonNode cv = cv("Développeur Full Stack", "Développeur **Java** et **Spring Boot**.", 3, 1, "Développé une API **Java** **Spring Boot**.");
        Quality.Score without = Quality.of(cv, "fr", "Développeur Full Stack", "Tendanz", List.of("Java", "Spring Boot"),
                letter(240, "Tendanz", "Java et Spring Boot."), null, List.of());
        assertThat(without.cv()).isGreaterThanOrEqualTo(Quality.GOOD);
        assertThat(Quality.unproven(List.of("CI/CD (dans le PFE)", "SOLID", "revues de code", "2027", "Tendanz Group"), "Tendanz Group"))
                .containsExactly("CI/CD", "SOLID");
    }

    @Test
    void aLevelClaimedInsteadOfShownIsAskedOut() {
        JsonNode cv = cv("Développeur Full Stack", "Développeur **Java** et **Spring Boot**.", 3, 1, "Développé une API **Java** **Spring Boot**.");
        Quality.Score q = Quality.of(cv, "fr", "Développeur Full Stack", "Tendanz", List.of("Java", "Spring Boot"),
                letter(240, "Tendanz", "Je maîtrise Java et Spring Boot."), null, List.of());
        assertThat(q.letter()).isLessThan(Quality.GOOD);
        assertThat(q.ask()).contains("Retirez « Je maîtrise »");
    }
}
