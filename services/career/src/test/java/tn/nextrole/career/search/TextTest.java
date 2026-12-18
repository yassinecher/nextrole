package tn.nextrole.career.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The title filter of the search: a whole target phrase must not be needed (bug seen on staging 2026-11-25). */
class TextTest {

    private static final List<String> FULL_STACK = List.of("Ingénieur Logiciel Full-Stack pfe");
    private static final List<String> NETWORK = List.of("Technicien supérieur en opérations réseau");

    @Test
    void aTitleFitsOnItsJobWords() {
        assertThat(Text.relevant("Développeur Full Stack (H/F)", FULL_STACK)).isTrue();
        assertThat(Text.relevant("Fullstack Developer", FULL_STACK)).isTrue();
        assertThat(Text.relevant("Ingénieur logiciel embarqué", FULL_STACK)).isTrue();
        assertThat(Text.relevant("Technicien réseau et télécom", NETWORK)).isTrue();
    }

    @Test
    void levelWordsAloneDoNotFit() {
        assertThat(Text.relevant("Ingénieur commercial", FULL_STACK)).isFalse();
        assertThat(Text.relevant("Stage PFE marketing digital", FULL_STACK)).isFalse();
        assertThat(Text.relevant("Technicien supérieur en comptabilité", NETWORK)).isFalse();
        assertThat(Text.relevant("Comptable", FULL_STACK)).isFalse();
    }

    @Test
    void frenchAndEnglishNamesMeet() {
        assertThat(Text.relevant("Software Engineer", List.of("Ingénieur logiciel"))).isTrue();
        assertThat(Text.relevant("Sales representative", List.of("Commercial terrain"))).isTrue();
        assertThat(Text.relevant("Backend Developer", List.of("Développeur back end"))).isTrue();
        assertThat(Text.relevant("Network administrator", List.of("Technicien réseau"))).isTrue();
        assertThat(Text.relevant("Sales manager", List.of("Développeur web"))).isFalse();
    }

    @Test
    void searchWords() {
        assertThat(Text.queryWords("  Développeur  ANGULAR, Sfax ")).containsExactly("developpeur", "angular", "sfax");
        assertThat(Text.queryWords("C++ node.js")).containsExactly("c++", "node.js");
        String text = Text.words("Développeur Full Stack Angular / Node.js à Sfax. JavaScript requis.");
        assertThat(Text.hasAll(text, Text.queryWords("angular sfax"))).isTrue();
        assertThat(Text.hasAll(text, Text.queryWords("develop"))).as("the start of a long word").isTrue();
        assertThat(Text.hasAll(text, Text.queryWords("java"))).as("short words: whole words only").isFalse();
        assertThat(Text.hasAll(text, Text.queryWords("node.js"))).isTrue();
        assertThat(Text.hasAll(text, Text.queryWords("angular tunis"))).isFalse();
    }

    @Test
    void noKeywordMeansEverything() {
        assertThat(Text.relevant("Comptable", List.of())).isTrue();
    }

    /** « Pour votre profil » (2026-12-16): a role of one generic word says no job, so a plant manager is not « for you ». */
    @Test
    void aGenericWordSaysNoJob() {
        assertThat(Text.specific("Engineer")).isFalse();
        assertThat(Text.specific("Developer")).isFalse();
        assertThat(Text.specific("Data Engineer")).isTrue();
        assertThat(Text.specific("SRE")).isTrue();
        List<String> roles = Text.specificRoles(List.of("Engineer", "Developer", "Technical Consultant", "Java Backend Engineer", "Data Engineer",
                "Architecte Logiciel / Technical"));
        assertThat(Text.precise("Plant Manager (Int’l automotive company)", roles)).isFalse();
        assertThat(Text.precise("Trading Consultant", roles)).isFalse();
        assertThat(Text.precise("Process Engineer", roles)).isFalse();
        assertThat(Text.precise("Data Engineer", roles)).isTrue();
        assertThat(Text.precise("Magasinier Technique", roles)).as("« Technical » alone").isFalse();
        assertThat(Text.precise("Architecte logiciel senior", roles)).isTrue();
        assertThat(Text.specific("Ingénieur logiciel")).isTrue();
        assertThat(Text.specific("Technical")).isFalse();
    }
}
