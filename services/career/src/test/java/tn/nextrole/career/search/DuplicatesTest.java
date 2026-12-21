package tn.nextrole.career.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The same offer on several sites becomes one card: title, company and city written the same way. */
class DuplicatesTest {

    private record Offer(String id, String title, String company, String location, String text) {
    }

    private static List<List<String>> groups(Offer... offers) {
        return Duplicates.group(List.of(offers), o -> new Duplicates.Copy<>(o, o.title(), o.company(), o.location(), o.text()))
                .stream().map(g -> g.stream().map(Offer::id).toList()).toList();
    }

    @Test
    void titlesCompaniesAndCitiesAreWrittenTheSameWay() {
        assertThat(Duplicates.title("Développeur Full Stack (H/F) - URGENT")).isEqualTo("developpeur full stack");
        assertThat(Duplicates.title("Développeuse Full-Stack F/H")).isEqualTo("developpeur full stack");
        assertThat(Duplicates.title("Ingénieure DevOps (m/w/d)")).isEqualTo("ingenieur devops");
        assertThat(Duplicates.company("Vermeg SA")).isEqualTo(Duplicates.company("VERMEG"));
        assertThat(Duplicates.city("Lac 2, Tunis, Tunisie")).isEqualTo("tunis");
        assertThat(Duplicates.city("La Marsa")).isEqualTo("tunis");
        assertThat(Duplicates.city("Tunisie")).isEmpty();
        assertThat(Duplicates.city("Sfax")).isEqualTo("sfax");
        // Diagnosis of 2026-12-21: two offers lost for a person who wants Tunis
        assertThat(Duplicates.city("Mégrine, Ben Arous")).isEqualTo("tunis");
        assertThat(Duplicates.city("Radès")).isEqualTo("tunis");
        assertThat(Duplicates.city("El Mourouj")).isEqualTo("tunis");
        assertThat(Duplicates.city("Charguia 2")).isEqualTo("tunis");
        assertThat(Duplicates.city("Sousse")).isEqualTo("sousse");
    }

    @Test
    void theSameOfferOnTwoSitesIsOneCardLedByTheLongestText() {
        List<List<String>> g = groups(
                new Offer("linkedin", "Développeuse Full Stack", "VERMEG", "Tunis", "court"),
                new Offer("keejob", "Développeur Full Stack (H/F)", "Vermeg SA", "Tunis, Tunisie", "un texte bien plus long"),
                new Offer("sfax", "Développeur Full Stack", "Vermeg", "Sfax", "autre ville"),
                new Offer("nocity", "Développeur Full Stack", "Vermeg", "", "sans ville"),
                new Offer("other", "Développeur Full Stack", "Sofrecom", "Tunis", "autre entreprise"));
        assertThat(g).containsExactly(List.of("keejob", "nocity", "linkedin"), List.of("sfax"), List.of("other"));
    }

    @Test
    void anOfferWithNoCompanyIsNeverMerged() {
        assertThat(groups(new Offer("a", "Comptable", "", "Tunis", "x"), new Offer("b", "Comptable", "", "Tunis", "y")))
                .containsExactly(List.of("a"), List.of("b"));
    }
}
