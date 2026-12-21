package tn.nextrole.career.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Who gets a mail and who never does: the address of an offer, those of a company's own pages, and the company they belong to. */
class CompanyContactsTest {

    @Test
    void theAddressIsTheOneTheOfferGivesForApplications() {
        assertThat(address("Envoyez votre CV à Recrutement@Alpha.test avant vendredi.")).isEqualTo("recrutement@alpha.test");
        assertThat(address("Sans adresse : postulez sur notre site.")).isNull();
        // Addresses that take no application are passed over, the next one counts
        for (String refused : new String[] {"noreply@alpha.test", "no-reply@alpha.test", "ne-pas-repondre@alpha.test", "dpo@alpha.test",
                "privacy@alpha.test", "press@alpha.test", "abuse@alpha.test", "accommodation@alpha.test", "support@alpha.test",
                "donnees-personnelles@alpha.test", "unsubscribe@alpha.test"}) {
            assertThat(address("Contact : " + refused)).as(refused).isNull();
            assertThat(address("Contact : " + refused + " ou rh@alpha.test")).as(refused).isEqualTo("rh@alpha.test");
        }
        assertThat(address("pressing@alpha.test")).as("not « press »").isEqualTo("pressing@alpha.test");
        // The job board's own address is not the employer's
        assertThat(address("contact@keejob.com")).isNull();
        // What the site gives first
        assertThat(CompanyContacts.address(job("a@alpha.test", "jobs@beta.test"))).isEqualTo("jobs@beta.test");
    }

    @Test
    void aMailLeavesAloneOnlyToAnAddressThatIsClearlyForApplications() {
        for (String sure : new String[] {"rh@alpha.test", "drh@alpha.test", "hr.tunis@alpha.test", "recrutement@alpha.test", "jobs@alpha.test",
                "careers@alpha.test", "cv@alpha.test", "talents@alpha.test", "candidature-it@alpha.test", "stage2026@alpha.test"}) {
            assertThat(sure("Écrivez à " + sure, sure)).as(sure).isTrue();
        }
        assertThat(sure("Nos bureaux sont à Tunis. Contact : info@alpha.test", "info@alpha.test")).isFalse();
        assertThat(sure("Merci d’envoyer votre CV à info@alpha.test", "info@alpha.test")).isTrue();
        assertThat(sure("Please apply by writing to amira@alpha.test", "amira@alpha.test")).isTrue();
        assertThat(sure("Contact : chris@alpha.test", "chris@alpha.test")).as("« hr » inside a name").isFalse();
        assertThat(sure("Envoyez votre CV. " + "x ".repeat(150) + "Presse : info@alpha.test", "info@alpha.test")).as("too far").isFalse();
    }

    @Test
    void oneCompanyWhateverItsLegalForm() {
        assertThat(Companies.key("Alpha Solutions SARL")).isEqualTo(Companies.key("ALPHA SOLUTIONS Tunisie")).isEqualTo("alpha solutions");
        assertThat(Companies.key("Société Alpha Solutions S.A.")).isEqualTo("alpha solutions");
        assertThat(Companies.key("Tunisie Telecom")).isEqualTo("tunisie telecom");
        assertThat(Companies.key("Alpha")).isNotEqualTo(Companies.key("Alphabet"));
        assertThat(Companies.key(null)).isEmpty();
        assertThat(Companies.named(Companies.key("Entreprise Anonyme"))).isFalse();
        assertThat(Companies.named(Companies.key("Confidentiel"))).isFalse();
        assertThat(Companies.named(Companies.key("Vermeg"))).isTrue();
    }

