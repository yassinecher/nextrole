package tn.nextrole.career.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.apply.Facts;

/** Each reason that leaves an offer out of « Candidatures automatiques », and what must not leave it out. */
class OfferFilterTest {

    private static final OfferFilter.Wants ME = new OfferFilter.Wants("tunisia", List.of("Développeur Full Stack", "Développeur Java", "QA Automation Engineer"),
            List.of("Commercial"), List.of("Tunis"), List.of("cdi", "cdd"), List.of(), "any", 1, 1, Set.of());
    private static final String CV = "java spring boot angular postgresql docker git rest sql junit";

    @Test
    void aStudentOfferNeverPassesUnlessAskedFor() {
        assertThat(reason(ME, "Stage PFE - Développeur Java", "", "Java")).isEqualTo("student");
        assertThat(reason(ME, "Développeur Java (Internship)", "", "Java")).isEqualTo("student");
        assertThat(reason(ME, "Développeur Java", "INTERN", "Java")).isEqualTo("student");
        assertThat(reason(ME, "Développeur Java en alternance", "", "Java")).isEqualTo("student");
        assertThat(reason(ME, "Développeur Java", "", "Dans le cadre d'un stage de fin d'études, vous développez en Java.")).isEqualTo("student");
        // « PFE27 - AI-Powered Test Automation » (the user, 2026-12-21): the year glued to the word
        assertThat(reason(ME, "PFE27 - AI-Powered Test Automation system H/F", "Full-time", "Python")).isEqualTo("student");
        assertThat(reason(ME, "PFE27- Développeur Java H/F", "", "Java")).isEqualTo("student");
        assertThat(reason(ME, "Développeur Java", "", "Nous recherchons un stagiaire pour notre API Java.")).isEqualTo("student");

        // What only mentions an internship is a job
        assertThat(reason(ME, "Développeur Java", "CDI", "Java. Vous avez une première expérience. " + "x ".repeat(300)
                + "Stage de fin d'études inclus dans l'expérience.")).isNull();
        assertThat(reason(ME, "Développeur Java", "SIVP, CDI", "Java")).isNull();

        OfferFilter.Wants student = new OfferFilter.Wants("tunisia", ME.jobs(), List.of(), List.of(), List.of("stage"), List.of(), "any", 0, 0, Set.of());
        assertThat(reason(student, "Stage PFE - Développeur Java", "stage", "Java")).isNull();
    }

    @Test
    void aLeadOrSeniorPostWithoutTheYearsIsLeftForASpontaneousApplication() {
        assertThat(reason(ME, "Développeur Java - Lead Technique", "", "Java")).isEqualTo("level");
        assertThat(reason(ME, "Développeur Java Senior", "", "Java")).isEqualTo("level");
        assertThat(check(ME, "Développeur Java Senior", "", "Java", "Tunis", false).detail()).contains("candidature spontanée");
        assertThat(reason(ME, "Développeur Java Medium/Senior", "", "Java")).as("a medium post takes them").isNull();
        assertThat(reason(ME, "Développeur Java", "", "Java")).isNull();
        OfferFilter.Wants years = new OfferFilter.Wants("tunisia", ME.jobs(), List.of(), List.of(), List.of(), List.of(), "any", 6, 6, Set.of());
        assertThat(reason(years, "Développeur Java - Lead Technique", "", "Java")).isNull();
    }

    @Test
    void theTitleMustBeOneOfTheJobsOrTheContentClearlyTheirs() {
        assertThat(reason(ME, "Développeur JavaScript", "", "JavaScript")).isEqualTo("title");
        assertThat(reason(ME, "Commercial terrain", "", "vente")).as("not one of the jobs: the first reason").isEqualTo("title");
        assertThat(reason(ME, "Développeur Java - Commerciale sédentaire", "", "Java")).isEqualTo("title_excluded");
        assertThat(reason(ME, "Ingénieur informatique", "", "Word et Excel.")).isEqualTo("title");
        OfferFilter.Verdict generic = check(ME, "Ingénieur informatique", "", "Java, Spring Boot, Angular et Docker, avec Git.", "Tunis", false);
        assertThat(generic.ok()).as("the content says it").isTrue();
        assertThat(generic.byText()).isTrue();
        assertThat(reason(ME, "QA Automation Engineer", "", "Java, JUnit, SQL")).isNull();
    }

