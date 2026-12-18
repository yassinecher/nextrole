package tn.nextrole.career.apply;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class TalkTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void whatARequestMakesAgain() {
        assertThat(Talk.parts(null, "Une lettre plus courte")).isEqualTo(Talk.Parts.LETTER);
        assertThat(Talk.parts(null, "Changez l’objet du mail")).isEqualTo(Talk.Parts.LETTER);
        assertThat(Talk.parts(null, "Mettez Spring Boot en avant dans le CV")).isEqualTo(Talk.Parts.CV);
        assertThat(Talk.parts(null, "Ajoutez mes compétences en IA")).isEqualTo(Talk.Parts.CV);
        assertThat(Talk.parts(null, "Parlez de mes projets dans la lettre")).isEqualTo(Talk.Parts.BOTH);
        assertThat(Talk.parts(null, "Plus direct")).isEqualTo(Talk.Parts.BOTH);
        assertThat(Talk.parts("cv", "Une lettre plus courte")).as("the person's choice wins").isEqualTo(Talk.Parts.CV);
    }

    @Test
    void everyRequestIsToldAgainTheLatestLast() {
        var talk = JSON.readTree("""
                [{"role":"user","text":"Une lettre plus courte"},{"role":"assistant","text":"C’est fait."},
                 {"role":"user","text":"Un ton plus direct"},{"role":"assistant","text":"C’est fait."}]""");
        List<String> r = Talk.requests(talk, "Mettez Docker en avant");
        assertThat(r).containsExactly("Une lettre plus courte", "Un ton plus direct", "Mettez Docker en avant");
        String wish = Talk.wish(r, "Madame, Monsieur,\nJe postule.", null);
        assertThat(wish).contains("DEMANDES DU CANDIDAT", "- Un ton plus direct\n- Mettez Docker en avant", "jamais une compétence", "LETTRE ACTUELLE",
                "\"answer\"").doesNotContain("E-MAIL ACTUEL");
        assertThat(Talk.wish(List.of(), "x", "y")).isEmpty();
        assertThat(Talk.requests(JSON.readTree("[]"), "a")).containsExactly("a");
    }

    @Test
    void thePersonAlwaysReadsAnAnswer() {
        assertThat(Talk.answer(JSON.readTree("{\"answer\":\"  J’ai raccourci   la lettre. \"}"))).isEqualTo("J’ai raccourci la lettre.");
        assertThat(Talk.answer(JSON.readTree("{}"))).isNull();
        assertThat(Talk.plainAnswer(Talk.Parts.CV, false)).contains("votre PDF");
        assertThat(Talk.plainAnswer(Talk.Parts.BOTH, true)).contains("le CV, la lettre et l’e-mail");
    }

    @Test
    void theSignatureAndTheContactDetailsNeverGoToTheAi() {
        String mail = "Bonjour,\n\nJ’ai livré 20 000 commandes en Angular. Écrivez-moi à sarra@example.test.\n\nCordialement,\n\nSarra Mansour\n+216 20 000 000";
        String said = Talk.unsigned(mail);
        assertThat(said).contains("20 000 commandes", "Cordialement").doesNotContain("Sarra Mansour", "20 000 000", "sarra@example.test");
        assertThat(Talk.unsigned("Merci.\n20 000 000\nRegards")).doesNotContain("20 000 000");
    }
}
