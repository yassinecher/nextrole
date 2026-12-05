package tn.nextrole.career.growth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.search.MarketOffers;

/** The market's figures come from the offers only; the gaps are what the CV and profile do not name. */
class MarketTest {

    @Test
    void countsEachSkillOncePerOffer() {
        List<MarketOffers.Offer> offers = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            String text = "Spring Boot et Angular. " + (i < 9 ? "Docker, Docker et encore Docker. " : "") + (i < 3 ? "Kubernetes." : "");
            offers.add(offer("Développeur Java " + i, text));
        }
        Market.Needs needs = Market.needs(List.of("Développeur Java"), offers);
        assertThat(needs.offers()).isEqualTo(12);
        assertThat(needs.enough()).isTrue();
        assertThat(count(needs, "Spring Boot")).isEqualTo(12);
        assertThat(count(needs, "Docker")).as("named 3 times, counted once per offer").isEqualTo(9);
        assertThat(count(needs, "Kubernetes")).isEqualTo(3);
        assertThat(needs.skills().stream().map(Market.SkillCount::skill)).as("« Spring » is inside « Spring Boot »")
                .doesNotContain("Spring");
        assertThat(needs.skills().get(0).offers()).isGreaterThanOrEqualTo(needs.skills().get(1).offers());
        Market.SkillCount docker = needs.skills().stream().filter(s -> s.skill().equals("Docker")).findFirst().orElseThrow();
        assertThat(docker.percent()).isEqualTo(75);
        assertThat(docker.examples()).hasSize(3);
        assertThat(needs.note()).contains("12 offres", "60 derniers jours");
    }

    @Test
    void tooFewOffersOrNoneSaySo() {
        Market.Needs few = Market.needs(List.of("Développeur Java"), List.of(offer("Développeur Java", "Docker")));
        assertThat(few.enough()).isFalse();
        assertThat(few.note()).contains("Seulement 1 offre", "trop peu");
        Market.Needs none = Market.needs(List.of("Développeur Java"), List.of());
        assertThat(none.skills()).isEmpty();
        assertThat(none.note()).contains("Aucune offre");
        assertThat(Market.needs(List.of(), List.of()).note()).contains("poste visé");
    }

    @Test
    void gapsAreTheAskedSkillsTheBackgroundDoesNotName() {
        List<MarketOffers.Offer> offers = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            offers.add(offer("Développeur Java", "Java, Spring Boot" + (i < 8 ? ", Docker" : "") + (i < 4 ? ", Kubernetes" : "")
                    + (i < 2 ? ", Linux" : "")));
        }
        Market.Needs needs = Market.needs(List.of("Développeur Java"), offers);
        String background = "Parcours du candidat :\nExpériences :\n- Stage · Vermeg\n  Outils : Java, Spring Boot\nCompétences : Java, Angular";
        Market.Gaps gaps = Market.gaps(needs, background, new Catalog());
        assertThat(gaps.proven()).extracting(Market.SkillCount::skill).containsExactly("Java", "Spring Boot");
        assertThat(gaps.gaps()).extracting(Market.Gap::skill).containsExactly("Docker", "Kubernetes", "Linux");
        assertThat(gaps.gaps().get(0).offers()).isEqualTo(8);
        assertThat(gaps.gaps().get(2).catalogue()).as("free Linux course first").startsWith("redhat-rh024-overview");
        assertThat(gaps.noBackground()).isFalse();
        assertThat(Market.gaps(needs, "", new Catalog()).noBackground()).isTrue();
    }

    private static int count(Market.Needs needs, String skill) {
        return needs.skills().stream().filter(s -> s.skill().equals(skill)).findFirst().map(Market.SkillCount::offers).orElse(0);
    }

    private static MarketOffers.Offer offer(String title, String text) {
        return new MarketOffers.Offer(UUID.randomUUID(), title, "Entreprise", "Keejob", "https://www.keejob.com/x",
                LocalDate.now(), Facts.offer(title, text));
    }
}
