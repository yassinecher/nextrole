package tn.nextrole.career.growth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The AI's advice is checked before it is kept: catalogue only, real gaps only, nothing said done. */
class AdviceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Catalog CATALOG = new Catalog();

    private static final List<Market.Gap> GAPS = List.of(
            new Market.Gap("Docker", 30, 60, List.of(new Market.OfferRef("o1", "Dev Java", "A", "Keejob", "https://x/1")), List.of()),
            new Market.Gap("Linux", 20, 40, List.of(new Market.OfferRef("o2", "Dev Java", "B", "Keejob", "https://x/2")), List.of()));

    private static final Map<String, Catalog.Entry> SHOWN = Map.of(
            "redhat-rh024-overview", CATALOG.find("redhat-rh024-overview").orElseThrow(),
            "redhat-ex188-cloud-native", CATALOG.find("redhat-ex188-cloud-native").orElseThrow());

    @Test
    void keepsOnlyCatalogueEntriesRealGapsAndNoClaims() {
        Advice.Plan plan = Advice.check(JSON.readTree("""
                {"certifications":[
                  {"id":"redhat-rh024-overview","why":"Linux est demandé dans 20 offres sur 50.","answers":["Linux","Rust"],
                   "practice":"Les commandes de base.","cvAfter":"Formation Red Hat RH024 suivie.","priority":"haute","weeks":2},
                  {"id":"made-up-cert","why":"x","answers":["Docker"],"practice":"x","cvAfter":"x"},
                  {"id":"redhat-ex188-cloud-native","why":"Docker est demandé.","answers":["Docker"],"practice":"Podman",
                   "cvAfter":"Vous avez déjà obtenu EX188."},
                  {"id":"redhat-rh024-overview","why":"again","answers":["Linux"]}],
                 "projects":[
                  {"title":"API Java dans un conteneur","why":"Docker : 30 offres.","answers":["docker"],
                   "build":"Une API Spring Boot avec un Dockerfile et docker compose.","cvAfter":"Projet : API conteneurisée.",
                   "resources":["redhat-ex188-cloud-native","not-in-catalogue"],"priority":"basse","weeks":99},
                  {"title":"Sans manque","why":"x","answers":["Excel"],"build":"x"}],
                 "phases":[{"title":"Bases","items":["cert:redhat-rh024-overview","cert:made-up-cert"]}]}"""), SHOWN, GAPS);

        assertThat(plan.certifications()).extracting(Advice.Rec::ref).containsExactly("redhat-rh024-overview");
        Advice.Rec cert = plan.certifications().getFirst();
        assertThat(cert.title()).isEqualTo("Red Hat Enterprise Linux Technical Overview (RH024)");
        assertThat(cert.answers()).as("Rust is not a gap").containsExactly("Linux");
        assertThat(cert.priority()).isEqualTo("high");
        assertThat(cert.offers()).extracting(Market.OfferRef::id).containsExactly("o2");

        Advice.Rec project = plan.projects().getFirst();
        assertThat(plan.projects()).hasSize(1);
        assertThat(project.answers()).as("written as the market names it").containsExactly("Docker");
        assertThat(project.resources()).containsExactly("redhat-ex188-cloud-native");
        assertThat(project.weeks()).isEqualTo(4);
        assertThat(project.priority()).isEqualTo("low");
        assertThat(plan.dropped()).as("unknown id, a claim, a repeat, no gap").isEqualTo(4);

        // The project no phase named goes to the last phase
        assertThat(plan.phases()).hasSize(1);
        assertThat(plan.phases().getFirst().items()).extracting(Advice.Rec::title)
                .containsExactly(cert.title(), "API Java dans un conteneur");
    }

    @Test
    void noUsablePhaseGivesTwo() {
        Advice.Plan plan = Advice.check(JSON.readTree("""
                {"certifications":[{"id":"redhat-rh024-overview","answers":["Linux"],"priority":"haute"}],
                 "projects":[{"title":"Script de sauvegarde","answers":["Linux"],"build":"Un script bash planifié."}],
                 "phases":[{"title":"","items":["project:1"]},{"title":"Vide","items":["project:9"]}]}"""), SHOWN, GAPS);
        assertThat(plan.phases()).extracting(Advice.Phase::title).containsExactly("Commencer", "Approfondir");
        assertThat(Advice.check(JSON.readTree("{}"), SHOWN, GAPS).empty()).isTrue();
        assertThat(Advice.check(null, SHOWN, GAPS).empty()).isTrue();
    }

    @Test
    void claimsAreSeen() {
        assertThat(Advice.CLAIM.matcher("Vous avez déjà obtenu la certification").find()).isTrue();
        assertThat(Advice.CLAIM.matcher("vous avez réalisé ce projet").find()).isTrue();
        assertThat(Advice.CLAIM.matcher("Une fois fini, vous pourrez écrire : certification obtenue").find()).isFalse();
    }
}