    @Test
    void aPageGivesTheAddressesOfARoleNeverThoseOfAPerson() {
        String page = """
                <html><body><script>var x = "hidden@alpha.com";</script><!-- rh-old@alpha.com -->
                <p>Contact : <a href="mailto:contact@alpha.com">contact@alpha.com</a></p>
                <p>Pour postuler, envoyez votre CV à recrutement@alpha.com</p>
                <p>Amira Ben Salah, directrice : amira.bensalah@alpha.com</p>
                <p>Notre agence web : info@agence-web.com, logo@2x.png</p></body></html>""";
        assertThat(ContactPages.addresses(page, "www.alpha.com", false)).containsExactly(
                new ContactPages.Address("recrutement@alpha.com", "recruitment"), new ContactPages.Address("contact@alpha.com", "general"));
        // On the careers page, a general address that asks for the CV takes applications
        assertThat(ContactPages.addresses("<p>Envoyez votre candidature à contact@alpha.com</p>", "alpha.com", true))
                .containsExactly(new ContactPages.Address("contact@alpha.com", "recruitment"));
        assertThat(ContactPages.addresses("<p>recrutement[at]alpha.com</p>", "alpha.com", true)).as("hidden from robots: left alone").isEmpty();
    }

    @Test
    void anotherSiteGivesTheCompanysOwnAddressOnly() {
        String result = "RED TIC recrute : rh@redtic.com.tn, redtic.recrutement@gmail.com ; l’annuaire : contact@annuaire.tn ; Sami Ben Ali : sami@redtic.com.tn ; autre@gmail.com";
        assertThat(ContactPages.mentioned(result, "red tic", "redtic.com.tn")).containsExactlyInAnyOrder(
                new ContactPages.Address("rh@redtic.com.tn", "recruitment"), new ContactPages.Address("redtic.recrutement@gmail.com", "recruitment"));
        assertThat(ContactPages.mentioned("Écrivez à rh@autre-societe.tn", "red tic", "redtic.com.tn")).as("another company's").isEmpty();
        assertThat(ContactPages.mentioned("recrutement@redtic.tn", "red tic", "")).as("no site known: a domain with its name").hasSize(1);
    }

    @Test
    void theSearchResultsOfEachProvider() {
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        assertThat(WebSearch.read("tavily", json.readTree("{\"results\":[{\"url\":\"https://redtic.tn/contact\",\"title\":\"RED <b>TIC</b>\",\"content\":\"rh@redtic.tn\"},{\"url\":\"ftp://x\"}]}")))
                .containsExactly(new WebSearch.Hit("https://redtic.tn/contact", "RED TIC", "rh@redtic.tn"));
        assertThat(WebSearch.read("brave", json.readTree("{\"web\":{\"results\":[{\"url\":\"https://redtic.tn\",\"title\":\"RED TIC\",\"description\":\"Logiciels\"}]}}"))).hasSize(1);
        assertThat(WebSearch.read("apify", json.readTree("[{\"organicResults\":[{\"url\":\"https://redtic.tn\",\"title\":\"RED TIC\",\"description\":\"Logiciels\"}]}]"))).hasSize(1);
        assertThat(WebSearch.read("tavily", json.readTree("{\"error\":\"quota\"}"))).isEmpty();
    }

    @Test
    void theMonthsSearchesAreSpreadAndTheNightLeavesSomeToPeople() {
        java.time.LocalDate first = java.time.LocalDate.of(2026, 12, 1);
        assertThat(WebSearch.allowed(900, first, true)).isEqualTo(19);
        assertThat(WebSearch.allowed(900, first, false)).isEqualTo(319);
        assertThat(WebSearch.allowed(900, first.withDayOfMonth(31), true)).as("a third is never taken by the night").isEqualTo(600);
        assertThat(WebSearch.allowed(900, first.withDayOfMonth(31), false)).isEqualTo(900);
        assertThat(WebSearch.allowed(1000, java.time.LocalDate.of(2027, 2, 28), false)).as("never more than the month's number").isEqualTo(1000);
        assertThat(WebSearch.allowed(0, first, false)).isZero();
    }

