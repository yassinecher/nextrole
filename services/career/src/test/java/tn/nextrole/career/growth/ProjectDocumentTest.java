package tn.nextrole.career.growth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ProjectDocumentTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    static final String REPORT = """
            Table des matières
            Chapitre 2: Revue de la Littérature11
            Travaux futurs..........32
            Chapitre 1 : Introduction
            Ce projet est un chatbot de configuration PC.
            Chapitre 2 : Revue de la Littérature
            PCPartPicker vérifie la compatibilité, mais sans IA conversationnelle.
            Chapitre 3 : Mise en œuvre
            Le modèle utilise le classificateur Random Forest avec 100 estimateurs et des poids de classes équilibrés.
            La vérification de compatibilité contrôle le socket du processeur et de la carte mère.
            Taux de conversion en achat : 76 % des configurations finalisées ont abouti à un achat réel.
            Chapitre 6 : Conclusions
            2 Travaux futurs
            Le projet prévoit d'intégrer GPT-4 et le support multilingue.
            """;

    @Test
    void theReviewOfOtherWorkAndTheFutureWorkAreNotTheAuthors() {
        String own = ProjectDocument.own(REPORT);
        assertThat(own).contains("chatbot de configuration PC", "Random Forest", "socket du processeur")
                .doesNotContain("PCPartPicker", "GPT-4", "Table des matières");
    }

    @Test
    void onlyWhatTheReportSaysAndNoBusinessNumbers() {
        String own = ProjectDocument.own(REPORT);
        var lines = JSON.readTree("""
                [{"text":"Entraîné un classificateur Random Forest de 100 estimateurs pour recommander des composants PC",
                  "quote":"le classificateur Random Forest avec 100 estimateurs et des poids de classes équilibrés"},
                 {"text":"Entraîné un classificateur Random Forest de 100 estimateurs pour recommander des composants PC.",
                  "quote":"le classificateur Random Forest avec 100 estimateurs"},
                 {"text":"Comparé le chatbot avec PCPartPicker","quote":"PCPartPicker vérifie la compatibilité, mais sans IA conversationnelle"},
                 {"text":"Obtenu 76 % de conversion en achat","quote":"76 % des configurations finalisées ont abouti à un achat réel"},
                 {"text":"Intégré GPT-4 au chatbot","quote":"Le projet prévoit d'intégrer GPT-4"},
                 {"text":"Vérifié le socket et la carte mère sur Kubernetes","quote":"La vérification de compatibilité contrôle le socket du processeur"},
                 {"text":"Déployé sur 12 serveurs","quote":"Le système tourne sur douze serveurs avec équilibrage"}]""");
        var kept = ProjectDocument.checked(lines, own, 240, 8);
        assertThat(kept).extracting(ProjectDocument.Line::text)
                .containsExactly("Entraîné un classificateur Random Forest de 100 estimateurs pour recommander des composants PC");
    }

    @Test
    void aQuoteMayDifferByAccentsAndAFewWords() {
        String own = ProjectDocument.own(REPORT);
        assertThat(ProjectDocument.said("La verification de compatibilite controle le socket du processeur et de la carte mere", own)).isTrue();
        assertThat(ProjectDocument.said("court", own)).isFalse();
        assertThat(ProjectDocument.said("Le système contrôle aussi la puissance de l'alimentation et le boîtier", own)).isFalse();
    }

    @Test
    void aWholeReportFitsInOneMessageOfAi() {
        String prompt = ProjectDocument.prompt("Le modèle Random Forest. ".repeat(3000));
        assertThat(prompt.length()).isLessThan(40_000).isGreaterThan(34_000);
    }
}
