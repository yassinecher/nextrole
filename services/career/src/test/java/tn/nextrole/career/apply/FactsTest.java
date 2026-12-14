package tn.nextrole.career.apply;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Which skills a text names: an ordinary sentence names none. */
class FactsTest {

    private static final List<String> WORDS = Facts.vocabulary(List.of("Prise de parole"));
    private static final String CV = "Développeuse. API de paiement en Spring Boot, tests JUnit, 2 ans chez Vermeg.";

    @Test
    void anOrdinarySentenceAsksForNoSkill() {
        assertThat(Facts.termsIn("C’est un poste à pourvoir. C'est-à-dire : envoyez votre C.V. au service R&D.", WORDS)).isEmpty();
        assertThat(Facts.termsIn("You will go further with us, on the go.", WORDS)).isEmpty();
        assertThat(Facts.offer("Développeur", "C’est à Tunis. Let's go!").named()).isEmpty();
        assertThat(Facts.termsIn("Écrivez à recrutement@exemple.test ou sur https://exemple.test/java", WORDS)).isEmpty();
    }

    @Test
    void theSkillsStayFound() {
        assertThat(Facts.termsIn("Langages : C, C++, C# et Java/Go.", WORDS)).containsExactlyInAnyOrder("C", "C++", "C#", "Java", "Go");
        assertThat(Facts.termsIn("java, go, sql", WORDS)).containsExactlyInAnyOrder("Java", "Go", "SQL");
        assertThat(Facts.termsIn("Programmation en C.", WORDS)).containsExactly("C");
        assertThat(Facts.termsIn("JavaScript et Spring Boot", WORDS)).containsExactlyInAnyOrder("JavaScript", "Spring Boot");
    }

    @Test
    void aLetterIsCheckedOnWhatItClaims() {
        assertThat(Facts.unknownIn("C’est ainsi que j’ai soigné la qualité du code et le recrutement de l’équipe.", CV, WORDS, "")).isEmpty();
        assertThat(Facts.unknownIn("I wrote the notes they needed to go on without me.", CV, WORDS, "")).isEmpty();
        assertThat(Facts.unknownIn("J’ai développé une API en Spring Boot avec des tests JUnit.", CV, WORDS, "")).isEmpty();
        assertThat(Facts.unknownIn("Je maîtrise Excel, Kubernetes et Node.js depuis 8 ans.", CV, WORDS, ""))
                .containsExactlyInAnyOrder("Excel", "Kubernetes", "Node.js", "8");
        assertThat(Facts.unknownIn("I built RESTful APIs.", "Trois API REST en production", WORDS, "")).as("a plural, and another way to write REST").isEmpty();
        assertThat(Facts.unknownIn("J’ai fait une API REST.", "Built RESTful APIs", WORDS, "")).isEmpty();
        assertThat(Facts.unknownIn("J’ai livré des PDFs.", CV, WORDS, "")).containsExactly("PDF");
        assertThat(Facts.unknownIn("Je parle anglais.", CV, WORDS, "")).containsExactly("Anglais");
        assertThat(Facts.unknownIn("Le poste de développeuse Kotlin chez Vermeg.", CV, WORDS, "Développeuse Kotlin")).isEmpty();
    }

    @Test
    void aWayOfWorkingIsAFactToo() {
        assertThat(Facts.unknownIn("I collaborated on code reviews with the team.", CV, WORDS, "")).containsExactly("revues de code");
        assertThat(Facts.unknownIn("I collaborated on code reviews with the team.", CV + " Revues de code chaque semaine.", WORDS, "")).isEmpty();
        assertThat(Facts.unknownIn("J’ai encadré deux stagiaires.", CV, WORDS, "")).containsExactly("encadrement d’une équipe");
        assertThat(Facts.unknownIn("I led a small team.", CV, WORDS, "")).containsExactly("encadrement d’une équipe");
        assertThat(Facts.unknownIn("J’étais encadrée par une équipe de deux développeurs, dans une équipe soudée.".replace("deux", "grands"), CV, WORDS, "")).isEmpty();
    }
}