    @Test
    void aCompanysProfileSaysOnlyWhatItsPagesSay() {
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        String pages = "RED TIC développe des applications avec .NET et Angular pour les banques, dont Megara Titres. Métiers : Ingénieur Full Stack, Chef de projet.";
        CompanyReader.Profile p = CompanyReader.check(json.readTree("""
                {"industry":"Logiciels pour les banques","about":"RED TIC développe des applications pour les banques.",
                 "technologies":["Angular",".NET","Kubernetes","Megara Titres"],"roles":["Ingénieur Full Stack","Data Scientist"]}"""), pages, "RED TIC", List.of("https://redtic.tn"));
        assertThat(p.technologies()).as("neither a foreign tool nor its own product").contains("Angular", ".NET").doesNotContain("Kubernetes", "Megara Titres");
        assertThat(p.roles()).containsExactly("Ingénieur Full Stack");
        assertThat(p.about()).isEqualTo("RED TIC développe des applications pour les banques.");
        assertThat(CompanyReader.check(json.readTree("{\"about\":\"RED TIC a 300 clients et utilise Kubernetes.\"}"), pages, "RED TIC", List.of()).about()).as("a foreign fact").isEmpty();
        assertThat(CompanyReader.check(null, pages, "RED TIC", List.of()).technologies()).as("without the AI").contains("Angular");
        assertThat(ContactPages.activity("<a href='/nos-services'>Nos services</a><a href='/a-propos'>À propos</a><a href='/mentions-legales'>Mentions</a>"
                + "<a href='https://facebook.com/redtic'>Nos services</a>", "https://redtic.tn/", 4)).containsExactly("https://redtic.tn/a-propos", "https://redtic.tn/nos-services");
    }

    @Test
    void theCareersPageIsOpenedFirstAndOnlyOnTheCompanysOwnSite() {
        String home = """
                <a href="/produits">Produits</a> <a href="/contactez-nous">Contact</a> <a href="https://www.linkedin.com/company/alpha/jobs">Jobs</a>
                <a href="/fr/carrieres?utm_source=x">Rejoignez-nous</a> <a href="https://careers.alpha.com.tn/offres">Nos offres d’emploi</a>""";
        assertThat(ContactPages.links(home, "https://www.alpha.com.tn/", 5))
                .containsExactly("https://www.alpha.com.tn/fr/carrieres", "https://careers.alpha.com.tn/offres", "https://www.alpha.com.tn/contactez-nous");

        assertThat(ContactPages.officialSite("Voir https://www.facebook.com/vermeg et https://www.vermeg.com/careers", "vermeg")).isEqualTo("https://www.vermeg.com/");
        assertThat(ContactPages.officialSite("Voir https://forms.gle/abc", "vermeg")).isNull();
        assertThat(ContactPages.belongs("gmail.com", "alpha")).isFalse();
        assertThat(ContactPages.registered("careers.vermeg.com.tn")).isEqualTo("vermeg.com.tn");
        assertThat(ContactPages.names("<title>Alpha Solutions | Accueil</title><p>Tunis</p>", "alpha solutions")).isTrue();
        assertThat(ContactPages.names("<title>Domaine à vendre</title>", "alpha solutions")).isFalse();
        assertThat(ContactPages.tunisian("<p>Les Berges du Lac, Tunis</p>")).isTrue();
    }

    @Test
    void theOpeningHoursAreThoseTheSiteStatesAsData() {
        assertThat(String.valueOf(ContactPages.hours("<script type=\"application/ld+json\">{\"@type\":\"Organization\",\"openingHours\":[\"Mo-Fr 08:30-17:30\"]}</script>")))
                .isEqualTo("{\"days\":[1,2,3,4,5],\"from\":\"08:30\",\"to\":\"17:30\"}");
        assertThat(String.valueOf(ContactPages.hours("""
                <script type="application/ld+json">{"@graph":[{"@type":"LocalBusiness","openingHoursSpecification":[
                  {"dayOfWeek":["https://schema.org/Monday","Saturday"],"opens":"9:00","closes":"13:00"}]}]}</script>""")))
                .isEqualTo("{\"days\":[1,6],\"from\":\"09:00\",\"to\":\"13:00\"}");
        assertThat(ContactPages.hours("<p>Ouvert de 8h à 17h</p>")).isNull();
    }

