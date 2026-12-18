package tn.nextrole.career.apply;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.path.Evidence;

/** « SSE » is « Server-Sent Events »: what the CV says one way, a letter or an offer may say the other way. */
class AbbreviationsTest {

    @Test
    void anAbbreviationAndItsFullNameAreTheSameThing() {
        assertThat(Abbreviations.has("Notifications en temps réel avec Server-Sent Events.", "SSE")).isTrue();
        assertThat(Abbreviations.has("Flux SSE vers Angular.", "Server Sent Events")).isTrue();
        assertThat(Abbreviations.has("Un chatbot RAG sur les documents.", "Retrieval-Augmented Generation")).isTrue();
        assertThat(Abbreviations.has("Traitement du langage naturel des avis clients.", "NLP")).isTrue();
        assertThat(Abbreviations.has("Une API Java.", "SSE")).isFalse();
        assertThat(Abbreviations.both("SSE")).isEqualTo("Server-Sent Events (SSE)");
        assertThat(Abbreviations.both("Angular")).isEqualTo("Angular");
    }

    @Test
    void aLetterThatSaysTheOtherNameClaimsNothingNew() {
        List<String> vocabulary = List.of("SSE", "Server-Sent Events", "Angular", "RAG");
        assertThat(Facts.unknownIn("J’ai mis en place des SSE pour les notifications.", "Notifications avec Server-Sent Events et Angular.",
                vocabulary, "")).isEmpty();
        assertThat(Facts.unknownIn("J’ai utilisé les Server-Sent Events (SSE) avec Angular.", "Flux SSE vers Angular.", vocabulary, "")).isEmpty();
        assertThat(Facts.unknownIn("J’ai construit un RAG.", "Une API Java.", vocabulary, "")).containsExactly("RAG");
    }

    @Test
    void anOfferThatAsksTheAbbreviationFindsTheFullName() {
        Facts.Match m = Facts.match("Développeur Full Stack", "Vous maîtrisez les SSE et Angular.", "Server-Sent Events, Angular, Java",
                List.of("Développeur Full Stack"), List.of("SSE", "Angular"));
        assertThat(m.missing()).isEmpty();
        assertThat(Evidence.same("NLP", "Traitement automatique du langage naturel")).isTrue();
    }

    @Test
    void theWordsOfTheOfferADateToComeAndWorkThatShowsTheSkillAreNoClaims() {
        // The user, 2026-12-16: « ML and CI/CD are everywhere in my CV, capable, concevoir, développer are all mine »
        String cv = "Automatisé le déploiement continu via GitHub Actions sur VM Azure. Modèle Random Forest pour les recommandations.";
        assertThat(OfferCv.shownBy("CI/CD", cv)).isTrue();
        assertThat(OfferCv.shownBy("ML", cv)).isTrue();
        assertThat(Facts.unknownIn("Je suis disponible début 2027.", cv, List.of(), "")).isEmpty();
        assertThat(Facts.unknownIn("J’ai déployé en 2015.", cv, List.of(), "")).containsExactly("2015");

        OfferCv.Offer offer = new OfferCv.Offer("Ingénieur Fullstack", "Tendanz Group", "Tunis",
                "Tendanz recherche un ingénieur capable de concevoir, d'implémenter et de développer des services.");
        List<String> found = OfferCv.unstated("Tendanz Group recherche un ingénieur capable de concevoir des architectures, d'implémenter des services "
                + "et de développer des fronts.", JSON.readTree("{\"sections\":[]}"), "", cv, offer, List.of("CI/CD"));
        assertThat(found).doesNotContain("capable", "concevoir", "d'implémenter", "développer", "Tendanz");
        // Where the offer was seen, the languages, the plain words of a story
        String cvLang = cv + " Langues : Français, Anglais. Gestion de chantiers avec rapports PDF.";
        OfferCv.Offer seen = new OfferCv.Offer("Data Engineer", "Devoteam", "Tunis", "Offre publiée sur Keejob et LinkedIn : industrialisation, "
                + "première expérience, réussite, métier, reporting, principes SOLID, infrastructure.");
        String told = "J'ai vu votre offre sur Keejob. Je parle Français et Anglais. Mon stage a été une première réussite. "
                + "L'industrialisation des déploiements a suivi. Une solution métier avec reporting.";
        assertThat(OfferCv.unstated(told, JSON.readTree("{\"sections\":[]}"), "", cvLang, seen, List.of("Français", "Anglais"))).isEmpty();
        assertThat(Facts.unknownIn("Vue sur LinkedIn et Keejob.", cvLang, List.of(), MailAndLetter.OWN_WORDS)).isEmpty();
        String pfe = "Déploiement continu via GitHub Actions et Docker. Code sur GitHub.";
        assertThat(OfferCv.shownBy("DevOps", pfe)).isTrue();
        assertThat(OfferCv.unstated("Le versioning et le DevOps ont guidé le stage.", JSON.readTree("""
                {"sections":[{"id":"x","type":"jobs","items":[{"id":"j","title":"Stage PFE","bullets":[{"id":"b","text":"%s"}]}]}]}""".formatted(pfe)), "", pfe,
                new OfferCv.Offer("Data Engineer", "Devoteam", "Tunis", "Versioning, DevOps."), List.of("DevOps"))).isEmpty();
        assertThat(OfferCv.unstated("J’applique les revues de code sur toutes mes missions.", JSON.readTree("{\"sections\":[]}"), "",
                cv + " Revues de code", offer, List.of("revues de code"))).as("a way of working belongs to no single project").isEmpty();
    }

    private static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();
}
