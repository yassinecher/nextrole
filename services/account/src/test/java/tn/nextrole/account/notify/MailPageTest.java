package tn.nextrole.account.notify;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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
