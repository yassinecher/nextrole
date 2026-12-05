package tn.nextrole.career.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The contract shown on each offer and used by the filter. */
class ContractsTest {

    @Test
    void fromTheSourceField() {
        assertThat(Text.contracts("CDI, SIVP", "Comptable")).containsExactly("cdi", "sivp");
        assertThat(Text.contracts("CDI, Indépendant/Freelance, CDD, SIVP", "Développeur")).containsExactly("cdi", "cdd", "sivp", "freelance");
        assertThat(Text.contracts("Stage/PFE", "Développeur")).containsExactly("stage");
        assertThat(Text.contracts("INTERN", "Software engineer")).containsExactly("stage");
        assertThat(Text.contracts("CONTRACTOR", "Designer")).containsExactly("freelance");
    }

    @Test
    void fromTheTitleWhenTheFieldIsSilent() {
        assertThat(Text.contracts("", "Stage PFE développement web")).containsExactly("stage");
        assertThat(Text.contracts(null, "Stagiaire RH")).containsExactly("stage");
        assertThat(Text.contracts("FULL_TIME", "Comptable")).isEmpty();
    }

    @Test
    void fromTheOfferTextWhenNothingElseSays() {
        assertThat(Text.contracts("", "Développeur Java", "Type de contrat : CDI. Nous recrutons...")).containsExactly("cdi");
        assertThat(Text.contracts(null, "Développeur web", "Nous proposons un stage de fin d'études de 6 mois.")).containsExactly("stage");
        assertThat(Text.contracts("", "Comptable", "Trois ans d'expérience en cabinet.")).isEmpty();
        assertThat(Text.contracts("CDD", "Comptable", "stage de fin d'études")).containsExactly("cdd");
    }

    @Test
    void aJobSeekerAndAStageSeekerSeeTheirKindFirst() {
        var job = Text.wantedKinds(List.of("cdi", "sivp"), List.of());
        var stage = Text.wantedKinds(List.of(), List.of("Ingénieur Logiciel Full-Stack pfe"));
        assertThat(job).containsExactly("job");
        assertThat(stage).containsExactly("stage");
        assertThat(Text.kindFits(job, List.of("stage"))).isFalse();
        assertThat(Text.kindFits(job, List.of("cdi"))).isTrue();
        assertThat(Text.kindFits(stage, List.of("cdi", "cdd"))).isFalse();
        assertThat(Text.kindFits(stage, List.of("stage"))).isTrue();
        assertThat(Text.kindFits(job, List.of())).isNull();
        assertThat(Text.kindFits(Text.wantedKinds(List.of("cdi", "stage"), List.of()), List.of("stage"))).isNull();
        assertThat(Text.kindFits(Text.wantedKinds(List.of(), List.of("Comptable")), List.of("stage"))).isNull();
    }
}
