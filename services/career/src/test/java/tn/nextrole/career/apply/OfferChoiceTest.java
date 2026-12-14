package tn.nextrole.career.apply;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.apply.OfferChoice.Candidate;
import tn.nextrole.career.apply.OfferChoice.Decision;
import tn.nextrole.career.apply.OfferChoice.History;

/** A company with ten offers gets three applications at most, and no position is answered twice. */
class OfferChoiceTest {

    private static final History NONE = new History(Set.of(), Map.of());

    @Test
    void tenPositionsInOneCompanyGiveTheThreeClosest() {
        List<Candidate> offers = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            offers.add(new Candidate(UUID.randomUUID(), "alpha", "poste " + i, 50 + i * 3));
        }
        List<Decision> out = OfferChoice.choose(offers, NONE, 3, 10);
        assertThat(out.stream().filter(Decision::chosen).map(d -> d.offer().position())).containsExactly("poste 9", "poste 8", "poste 7");
        assertThat(out.stream().filter(d -> !d.chosen())).hasSize(7).allMatch(d -> d.reason().equals("company"));
        assertThat(out.stream().filter(d -> !d.chosen()).findFirst().orElseThrow().detail()).isEqualTo("3 autres postes de cette entreprise vous vont mieux.");
    }

    @Test
    void theBestOfEachCompanyComesBeforeTheSecondOfAny() {
        List<Candidate> offers = List.of(offer("alpha", "a1", 95), offer("alpha", "a2", 94), offer("beta", "b1", 70), offer("", "c1", 60), offer("", "c1", 55));
        assertThat(OfferChoice.choose(offers, NONE, 3, 4).stream().filter(Decision::chosen).map(d -> d.offer().score())).containsExactly(95, 70, 60, 55);
        assertThat(OfferChoice.choose(offers, NONE, 3, 2)).filteredOn(d -> "later".equals(d.reason())).hasSize(3);
    }

    @Test
    void whatWasAlreadySentCounts() {
        History before = new History(Set.of("alpha|developpeur java"), Map.of("alpha", 2, "beta", 3));
        List<Decision> out = OfferChoice.choose(List.of(offer("alpha", "developpeur java", 90), offer("alpha", "developpeur angular", 80),
                offer("alpha", "architecte", 70), offer("beta", "testeur", 99)), before, 3, 10);
        assertThat(out).filteredOn(Decision::chosen).extracting(d -> d.offer().position()).containsExactly("developpeur angular");
        assertThat(out).filteredOn(d -> "duplicate".equals(d.reason())).hasSize(1);
        assertThat(out).filteredOn(d -> "company".equals(d.reason())).extracting(Decision::detail)
                .containsExactlyInAnyOrder("3 autres postes de cette entreprise vous vont mieux.", "Cette entreprise a déjà reçu 3 candidatures de vous.");
    }

    private static Candidate offer(String company, String position, int score) {
        return new Candidate(UUID.randomUUID(), company, position, score);
    }
}