    @Test
    void theContractTheHoursAndTheModeAreReadInTheText() {
        assertThat(reason(ME, "Développeur Java", "Freelance", "Java")).isEqualTo("contract");
        assertThat(reason(ME, "Développeur Java", "", "Java")).as("an offer that does not say passes").isNull();

        OfferFilter.Wants full = wants(List.of(), "full");
        assertThat(reason(full, "Développeur Java", "", "Java, poste à temps partiel")).isEqualTo("hours");
        assertThat(reason(full, "Développeur Java", "PART_TIME, FULL_TIME", "Java")).isNull();
        assertThat(reason(wants(List.of(), "part"), "Développeur Java", "", "Java")).isEqualTo("hours");

        OfferFilter.Wants remote = wants(List.of("remote", "hybrid"), "any");
        assertThat(check(remote, "Développeur Java", "", "Java", "Tunis", false).detail()).isEqualTo("L’offre ne parle pas de télétravail.");
        assertThat(check(remote, "Développeur Java", "", "Java, mode hybride", "Tunis", false).ok()).isTrue();
        assertThat(check(remote, "Développeur Java", "", "Java", "Tunis", true).ok()).isTrue();
        assertThat(check(wants(List.of("onsite"), "any"), "Développeur Java", "", "Java", "Tunis", true).reason()).isEqualTo("mode");
    }

    @Test
    void thePlaceTheYearsAndTheLanguageAreReasonsToo() {
        assertThat(check(ME, "Développeur Java", "", "Java", "Sfax", false).detail()).isEqualTo("Lieu : Sfax.");
        assertThat(check(ME, "Développeur Java", "", "Java", "Ariana, Tunisie", false).ok()).as("the same urban area").isTrue();
        assertThat(check(ME, "Développeur Java", "", "Java", "Tunisie", false).ok()).as("no city given").isTrue();
        assertThat(check(ME, "Développeur Java", "", "Java", "Sfax", true).ok()).as("remote").isTrue();

        assertThat(check(ME, "Développeur Java", "", "Java, 5 ans d'expérience exigés", "Tunis", false).detail())
                .isEqualTo("L’offre demande 5 ans d’expérience, votre parcours en montre 1.");
        assertThat(reason(ME, "Développeur Java", "", "Java, 3 ans d'expérience")).isNull();

        assertThat(reason(ME, "Développeur Java", "", "Java. Allemand courant exigé.")).isEqualTo("language");
        assertThat(reason(ME, "Développeur Java", "", "Java. L'allemand serait un plus apprécié.")).isNull();
        assertThat(reason(ME, "Développeur Java", "", "Java. Anglais courant exigé.")).isNull();
        assertThat(OfferFilter.spoken("Langues : Français, Allemand (B2)")).containsExactly("allemand");
    }

    @Test
    void tooFewSkillsIsSaidWithTheCount() {
        OfferFilter.Verdict v = check(ME, "Développeur Full Stack", "", "PHP, Laravel, Vue.js, MySQL, Docker et AWS", "Tunis", false);
        assertThat(v.reason()).isEqualTo("skills");
        assertThat(v.detail()).isEqualTo("Vous montrez 1 compétence sur 6 citées.");
    }

    private static OfferFilter.Wants wants(List<String> modes, String hours) {
        return new OfferFilter.Wants("tunisia", ME.jobs(), List.of(), List.of(), List.of(), modes, hours, 1, 1, Set.of());
    }

    private static String reason(OfferFilter.Wants w, String title, String type, String text) {
        return check(w, title, type, text, "Tunis", false).reason();
    }

    private static OfferFilter.Verdict check(OfferFilter.Wants w, String title, String type, String text, String place, boolean remote) {
        Facts.Offer offer = Facts.offer(title, text);
        Facts.Match m = Facts.match(offer, title, Facts.norm(CV), w.jobs(), Facts.terms(Facts.vocabulary(List.of())));
        return OfferFilter.check(w, new OfferFilter.Seen(title, type, "tunisia", Text.contracts(type, title, text), remote,
                OfferFacts.read(title, text, place, "tunisia", remote), offer.text(), place, m));
    }
}
