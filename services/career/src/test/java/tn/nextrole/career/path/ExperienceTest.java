package tn.nextrole.career.path;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.profile.Work;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Years as a freelancer and years inside a company: two figures, never one called by the other's name. */
class ExperienceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final YearMonth TODAY = YearMonth.of(2026, 12);

    /** Eight years for clients, a six-month internship, no employment: the profile of the request of 2026-12-14. */
    private static final JsonNode FREELANCER = JSON.readTree("""
            {"entries":[
              {"id":"a","kind":"job","title":"Développeur full stack freelance","org":"Clients divers","dates":"01/2019 - aujourd'hui"},
              {"id":"b","kind":"job","title":"Stagiaire développeur","org":"Vermeg","dates":"02/2026 - 07/2026"},
              {"id":"c","kind":"project","type":"client","typeSure":true,"title":"Site d'une clinique","org":"","dates":"2020 - 2022"},
              {"id":"d","kind":"project","type":"personal","typeSure":true,"title":"Jeu vidéo","dates":"2015 - 2018"}]}""");

    @Test
    void theYearsAreCountedApartAndAMonthOnlyOnce() {
        Experience.Total t = Experience.total(null, FREELANCER, TODAY);
        assertThat(t.freelance()).as("the client's project is inside the same years").isEqualTo(8.0);
        assertThat(t.company()).isZero();
        assertThat(t.internshipMonths()).isEqualTo(6);
        assertThat(t.development()).as("the internship was during the freelance years").isEqualTo(8.0);
        assertThat(t.toConfirm()).isZero();
        assertThat(t.line("fr")).contains("8 ans de développement au total, dont 0 comme salarié en entreprise et 8 ans en freelance", "6 mois de stage");
        assertThat(t.line("en")).contains("8 years of development in total: 0 employed inside a company");

        JsonNode employee = JSON.readTree("""
                {"entries":[{"id":"x","kind":"job","title":"Développeur","org":"Sofrecom","dates":"01/2024 - 12/2025"}]}""");
        Experience.Total e = Experience.total(null, employee, TODAY);
        assertThat(e.company()).isEqualTo(2.0);
        assertThat(e.toConfirm()).as("a company's name alone does not prove an employment").isEqualTo(1);
        assertThat(Experience.both(e)).isEqualTo("2 ans de développement : 2 ans en entreprise (à confirmer dans votre profil)");
        assertThat(Experience.total(null, null, TODAY)).isEqualTo(Experience.Total.NONE);
    }

    @Test
    void anotherLineOfWorkIsNotDevelopment() {
        JsonNode mixed = JSON.readTree("""
                {"entries":[
                  {"id":"a","kind":"job","title":"Développeuse Java","org":"Vermeg","type":"employment","typeSure":true,"dates":"01/2025 - 12/2025"},
                  {"id":"b","kind":"job","title":"Serveuse","org":"Café Bleu","type":"employment","typeSure":true,"dates":"01/2021 - 12/2023"}]}""");
        Experience.Total t = Experience.total(null, mixed, TODAY);
        assertThat(t.company()).isEqualTo(1.0);
        assertThat(t.elsewhere()).isEqualTo(3.0);
        assertThat(Experience.both(t)).isEqualTo("1 an de développement : 1 an en entreprise ; et 3 ans dans un autre métier");
        // Whoever does not write software has years of experience, all of them counted
        JsonNode waiter = JSON.readTree("""
                {"entries":[{"id":"b","kind":"job","title":"Serveuse","org":"Café Bleu","type":"employment","typeSure":true,"dates":"01/2021 - 12/2023"}]}""");
        assertThat(Experience.both(Experience.total(null, waiter, TODAY))).isEqualTo("3 ans d’expérience : 3 ans en entreprise");
        // What the person hid from the CV is not counted from it
        JsonNode cv = JSON.readTree("""
                {"sections":[{"id":"x","type":"jobs","title":"Expériences","items":[{"id":"h","title":"Développeur","where":"Orange","date":"2020 - 2022"}]}],
                 "hidden":{"h":true}}""");
        assertThat(Experience.total(cv, null, TODAY).development()).isZero();
    }

    @Test
    void anEntryOfTheCvAlreadyInTheProfileKeepsTheTypeThePersonGave() {
        JsonNode cv = JSON.readTree("""
                {"sections":[
                  {"id":"experience","type":"jobs","title":{"fr":"Expériences","en":"Experience"},"items":[
                    {"id":"a","title":{"fr":"Développeur full stack"},"where":"Boutique Lina","date":"01/2019 - aujourd'hui"},
                    {"id":"z","title":"Développeur web","where":"Orange","date":"01/2017 - 12/2017"}]},
                  {"id":"s2","type":"jobs","title":{"fr":"Missions freelance"},"items":[{"id":"y","title":"Application mobile","where":"Café Bleu","date":"2016"}]}]}""");
        Experience.Total t = Experience.total(cv, FREELANCER, TODAY);
        assertThat(t.freelance()).as("eight years and the six months of the CV's own section").isEqualTo(8.5);
        assertThat(t.company()).isEqualTo(1.0);
    }

    @Test
    void theOfferSaysWhereItsYearsMustHaveBeen() {
        assertThat(Experience.asked("Senior .NET", "Vous justifiez d’une expérience de 5 ans minimum en entreprise.").where()).isEqualTo("company");
        assertThat(Experience.asked("Dev", "3 years of experience working in an established engineering team").where()).isEqualTo("company");
        assertThat(Experience.asked("Dev", "5+ years of experience in enterprise-level development"))
                .isEqualTo(new Experience.Asked(5, "company"));
        assertThat(Experience.asked("Dev", "2 ans d’expérience, stages inclus").where()).isEqualTo("any");
        assertThat(Experience.asked("Dev", "Au moins 4 ans d’expérience en développement web")).isEqualTo(new Experience.Asked(4, "unsaid"));
        assertThat(Experience.asked("Dev", "Entreprise créée il y a 20 ans. Débutants acceptés.").years()).isZero();
        // A freelance mission, by its title or its words
        assertThat(Experience.asked("Développeur React Freelance", "Mission de 6 mois, 3 ans d’expérience.").where()).isEqualTo("freelance");
        assertThat(Experience.asked("Développeur Java", "Mission freelance de 3 mois en télétravail. 5 ans d’expérience.").where()).isEqualTo("freelance");
        assertThat(Experience.asked("Développeur Java", "TJM selon profil, 4 ans d’expérience.").where()).isEqualTo("freelance");
        assertThat(Experience.asked("Développeur Java", "CDI, 4 ans d’expérience. Freelances s’abstenir.").where()).isEqualTo("unsaid");
        assertThat(Experience.asked("Développeur Java", "CDI à Tunis, 4 ans d’expérience.").where()).isEqualTo("unsaid");
    }

    @Test
    void freelanceYearsCountOnlyForAFreelanceMission() {
        Experience.Total t = Experience.total(null, FREELANCER, TODAY);
        assertThat(t.besides()).as("half of the internship").isEqualTo(0.25);
        Experience.Compared inCompany = Experience.compare(t, new Experience.Asked(5, "company"));
        assertThat(inCompany.level()).isEqualTo("short");
        assertThat(inCompany.credited()).isEqualTo(0.1);
        assertThat(inCompany.note()).isEqualTo("L’offre demande 5 ans d’expérience en entreprise. Vous avez 8 ans de développement : 8 ans en freelance, "
                + "6 mois de stage, aucun emploi en entreprise. Le freelance ne compte pas pour cette offre : il compte seulement pour une mission freelance.");
        assertThat(Experience.compare(t, new Experience.Asked(3, "unsaid")).level()).as("not said where: still not freelance").isEqualTo("short");
        assertThat(Experience.compare(t, new Experience.Asked(5, "freelance")).level()).isEqualTo("ok");
        assertThat(Experience.compare(t, new Experience.Asked(5, "freelance")).credited()).isEqualTo(8.0);
        assertThat(Experience.compare(t, new Experience.Asked(5, "any")).level()).as("the offer says it takes freelance").isEqualTo("ok");
        assertThat(Experience.compare(t, new Experience.Asked(12, "freelance")).level()).isEqualTo("short");
        assertThat(t.forOffer(new Experience.Asked(3, "unsaid")).development()).isEqualTo(0.25);
        assertThat(t.forOffer(new Experience.Asked(3, "freelance"))).isEqualTo(t);
        assertThat(Experience.compare(new Experience.Total(6, 6, 0, 0, 0), new Experience.Asked(5, "company")).level()).isEqualTo("ok");
        assertThat(Experience.compare(t, Experience.Asked.NOTHING).note()).isEmpty();
    }

    @Test
    void aLetterThatCallsTheFreelanceYearsACompanyIsCaught() {
        Experience.Total t = Experience.total(null, FREELANCER, TODAY);
        assertThat(Experience.overstated("J’ai 8 ans d’expérience en entreprise. Je code en Java.", t)).containsExactly("J’ai 8 ans d’expérience en entreprise.");
        assertThat(Experience.overstated("I have 10 years of experience in web development.", t)).hasSize(1);
        assertThat(Experience.overstated("J’ai 8 ans de développement, surtout en freelance.", t)).isEmpty();
        assertThat(Experience.overstated("Votre société existe depuis 25 ans.", t)).isEmpty();
        assertThat(Experience.overstated("Je suis développeur freelance depuis 8 ans et j’ai fait un stage en entreprise.", t)).isEmpty();
        // For a job that is not a freelance mission, no year of freelance may be claimed
        Experience.Total job = t.forOffer(new Experience.Asked(3, "unsaid"));
        assertThat(Experience.overstated("J’ai 8 ans d’expérience en développement web.", job)).hasSize(1);
        assertThat(Experience.overstated("Je suis développeur freelance depuis 8 ans.", job)).hasSize(1);
    }

    @Test
    void theTypeComesFromTheWordsElseItIsToConfirm() {
        assertThat(Work.guess("job", "Développeur freelance", "", "")).isEqualTo(new Work.Guess("freelance", true));
        assertThat(Work.guess("job", "Auto-entrepreneur, sites web", "", "")).isEqualTo(new Work.Guess("freelance", true));
        assertThat(Work.guess("job", "Développeur", "Upwork", "")).isEqualTo(new Work.Guess("freelance", true));
        assertThat(Work.guess("job", "Stage PFE : plateforme RH", "Vermeg", "")).isEqualTo(new Work.Guess("internship", true));
        assertThat(Work.guess("job", "Développeur Java", "Vermeg", "")).isEqualTo(new Work.Guess("employment", false));
        assertThat(Work.guess("job", "Développeur Java", "", "")).isEqualTo(new Work.Guess("", false));
        assertThat(Work.guess("project", "Plateforme e-learning", "ESPRIT", "")).isEqualTo(new Work.Guess("academic", true));
        assertThat(Work.guess("project", "Site vitrine pour un client", "", "")).isEqualTo(new Work.Guess("client", true));
        assertThat(Work.settle("job", "freelance", true, "Développeur Java", "Vermeg", "").type()).as("the person's word wins").isEqualTo("freelance");
        assertThat(Work.settle("job", "employment", false, "Développeur freelance", "Vermeg", "").type()).as("the entry's words win over a guess")
                .isEqualTo("freelance");
        assertThat(Work.settle("job", "client", true, "Développeur", "Vermeg", "").type()).as("not a type of a job").isEqualTo("employment");
    }
}
