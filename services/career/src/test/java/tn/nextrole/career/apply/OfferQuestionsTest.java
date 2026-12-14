package tn.nextrole.career.apply;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.cv.target.ProfileQuestions;
import tn.nextrole.career.path.Evidence;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The questions of an offer come from that offer, and never from what the CV already shows. */
class OfferQuestionsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String DOTNET = """
            Nous cherchons un ingénieur senior. Vous maîtrisez C#, ASP.NET Core et l'architecture microservices. Vous concevez des API REST,
            vous déployez avec Docker et Kubernetes sur Azure, avec une chaîne CI/CD. 5 ans d'expérience en entreprise.""";
    private static final String NEXT = """
            Vous développez avec Next.js et React. Rendu côté serveur, intégration d'API REST, authentification, optimisation des performances
            et déploiement sur Vercel.""";
    private static final String CV = "Compétences : Java, Spring Boot, React, Docker\nDéveloppé une API REST en Spring Boot et un tableau de bord React";
    private static final String WORKED = "Développé une API REST en Spring Boot et un tableau de bord React";

    private static List<OfferQuestions.Need> needs(String title, String text) {
        return OfferQuestions.needs(title, text, Evidence.of(CV, List.of()), Evidence.of(WORKED, List.of()));
    }

    private static String level(List<OfferQuestions.Need> needs, String name) {
        return needs.stream().filter(n -> n.name().equalsIgnoreCase(name)).map(OfferQuestions.Need::level).findFirst().orElse("none");
    }

    @Test
    void whatTheCvShowsNamesOrMisses() {
        List<OfferQuestions.Need> dotnet = needs("SOFTWARE ENGINEER SENIOR .NET – CLOUD & MICROSERVICES", DOTNET);
        assertThat(dotnet.getFirst().name()).as("the title first").containsIgnoringCase(".NET");
        assertThat(level(dotnet, "Kubernetes")).isEqualTo("missing");
        assertThat(level(dotnet, "Azure")).isEqualTo("missing");
        assertThat(level(dotnet, "Docker")).as("in a list of skills only").isEqualTo("named");
        assertThat(level(dotnet, "React")).as("not in this offer").isEqualTo("none");
        assertThat(OfferQuestions.nothingToAsk(dotnet)).isFalse();

        List<OfferQuestions.Need> next = needs("Next.js Developer", NEXT);
        assertThat(level(next, "Next.js")).isEqualTo("missing");
        assertThat(level(next, "React")).isEqualTo("shown");
        assertThat(next).noneMatch(n -> List.of("Java", "Spring Boot", "Machine Learning").contains(n.name()));
    }

    @Test
    void aQuestionAboutSomethingElseIsDropped() {
        OfferCv.Offer offer = new OfferCv.Offer("Next.js Developer", "Alpha", "Tunis", NEXT);
        List<OfferQuestions.Need> needs = needs(offer.title(), offer.text());
        JsonNode data = JSON.readTree("""
                {"questions":[
                 {"need":"Rendu côté serveur","question":"Dans quel projet avez-vous choisi le rendu côté serveur, et pourquoi ?","why":"L'offre le demande."},
                 {"need":"Next.js","question":"Quelle application avez-vous développée avec Next.js ?","why":"Le cœur du poste."},
                 {"need":"Machine Learning","question":"Avez-vous entraîné un modèle de Machine Learning ?","why":"x"},
                 {"need":"authentification","question":"Avez-vous sécurisé une API Java avec Spring Boot ?","why":"x"},
                 {"need":"React","question":"Avez-vous déjà utilisé React dans un projet ?","why":"x"},
                 {"need":"authentification","question":"Parlez de l'authentification","why":"x"}]}""");
        List<ProfileQuestions.Ask> asks = OfferQuestions.read(data, offer, needs, List.of());
        assertThat(asks).hasSizeLessThanOrEqualTo(OfferQuestions.MAX);
        String all = String.join("\n", asks.stream().map(ProfileQuestions.Ask::question).toList());
        assertThat(all).contains("rendu côté serveur", "Next.js").doesNotContain("Machine Learning", "Java ", "React dans un projet", "Parlez de");
        assertThat(asks).allSatisfy(a -> assertThat(a.why()).isNotBlank());

        // Asked once, whatever the offer
        List<ProfileQuestions.Ask> again = OfferQuestions.read(data, offer, needs, List.of("Quelle application avez-vous développée avec Next.js ? (passée)"));
        assertThat(again).noneMatch(a -> a.question().contains("Next.js"));
    }

    @Test
    void withoutTheAiTheGapsAreAskedInPlainWords() {
        OfferCv.Offer offer = new OfferCv.Offer("SOFTWARE ENGINEER SENIOR .NET – CLOUD & MICROSERVICES", "RED TIC", "Tunis", DOTNET);
        List<OfferQuestions.Need> needs = needs(offer.title(), offer.text());
        List<ProfileQuestions.Ask> asks = OfferQuestions.read(null, offer, needs, List.of());
        assertThat(asks).hasSizeBetween(2, 3);
        assertThat(asks.getFirst().question()).containsIgnoringCase(".NET").endsWith("?");
        assertThat(asks).noneMatch(a -> a.question().contains("React") || a.question().contains("Spring"));
        assertThat(OfferQuestions.key("C#")).isEqualTo("offer_csharp");
        assertThat(OfferQuestions.key("C++")).isEqualTo("offer_cpp");
        String prompt = OfferQuestions.prompt(offer, needs, "Développeur Java", List.of());
        assertThat(prompt).contains("RED TIC", "Kubernetes : absent du CV", "Docker : cité, sans dire dans quel projet").doesNotContain("DÉJÀ DEMANDÉ");
    }
}
