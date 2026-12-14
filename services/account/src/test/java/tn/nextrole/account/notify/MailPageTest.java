package tn.nextrole.account.notify;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

class MailPageTest {

    private static final String SITE = "https://nextrole.example";

    @Test
    void everyTextIsEscapedAndTheLayoutFollowsTheLanguage() {
        MailPage page = MailPage.of("ar", SITE, "مرحبا <script>").line("a < b & \"c\"\nd").quote("<img src=x onerror=1>")
                .code("012345").button("فتح", "/app/offres?q=a&b=1").withChoices();
        String html = page.html();
        assertThat(html).contains("<html lang=\"ar\" dir=\"rtl\">", "text-align:right", "a &lt; b &amp; &quot;c&quot;<br>d",
                        "&lt;img src=x onerror=1&gt;", ">012345<", "href=\"https://nextrole.example/app/offres?q=a&amp;b=1\"",
                        "/notifications\"", "مرحبا &lt;script&gt;")
                .doesNotContain("<script>", "<img src=x", "%s", "%1$s");
        assertThat(page.text()).contains("012345", "> <img src=x onerror=1>", "فتح : https://nextrole.example/app/offres?q=a&b=1");
        // An unknown language reads left to right, in French.
        assertThat(MailPage.of(null, SITE, "Bonjour").html()).contains("lang=\"fr\" dir=\"ltr\"", "Votre prochain poste")
                .doesNotContain("Choisir mes e-mails");
    }

    @Test
    void theReportNamesEachApplicationAndItsOffer() {
        var rows = JsonMapper.shared().readTree("""
                [{"title":"Développeur Java","company":"Vermeg <b>","status":"sent","at":"2026-12-14T09:40:00+01:00","to":"rh@vermeg.test",
                  "url":"https://jobs.test/1?a=1&b=2","cv":"tailored","version":3,"letter":true},
                 {"title":"Développeur .NET","company":"","status":"planned","at":"2026-12-15T14:05:00+01:00","to":"jobs@steel.test",
                  "url":"javascript:alert(1)","cv":"main","version":2,"letter":false},
                 {"title":"DevOps","company":"Cloud Sud","status":"failed","at":"2026-12-14T10:10:00+01:00","to":"rh@cloud.test","url":null,"cv":"file","letter":true},
                 {"title":"QA","company":"Test Nord","status":"site","at":"2026-12-14T11:00:00+01:00","to":"","url":"https://jobs.test/4","cv":"","letter":true},
                 {"title":"?","company":"?","status":"unknown"}, "x"]""");
        MailPage page = MailPage.of("fr", SITE, "Vos candidatures du jour").line("Candidatures envoyées : 2.");
        ApplicationsReport.fill(page, "fr", rows);
        assertThat(page.html()).contains("Envoyées (2)", "À vérifier (1)", "En attente (1)", "Développeur Java · Vermeg &lt;b&gt;",
                        "Envoyée le 14/12 à 09:40 à rh@vermeg.test", "CV adapté à l’offre (depuis la version 3) et lettre de motivation",
                        "href=\"https://jobs.test/1?a=1&amp;b=2\"", "Part le 15/12 à 14:05 à jobs@steel.test", "Votre CV en PDF et lettre de motivation",
                        "Vous avez postulé sur le site de l’offre le 14/12 à 11:00")
                .doesNotContain("javascript:", "unknown", "<b>", "{at}", "{to}", "{n}");
        assertThat(page.text()).contains("- Développeur Java · Vermeg <b>\n  Envoyée le 14/12 à 09:40 à rh@vermeg.test", "  https://jobs.test/1?a=1&b=2");
        for (String language : new String[] {"ar", "en"}) {
            MailPage other = MailPage.of(language, SITE, "x");
            ApplicationsReport.fill(other, language, rows);
            assertThat(other.text()).contains("rh@vermeg.test", "14/12").doesNotContain("{at}", "{to}", "{n}", "null");
        }
        MailPage none = MailPage.of("fr", SITE, "x");
        ApplicationsReport.fill(none, "fr", null);
        ApplicationsReport.fill(none, "fr", JsonMapper.shared().readTree("[]"));
        assertThat(none.text()).isEqualTo(MailPage.of("fr", SITE, "x").text());
    }

    @ParameterizedTest
    @CsvSource({"sami@gmail.com,true", "a.b+c@mail.ens.tn,true", "x@poste.dev,true", "contact@examples.com,true", "x@nextrole.test,false",
            "x@example.com,false", "x@mail.example.org,false", "x@site.example,false", "x@localhost,false", "x@nextrole.local,false",
            "pas-un-email,false", "'a b@gmail.com',false"})
    void nothingLeavesForAnAddressThatReceivesNothing(String address, boolean deliverable) {
        NotifyProperties properties = new NotifyProperties("brevo", "off", "key", "http://localhost:1/v3", "n@nextrole.example", "nextrole",
                "nextrole", SITE, null, null, 300, true);
        assertThat(new Mailer(properties, null, null).deliverable(address)).isEqualTo(deliverable);
    }
}
