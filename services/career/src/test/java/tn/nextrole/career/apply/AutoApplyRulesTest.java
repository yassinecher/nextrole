package tn.nextrole.career.apply;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.apply.AutoApplyRepository.Row;
import tn.nextrole.career.apply.AutoApplyRepository.Settings;
import tn.nextrole.career.cv.CvService;
import tn.nextrole.career.path.Experience;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What the person types, when the next search comes, what the AI says of an offer, and the words of a mail and a letter. */
class AutoApplyRulesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");
    private static final OfferCv.Offer VERMEG = new OfferCv.Offer("Développeur Java (H/F) - Réf : DEV-2026/14", "Vermeg Tunisie", "Tunis",
            "Vermeg recrute. Vous développez des API en Java et Spring Boot.");
    private static final String CV = "Développé une API de paiement en Spring Boot et Java. Écrit 40 tests JUnit. Stage chez Beta en 2025.";
    private static final List<String> WORDS = List.of("Java", "Spring Boot", "JUnit", "Docker", "Kubernetes");

    @Test
    void whatThePersonTypesIsCleaned() {
        assertThat(AutoApplyService.words(List.of("  Développeur   Java ", "developpeur java", "x", "", "Data\nAnalyst"), 8))
                .containsExactly("Développeur Java", "Data Analyst");
        assertThat(AutoApplyService.words(List.of("aa", "bb", "cc"), 2)).containsExactly("aa", "bb");
        assertThat(AutoApplyService.words(List.of("y".repeat(200)), 2).getFirst()).hasSize(60);
        assertThat(AutoApplyController.fileName("C:\\Docs\\CV <Amira>.PDF")).isEqualTo("CV Amira.pdf");
        assertThat(AutoApplyController.fileName("../../etc/passwd")).isEqualTo("passwd.pdf");
        assertThat(AutoApplyController.fileName("CV - Amira Ben Salah")).isEqualTo("CV - Amira Ben Salah.pdf");
        assertThat(AutoApplyController.fileName(null)).isEqualTo("CV.pdf");
    }

    @Test
    void theNextSearchIsTodayUntilItIsDone() {
        ZonedDateTime eight = ZonedDateTime.of(2026, 12, 12, 8, 0, 0, 0, TUNIS);
        ZonedDateTime ten = eight.plusHours(2);
        LocalDate today = eight.toLocalDate();
        assertThat(AutoApplyService.nextRun(row(false, null), eight)).isNull();
        assertThat(AutoApplyService.nextRun(row(true, null), eight)).isEqualTo(eight.plusHours(1).toOffsetDateTime());
        assertThat(AutoApplyService.nextRun(row(true, today.minusDays(1)), ten)).as("late: at once").isEqualTo(ten.toOffsetDateTime());
        assertThat(AutoApplyService.nextRun(row(true, today), ten)).as("done: tomorrow").isEqualTo(eight.plusHours(1).plusDays(1).toOffsetDateTime());
    }

    private static Row row(boolean enabled, LocalDate lastRunOn) {
        Settings s = new Settings(enabled, "review", 3, 9, "tunisia", true, List.of("Java"), List.of(), List.of(), "offer", List.of(), List.of(), "any",
                9, 17, List.of(1, 2, 3, 4, 5), "Africa/Tunis", 3, "tailored", true, false);
        return new Row(UUID.randomUUID(), s, "CV.pdf", 1, null, null, lastRunOn, null, null);
    }

    // ---------------------------------------------------------------- what the AI says of an offer

    @Test
    void theOpinionOfTheAiIsCheckedAndNeverDecidesAlone() {
        List<OfferReading.Offer> offers = List.of(new OfferReading.Offer("Développeur Java", "Alpha", "API en Java."),
                new OfferReading.Offer("Commercial logiciel", "Beta", "Vente de logiciels Java."), new OfferReading.Offer("Développeur", "Gamma", "Java."));
        Map<Integer, OfferReading.Opinion> read = OfferReading.read(json("""
                {"offers":[{"n":1,"relevant":true,"fit":140,"why":"Votre API de paiement en Java répond au poste.","missing":["Kubernetes","Java","CI/CD","Oracle","Kafka"]},
                           {"n":2,"relevant":false,"fit":20,"why":"C’est un poste de vente.","missing":[]},
                           {"n":3,"fit":60,"why":"Vos 8 ans de Kubernetes sont un atout.","missing":[]},
                           {"n":9,"fit":60,"why":"?"},{"n":1,"fit":10,"why":"deux fois"},{"n":2,"why":"sans note"}]}"""), offers, CV, WORDS);
        assertThat(read).containsOnlyKeys(0, 1, 2);
        assertThat(read.get(0).fit()).isEqualTo(100);
        assertThat(read.get(0).why()).isEqualTo("Votre API de paiement en Java répond au poste.");
        assertThat(read.get(0).missing()).as("what the CV shows is not missing; three at most").containsExactly("Kubernetes", "CI/CD", "Oracle");
        assertThat(read.get(1).relevant()).isFalse();
        assertThat(read.get(2).why()).as("it states what the CV never says").isEmpty();
        assertThat(OfferReading.read(null, offers, CV, WORDS)).isEmpty();

        assertThat(OfferReading.score(60, read.get(1))).isEqualTo(40);
        assertThat(OfferReading.score(60, null)).as("without the AI, the rules' own").isEqualTo(60);
    }

    private static final Experience.Total FREELANCER = new Experience.Total(8, 0, 8, 0, 0);

    @Test
    void yearsAskedInACompanyLowerTheScoreOfAFreelancerWithoutLeavingTheOfferOut() {
        Experience.Compared senior = Experience.compare(FREELANCER, Experience.asked("Senior .NET", "5 ans d’expérience en entreprise exigés"));
        assertThat(OfferReading.withYears(80, senior)).as("freelance years do not count for a job in a company").isEqualTo(65);
        assertThat(OfferReading.withYears(80, Experience.compare(FREELANCER, Experience.asked("Dev", "Java")))).isEqualTo(80);
        assertThat(OfferReading.withYears(80, Experience.compare(FREELANCER, Experience.asked("Développeur .NET Freelance", "Mission, 5 ans d’expérience")))).isEqualTo(80);
        assertThat(OfferReading.withYears(80, Experience.compare(new Experience.Total(6, 6, 0, 0, 0), new Experience.Asked(5, "company")))).isEqualTo(80);
    }

    @Test
    void theAiReadsWhatIsAskedNotThePraiseOfTheCompany() {
        String praise = "Leader de son marché depuis 1990, notre société grandit chaque année. ".repeat(40);
        String essential = OfferReading.essential(praise + "\nProfil recherché : Java et Spring Boot exigés.\n" + "Autres. ".repeat(30), 600);
        assertThat(essential).hasSizeLessThanOrEqualTo(620).startsWith("Leader").contains("Profil recherché : Java et Spring Boot exigés.");
        assertThat(OfferReading.essential("Court.", 600)).isEqualTo("Court.");
        assertThat(OfferReading.prompt("FAITS", FREELANCER, List.of(new OfferReading.Offer("Dev", "", "Java"))))
                .contains("dont 0 comme salarié en entreprise et 8 ans en freelance", "1. Dev\nJava");
    }

    // ---------------------------------------------------------------- the mail and the letter

    @Test
    void theSubjectNamesTheJobTheReferenceAndThePerson() {
        assertThat(MailAndLetter.subject(VERMEG.title(), VERMEG.text(), "Amira  Ben Salah", "fr"))
                .isEqualTo("Candidature : Développeur Java (H/F) (réf. DEV-2026/14) – Amira Ben Salah");
        assertThat(MailAndLetter.subject("Java Developer", "Job reference: JD4521. Join us.", "Amira", "en"))
                .isEqualTo("Application: Java Developer (ref. JD4521) – Amira");
        assertThat(MailAndLetter.subject("Comptable", "Nous préférons 3 ans d’expérience.", "", "fr")).isEqualTo("Candidature : Comptable");
        assertThat(MailAndLetter.reference("Merci de rappeler la référence 12345 dans l’objet.")).isEqualTo("12345");
        assertThat(MailAndLetter.reference("Nos références : des clients dans 12 pays")).isNull();
    }

    @Test
    void aLetterNamesTheCompanyAndStatesOnlyWhatTheCvShows() {
        MailAndLetter.Draft good = draft(mail("J’ai développé une API de paiement en Spring Boot"), letter("Vermeg", "J’ai développé une API de paiement en Spring Boot."));
        assertThat(good.notes()).isEmpty();
        assertThat(good.unknown()).isEmpty();
        assertThat(good.complete()).isTrue();

        MailAndLetter.Draft invented = draft(mail("J’ai cinq ans de Kubernetes"), letter("Vermeg", "J’ai géré 12 clusters Kubernetes chez AWS."));
        assertThat(invented.unknown()).contains("Kubernetes", "12", "AWS");
        assertThat(String.join(" ", invented.notes())).contains("does not state: ").contains("Kubernetes");

        MailAndLetter.Draft anyone = draft(mail("J’ai écrit 40 tests JUnit"), letter("votre entreprise", "Votre offre a retenu ma grande attention."));
        assertThat(String.join(" ", anyone.notes())).contains("grande attention").contains("does not name the company");
        assertThat(MailAndLetter.names("Madame, Monsieur,", "Entreprise Anonyme")).as("nobody to name").isTrue();
        assertThat(MailAndLetter.names("Je souhaite rejoindre Vermeg.", "VERMEG Tunisie")).isTrue();

        MailAndLetter.Draft noLetter = MailAndLetter.read(json("{\"mail\":\"" + mail("ma candidature").replace("\n", "\\n") + "\",\"letter\":\"Trop court\"}"),
                VERMEG, "Keejob", CV, WORDS, "Amira", FREELANCER);
        assertThat(noLetter.complete()).isFalse();

        // The best of two tries
        assertThat(MailAndLetter.better(null, invented)).isSameAs(invented);
        assertThat(MailAndLetter.better(invented, good)).isSameAs(good);
        assertThat(MailAndLetter.better(good, invented)).isSameAs(good);
        assertThat(MailAndLetter.better(good, noLetter)).isSameAs(good);
        assertThat(MailAndLetter.better(noLetter, invented)).as("a whole one first").isSameAs(invented);
    }

    @Test
    void theMailEndsWithTheNameAndThePhone() {
        assertThat(MailAndLetter.signed("Bonjour,\n\nCordialement,", " Amira ", "+216 20 000 000")).isEqualTo("Bonjour,\n\nCordialement,\n\nAmira\n+216 20 000 000");
        assertThat(MailAndLetter.signed("Bonjour,", "Amira", "")).isEqualTo("Bonjour,\n\nAmira");
        assertThat(MailAndLetter.plainMail(VERMEG, "Keejob", "fr")).contains("mon CV et ma lettre", ", vu sur Keejob.");
        assertThat(MailAndLetter.plainMail(VERMEG, null, "en")).contains("my CV and my cover letter").doesNotContain("seen on");
    }

    @Test
    void whatTheEmployerSaysOfItselfIsNotAClaim() {
        OfferCv.Offer offer = new OfferCv.Offer("Développeur", "I.A² Team", "Tunis", "Nous éditons un ERP et un produit SaaS en Java, avec SAML.");
        assertThat(MailAndLetter.ofTheEmployer("I.A² Team édite un produit SaaS.", "SaaS", offer, WORDS)).isTrue();
        assertThat(MailAndLetter.ofTheEmployer("Je souhaite mettre ces compétences au service de vos projets ERP.", "ERP", offer, WORDS)).isTrue();
        assertThat(MailAndLetter.ofTheEmployer("J’ai mis en place SAML pour vos clients.", "SAML", offer, WORDS)).as("said of the person").isFalse();
        assertThat(MailAndLetter.ofTheEmployer("Vos projets ERP me parlent. Mon ERP tourne encore.", "ERP", offer, WORDS)).as("one sentence is enough").isFalse();
        assertThat(MailAndLetter.ofTheEmployer("Votre produit Java m’intéresse.", "Java", offer, WORDS)).as("a skill is always checked").isFalse();
        assertThat(MailAndLetter.ofTheEmployer("Votre CRM m’intéresse.", "CRM", offer, WORDS)).as("not in the offer").isFalse();
    }

    @Test
    void aCvIsPrintedInOneLanguage() {
        JsonNode french = json("{\"header\":{\"title\":{\"fr\":\"Développeur\"}},\"summary\":{\"fr\":\"Développeur à Tunis.\",\"en\":\"Developer in Tunis.\"},\"sections\":[]}");
        assertThat(CvService.language(french, "en")).as("its title has no English: all in French").isEqualTo("fr");
        assertThat(CvService.language(french, "fr")).isEqualTo("fr");
        JsonNode both = json("{\"header\":{\"title\":\"Data Analyst\"},\"summary\":{\"fr\":\"À Tunis.\",\"en\":\"In Tunis.\"},\"sections\":[]}");
        assertThat(CvService.language(both, "en")).isEqualTo("en");
    }

    private static String mail(String fact) {
        return "Bonjour,\n\nJe réponds à votre offre de Développeur Java vue sur Keejob. " + fact + ". Mon CV et ma lettre sont joints à ce message. "
                + "Je suis disponible pour un échange quand vous le souhaitez, par téléphone ou dans vos bureaux.\n\nCordialement,";
    }

    private static String letter(String company, String fact) {
        return "Madame, Monsieur,\n\nLe poste de Développeur Java chez " + company + " demande de développer des API en Java et Spring Boot. C’est le travail que j’ai déjà fait. "
                + fact + "\n\nPendant ce stage, j’ai écrit des tests pour chaque partie du code, corrigé ce que les essais montraient, puis expliqué mes choix à "
                + "l’équipe. J’ai aussi écrit la documentation utile aux personnes qui reprennent le projet après moi.\n\nJe serais heureuse d’en parler avec vous "
                + "et de répondre à vos questions sur ce projet.\n\nCordialement,";
    }

    /** Request of 2026-12-16: a company whose offer asks for more years than the person has, in their own work, gets a spontaneous application. */
    @Test
    void aCompanyAskingForMoreYearsInTheSameWorkIsWrittenToInstead() {
        assertThat(Campaign.tooSenior(judged("Faurecia", 90, "years"))).isTrue();
        assertThat(Campaign.tooSenior(judged("Faurecia", Campaign.SENIOR_SCORE, "years"))).isTrue();
        assertThat(Campaign.tooSenior(judged("SCET Tunisie", 10, "years"))).as("another job: no").isFalse();
        assertThat(Campaign.tooSenior(judged("Oolab", 44, "level"))).as("a lead post, as before").isTrue();
        assertThat(Campaign.tooSenior(judged("Entreprise Anonyme", 90, "years"))).as("nobody to write to").isFalse();
        assertThat(Campaign.tooSenior(judged("Faurecia", 90, "place"))).isFalse();
        assertThat(Campaign.tooSenior(judged("Faurecia", 90, null))).as("an offer to answer").isFalse();
    }

    /** Seen on 2026-12-16: the backup model wrote one line per paragraph and no closing; the letter is a letter all the same. */
    @Test
    void aLetterHasItsParagraphsAndItsClosing() {
        String flat = "Madame, Monsieur,\nKartago cultive des dattes.\nJ'ai conçu une plateforme.\nJe reste à votre disposition pour un entretien.";
        String shaped = Letters.shaped(flat, false);
        assertThat(shaped.split("\\n\\s*\\n")).hasSize(5);
        assertThat(shaped).endsWith("\n\nCordialement,");
        assertThat(Letters.shaped("Dear Hiring Manager,\n\nI built it.\n\nKind regards,", true)).isEqualTo("Dear Hiring Manager,\n\nI built it.\n\nKind regards,");
        assertThat(Letters.shaped("Bonjour,\n\nJ'ai fait.\n\nCordialement", false)).as("already a letter").isEqualTo("Bonjour,\n\nJ'ai fait.\n\nCordialement");
    }

    /** Seen on 2026-12-16: « cultive », « commercialise » were taken for facts about the person in a spontaneous application. */
    @Test
    void whatTheCompanyDoesIsNotSaidOfThePerson() {
        OfferCv.Offer kds = new OfferCv.Offer("Ingénieur logiciel", "KARTAGO DATTES ET SNACKS KDS", "",
                "Kartago cultive et commercialise des dattes Deglet Nour, destinées aux particuliers et aux revendeurs en Tunisie.");
        String mail = "J'ai vu que Kartago cultive et commercialise des dattes pour les particuliers et les revendeurs. J'ai conçu une plateforme en Python.";
        for (String word : List.of("cultive", "commercialise", "particuliers", "revendeurs")) {
            assertThat(MailAndLetter.ofTheEmployer(mail, word, kds, List.of("Python"))).as(word).isTrue();
        }
        assertThat(MailAndLetter.saidOfTheCompany(Facts.norm("Chez Kartago, j'ai commercialise des dattes"), "commercialise", kds.company()))
                .as("the person speaks after the name").isFalse();
        assertThat(MailAndLetter.saidOfTheCompany(Facts.norm("J'ai commercialise des dattes"), "commercialise", kds.company())).isFalse();
        String letter = "Kartago cultive et commercialise des dattes, destinées aux particuliers et aux revendeurs en Tunisie.";
        assertThat(OfferCv.unstated(letter, json("{\"sections\":[]}"), "", "Python", kds, List.of("Python"))).as("the offer's words, said of the company").isEmpty();
        assertThat(OfferCv.unstated("J'ai commercialisé des revendeurs.", json("{\"sections\":[]}"), "", "Python", kds, List.of("Python")))
                .as("said of the person").contains("revendeurs");
    }

    private static tn.nextrole.career.search.SearchService.Judged judged(String company, int score, String reason) {
        return new tn.nextrole.career.search.SearchService.Judged(UUID.randomUUID(), List.of(), "Agent Builder", "agent builder", company, score,
                List.of(), List.of(), new tn.nextrole.career.search.OfferFilter.Verdict(reason, "", false));
    }

    private static MailAndLetter.Draft draft(String mail, String letter) {
        return MailAndLetter.read(JSON.createObjectNode().put("mail", mail).put("letter", letter), VERMEG, "Keejob", CV, WORDS, "Amira Ben Salah", FREELANCER);
    }

    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }

    /** The user, 2026-12-21: an offer seen on a job board, at a company with its own careers site, is applied to on that site. */
    @Test
    void anOfferOfACompanyWithACareersSiteIsAppliedToOnIt() {
        var withSite = new tn.nextrole.career.search.CompanyContacts.Company("alpha", "Alpha", true, null, null, null, "found",
                java.time.OffsetDateTime.now(), java.util.List.of(), "https://careers.alpha.com/");
        org.assertj.core.api.Assertions.assertThat(Campaign.applyAt("https://www.keejob.com/offres-emploi/1/", withSite, null)).isEqualTo("https://careers.alpha.com/");
        org.assertj.core.api.Assertions.assertThat(Campaign.applyAt("https://careers.alpha.com/job/7", withSite, null)).isEqualTo("https://careers.alpha.com/job/7");
        var without = new tn.nextrole.career.search.CompanyContacts.Company("beta", "Beta", true, null, null, null, "found",
                java.time.OffsetDateTime.now(), java.util.List.of(), null);
        org.assertj.core.api.Assertions.assertThat(Campaign.applyAt("https://www.keejob.com/offres-emploi/1/", without, null)).isEqualTo("https://www.keejob.com/offres-emploi/1/");
    }
}
