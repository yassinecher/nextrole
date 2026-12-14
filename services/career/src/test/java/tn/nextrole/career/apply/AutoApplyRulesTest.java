package tn.nextrole.career.apply;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.apply.AutoApplyRepository.Row;
import tn.nextrole.career.apply.AutoApplyRepository.Settings;
import tn.nextrole.career.search.JobRepository;

/** Who gets a mail, who never does, and when the next search comes. */
class AutoApplyRulesTest {

    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");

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
        assertThat(AutoApplyService.address(job("a@alpha.test", "jobs@beta.test"))).isEqualTo("jobs@beta.test");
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
        assertThat(AutoApplyService.companyKey("Alpha Solutions SARL")).isEqualTo(AutoApplyService.companyKey("ALPHA SOLUTIONS Tunisie"));
        assertThat(AutoApplyService.companyKey("Société Alpha Solutions S.A.")).contains("alpha solutions");
        assertThat(AutoApplyService.companyKey("Alpha")).isNotEqualTo(AutoApplyService.companyKey("Alphabet"));
        assertThat(AutoApplyService.companyKey(null)).isEmpty();
    }

    @Test
    void whatThePersonTypesIsCleaned() {
        assertThat(AutoApplyService.words(List.of("  Développeur   Java ", "developpeur java", "x", "", "Data\nAnalyst"), 8))
                .containsExactly("Développeur Java", "Data Analyst");
        assertThat(AutoApplyService.words(List.of("aa", "bb", "cc"), 2)).containsExactly("aa", "bb");
        assertThat(AutoApplyService.words(List.of("y".repeat(200)), 2).getFirst()).hasSize(60);
        assertThat(AutoApplyController.fileName("C:\\Docs\\CV <Amira>.PDF")).isEqualTo("CV Amira.pdf");
        assertThat(AutoApplyController.fileName("../../etc/passwd")).isEqualTo("passwd.pdf");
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
        Settings s = new Settings(enabled, "review", 3, 9, "tunisia", true, List.of("Java"), List.of(), List.of(), "offer");
        return new Row(UUID.randomUUID(), s, "CV.pdf", 1, null, null, lastRunOn, null, null);
    }

    private static String address(String description) {
        return AutoApplyService.address(job(description, null));
    }

    private static boolean sure(String description, String address) {
        return AutoApplyService.clearlyForApplications(job(description, null), address);
    }

    private static JobRepository.Job job(String description, String applyEmail) {
        return new JobRepository.Job(UUID.randomUUID(), "k", "Keejob", "tunisia", "Développeur", "Alpha", "Tunis", "https://x.test",
                description, "", false, applyEmail, null, null, OffsetDateTime.now());
    }
}
