package tn.nextrole.career.search;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The filters' facts come from what the offer states, never from a guess. */
class OfferFactsTest {

    @Test
    void theCountryIsThePlaceTheSiteGives() {
        assertThat(OfferFacts.country("Lyon, Auvergne-Rhône-Alpes, France", "world")).isEqualTo("FR");
        assertThat(OfferFacts.country("Tunis, Tunisia", "world")).isEqualTo("TN");
        assertThat(OfferFacts.country("Dubai, United Arab Emirates", "world")).isEqualTo("AE");
        assertThat(OfferFacts.country("Montréal, QC", "world")).isEqualTo("CA");
        // The Tunisian zone with no place: Tunisia; a world offer with no known place: not stated
        assertThat(OfferFacts.country("", "tunisia")).isEqualTo("TN");
        assertThat(OfferFacts.country("Remote", "world")).isNull();
    }

    @Test
    void onlyWhatTheTextSaysPlainly() {
        OfferFacts.Facts f = OfferFacts.read("Développeur Java",
                "Nous cherchons un développeur avec au moins 3 ans d'expérience en Java. Poste hybride : 2 jours de télétravail. "
                        + "Salaire : 2 500 DT net par mois. Aide au déménagement possible. Nous ne pouvons pas sponsoriser de visa.",
                "Tunis", "tunisia", false);
        assertThat(f.country()).isEqualTo("TN");
        assertThat(f.mode()).isEqualTo("hybrid");
        assertThat(f.minYears()).isEqualTo(3);
        assertThat(f.salary()).isEqualTo("2 500 DT");
        assertThat(f.language()).isEqualTo("fr");
        assertThat(f.relocation()).isTrue();
        assertThat(f.sponsorship()).isFalse();

        OfferFacts.Facts en = OfferFacts.read("Backend Engineer",
                "We are looking for an engineer with 5+ years of experience. Visa sponsorship and relocation package provided. "
                        + "You will join our team and work with the platform.", "Berlin, Germany", "world", true);
        assertThat(en.country()).isEqualTo("DE");
        assertThat(en.mode()).isEqualTo("remote");
        assertThat(en.minYears()).isEqualTo(5);
        assertThat(en.language()).isEqualTo("en");
        assertThat(en.sponsorship()).isTrue();
        assertThat(en.relocation()).isTrue();

        // Nothing stated: nothing shown
        OfferFacts.Facts none = OfferFacts.read("Comptable", "Rejoignez notre équipe pour la comptabilité de la société.", "", "world", false);
        assertThat(none.mode()).isNull();
        assertThat(none.minYears()).isNull();
        assertThat(none.salary()).isNull();
        assertThat(none.sponsorship()).isNull();
        assertThat(none.relocation()).isFalse();
        // A number that is not pay (a team of 2000 people, a date) is not a salary
        assertThat(OfferFacts.read("Ingénieur", "Groupe de 2000 collaborateurs, créé en 1998.", "", "tunisia", false).salary()).isNull();
        // « présentiel » is on-site
        assertThat(OfferFacts.read("Technicien", "Poste en présentiel à Sfax.", "Sfax", "tunisia", false).mode()).isEqualTo("onsite");
    }
}
