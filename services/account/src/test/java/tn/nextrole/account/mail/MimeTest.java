package tn.nextrole.account.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The message that goes to Gmail, and the seal of the tokens. */
class MimeTest {

    private static final ZonedDateTime DATE = ZonedDateTime.of(2026, 12, 12, 9, 5, 0, 0, ZoneId.of("Africa/Tunis"));

    @Test
    void nothingWrittenByAPersonCanAddAHeader() {
        String mail = text(Mime.build("Amira\r\nBcc: spy@example.com", "amira@gmail.test", "rh@example.com", null,
                "Candidature\r\nBcc: spy@example.com\r\n\r\nX", "Bonjour\nBcc: spy@example.com", null, DATE));
        assertThat(mail.substring(0, mail.indexOf("\r\n\r\n")).split("\r\n")).noneMatch(l -> l.startsWith("Bcc"));
        assertThat(mail).contains("Subject: Candidature Bcc: spy@example.com X\r\n", "Date: Sat, 12 Dec 2026 09:05:00 +0100\r\n");
        assertThatThrownBy(() -> Mime.build("A", "amira@gmail.test", "rh@example.com\r\nBcc: x@example.com", null, "s", "t", null, DATE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void accentsAndArabicTravelAsEncodedWords() {
        String subject = "Candidature : Développeuse confirmée, équipe « données » à l’Ariana ترشح لوظيفة مطورة تطبيقات";
        String mail = text(Mime.build("Sarra Ben Saâd", "sarra@gmail.test", "rh@example.com", "sarra@example.com", subject, "é", null, DATE));
        assertThat(mail.chars().allMatch(c -> c < 128)).as("ASCII only").isTrue();
        assertThat(mail).contains("Reply-To: sarra@example.com\r\n");
        assertThat(mail.lines()).allMatch(l -> l.length() <= 100);
        String folded = mail.substring(mail.indexOf("Subject: ") + 9, mail.indexOf("\r\nContent-Type"));
        StringBuilder decoded = new StringBuilder();
        for (String word : folded.split("\r\n ")) {
            assertThat(word).startsWith("=?UTF-8?B?").endsWith("?=").hasSizeLessThanOrEqualTo(75);
            decoded.append(new String(Base64.getDecoder().decode(word.substring(10, word.length() - 2)), StandardCharsets.UTF_8));
        }
        assertThat(decoded.toString()).isEqualTo(subject);
    }

    @Test
    void theAttachmentKeepsItsName() {
        byte[] pdf = "%PDF-1.7".getBytes(StandardCharsets.US_ASCII);
        String mail = text(Mime.build("", "a@gmail.test", "rh@example.com", null, "CV", "Bonjour",
                new Mime.Attachment("CV \"Sarra\" Bensaâd.pdf", "application/pdf", pdf), DATE));
        assertThat(mail).contains("From: a@gmail.test\r\n", "filename=\"CV _Sarra_ Bensaad.pdf\"",
                "filename*=UTF-8''CV%20%22Sarra%22%20Bensa%C3%A2d.pdf", Base64.getEncoder().encodeToString(pdf));
        assertThat(mail).endsWith("--\r\n");
    }

    @Test
    void onlyPlainAddressesPass() {
        for (String ok : new String[] {"rh@example.com", "a.b+c@sub.example.tn", "x_y@a-b.example"}) {
            assertThat(Mime.validAddress(ok)).as(ok).isTrue();
        }
        for (String bad : new String[] {"rh@example", "rh@example.com,b@example.com", "<rh@example.com>", "rh @example.com", "@example.com",
                "rh@-example.com", "rh@example.com\n", "", null}) {
            assertThat(Mime.validAddress(bad)).as(String.valueOf(bad)).isFalse();
        }
    }

    @Test
    void aSealedTokenOpensOnlyForItsOwner() {
        SecretBox box = new SecretBox(Base64.getEncoder().encodeToString(new byte[32]));
        UUID owner = UUID.randomUUID();
        byte[] sealed = box.seal("1//refresh-token", owner);
        assertThat(box.open(sealed, owner)).isEqualTo("1//refresh-token");
        assertThat(box.seal("1//refresh-token", owner)).as("a new IV each time").isNotEqualTo(sealed);
        assertThatThrownBy(() -> box.open(sealed, UUID.randomUUID())).isInstanceOf(IllegalStateException.class);
        sealed[20] ^= 1;
        assertThatThrownBy(() -> box.open(sealed, owner)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SecretBox("too-short")).isInstanceOf(IllegalStateException.class);
    }

    private static String text(byte[] raw) {
        return new String(raw, StandardCharsets.US_ASCII);
    }
}