    @Test
    void theBestAddressIsForRecruitmentAndNeverOneThatRefusedAMail() {
        var general = contact("contact@alpha.com", "general", "site", "published");
        var toCheck = contact("rh@alpha.com", "recruitment", "site", "to_check");
        var refused = contact("jobs@alpha.com", "recruitment", "offer", "refused");
        var sure = contact("recrutement@alpha.com", "recruitment", "site", "published");
        assertThat(company(general, toCheck, refused).best()).as("a sure page before a better name").isEqualTo(general);
        assertThat(company(general, toCheck, refused, sure).best()).isEqualTo(sure);
        assertThat(company(refused).best()).isNull();
        assertThat(company(general, sure).without(Set.of("recrutement@alpha.com")).best()).isEqualTo(general);
        // A general mailbox only a web search gave (the parent group's, abroad): the offer's own « Postuler » instead
        var groupAbroad = contact("contact@alpha-group.com", "general", "web", "to_check");
        assertThat(company(groupAbroad).best()).isNull();
        assertThat(company(groupAbroad, toCheck).best()).isEqualTo(toCheck);
        assertThat(company(groupAbroad).at("contact@alpha-group.com").best()).as("the person's own choice").isNotNull();
    }

    /** Diagnosis of 2026-12-21: a Keejob offer was mailed to inforecruteur@keejob.com, the board's own address. */
    @Test
    void aJobBoardIsNeverTheEmployer() {
        assertThat(Companies.named(Companies.key("KEEJOB"))).isFalse();
        assertThat(Companies.named(Companies.key("Tanitjobs"))).isFalse();
        assertThat(Companies.named(Companies.key("Vermeg"))).isTrue();
        assertThat(Companies.boardAddress("inforecruteur@keejob.com")).isTrue();
        assertThat(Companies.boardAddress("jobs@linkedin.com")).isTrue();
        assertThat(Companies.boardAddress("rh@vermeg.com")).isFalse();
        assertThat(Companies.boardPage("https://www.keejob.com/offres-emploi/251190/")).isTrue();
        assertThat(Companies.boardPage("https://careers.dxc.com/")).isFalse();
    }

    /** The user, 2026-12-21: a company with its own careers site (careers.dxc.com) takes its applications there, not by mail. */
    @Test
    void aCompanyWithItsOwnCareersSiteIsAppliedToThere() {
        var sure = contact("recrutement@alpha.com", "recruitment", "site", "published");
        var withSite = new CompanyContacts.Company("alpha", "Alpha", true, null, null, null, "found", OffsetDateTime.now(), List.of(sure),
                "https://careers.alpha.com/");
        assertThat(withSite.best()).isNull();
        assertThat(withSite.at("rh@alpha.com").best()).as("an address the person gave stays theirs").isNotNull();
    }

    private static CompanyContacts.Company company(CompanyContacts.Contact... contacts) {
        return new CompanyContacts.Company("alpha", "Alpha", true, null, null, null, "found", OffsetDateTime.now(), List.of(contacts), null);
    }

    private static CompanyContacts.Contact contact(String email, String kind, String source, String status) {
        return new CompanyContacts.Contact(email, kind, source, "https://alpha.com/", status, OffsetDateTime.now());
    }

    private static String address(String description) {
        return CompanyContacts.address(job(description, null));
    }

    private static boolean sure(String description, String address) {
        return CompanyContacts.clearlyForApplications(job(description, null), address);
    }

    private static JobRepository.Job job(String description, String applyEmail) {
        return new JobRepository.Job(UUID.randomUUID(), "k", "Keejob", "tunisia", "Développeur", "Alpha", "Tunis", "https://x.test",
                description, "", false, applyEmail, null, null, OffsetDateTime.now());
    }
}
