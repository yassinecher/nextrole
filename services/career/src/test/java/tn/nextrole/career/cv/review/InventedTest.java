package tn.nextrole.career.cv.review;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The guard of the corrections: new words are fine, new facts are not. */
class InventedTest {

    private final Invented facts = Invented.of("""
            Stagiaire développeuse Java chez Vermeg, Tunis. 2024 – 2025.
            Développé une API REST avec Spring Boot et PostgreSQL. Tests JUnit. Réduit le temps de réponse de 30 %.
            Projet de fin d’études : application Angular. node.js en option. Anglais B2.""");

    @Test
    void rewordingWithTheSameFactsPasses() {
        assertThat(facts.unknown("Conçu et développé une API REST en Java avec Spring Boot et PostgreSQL.")).isEmpty();
        assertThat(facts.unknown("Réduit de 30 % le temps de réponse de l’API, testée avec JUnit.")).isEmpty();
        assertThat(facts.unknown("Développement d’APIs REST chez Vermeg (2024 – 2025).")).isEmpty();
        assertThat(facts.unknown("Application Angular, avec node.js ; anglais B2.")).isEmpty();
    }

    @Test
    void aNewNumberOrDateIsRefused() {
        assertThat(facts.unknown("Réduit le temps de réponse de 45 %.")).containsExactly("45");
        assertThat(facts.unknown("Stage chez Vermeg en 2023.")).containsExactly("2023");
        assertThat(facts.unknown("Stage chez Vermeg depuis mars.")).containsExactly("mars");
        assertThat(facts.unknown("Encadré 5 stagiaires.")).containsExactly("5");
    }

    @Test
    void aNewSkillEmployerOrPlaceIsRefused() {
        assertThat(facts.unknown("Déployé l’API avec docker.")).containsExactly("docker");
        assertThat(facts.unknown("Développé une API REST avec Kubernetes.")).containsExactly("Kubernetes");
        assertThat(facts.unknown("Stage chez Vermeg puis chez Orange.")).containsExactly("Orange");
        assertThat(facts.unknown("Projet en C++ et TypeScript.")).containsExactlyInAnyOrder("C++", "TypeScript");
        assertThat(facts.unknown("Certifiée AWS.")).containsExactly("AWS");
    }

    @Test
    void boldMarksHideNothing() {
        assertThat(facts.unknown("**Développeuse Java** avec **Spring Boot** et **PostgreSQL**.")).isEmpty();
        assertThat(facts.unknown("Développeuse **Java** et **Orange**.")).containsExactly("Orange");
        assertThat(facts.unknown("Développeuse **Java**, **3 ans** d’API REST.")).containsExactly("3");
    }

    @Test
    void aCapitalAtTheStartOfASentenceIsNotAName() {
        assertThat(facts.unknown("Développé une API. Testé avec JUnit.")).isEmpty();
        assertThat(facts.unknown("• Conçu une API REST")).isEmpty();
    }
}
