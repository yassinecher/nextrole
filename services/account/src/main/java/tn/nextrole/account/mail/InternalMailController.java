package tn.nextrole.account.mail;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.account.AccountProperties;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.InternalKey;

/**
 * For career only (internal key): is a person's Gmail usable, and send one mail from it (an application the person
 * approved, or that their automatic sending allows). Never the Gmail address: career does not need it.
 */
@RestController
class InternalMailController {

    record UserRequest(@NotNull UUID userId) {
    }

    record StatusView(boolean available, boolean connected, boolean broken, int sentToday, int dailyLimit) {
    }

    /** One PDF, 3 MB at most. */
    record FileBody(@NotBlank @Size(max = 160) String name, @NotBlank @Size(max = 4_400_000) String base64) {
    }

    /**
     * @param attachments      the CV, then the letter
     * @param attachmentName   with {@code attachmentBase64}: the one file of a career deployed before {@code attachments}, so
     *                         that no mail leaves without its CV while the two versions run side by side
     */
    record SendRequest(@NotNull UUID userId, @NotBlank @Size(max = 20) String purpose, @NotBlank @Size(max = 254) String to,
                       @NotBlank @Size(max = 300) String subject, @NotBlank @Size(max = 20000) String text,
                       @Size(max = GmailService.MAX_ATTACHMENTS) List<@Valid @NotNull FileBody> attachments,
                       @Size(max = 160) String attachmentName, @Size(max = 4_400_000) String attachmentBase64) {

        List<FileBody> files() {
            if (attachments != null && !attachments.isEmpty()) {
                return attachments;
            }
            return attachmentBase64 == null || attachmentBase64.isBlank() ? List.of()
                    : List.of(new FileBody(attachmentName == null || attachmentName.isBlank() ? "CV.pdf" : attachmentName, attachmentBase64));
        }
    }

    record Sent(String id) {
    }

    private final GmailService gmail;
    private final InternalKey key;

    InternalMailController(GmailService gmail, AccountProperties account) {
        this.gmail = gmail;
        this.key = new InternalKey(account.internalApiKey());
    }

    @PostMapping("/internal/gmail/status")
    StatusView status(@RequestHeader(name = InternalKey.HEADER, required = false) String presented,
                      @Valid @RequestBody UserRequest body) {
        key.require(presented);
        GmailService.Status s = gmail.status(body.userId());
        return new StatusView(s.available(), s.connected(), s.broken(), s.sentToday(), s.dailyLimit());
    }

    @PostMapping("/internal/gmail/send")
    Sent send(@RequestHeader(name = InternalKey.HEADER, required = false) String presented, @Valid @RequestBody SendRequest body) {
        key.require(presented);
        List<Mime.Attachment> files = new ArrayList<>();
        for (FileBody f : body.files()) {
            try {
                files.add(new Mime.Attachment(f.name(), "application/pdf", Base64.getDecoder().decode(f.base64())));
            } catch (IllegalArgumentException e) {
                throw ApiException.badRequest("bad_attachment", "La pièce jointe n’est pas lisible.");
            }
        }
        return new Sent(gmail.send(body.userId(), new GmailService.Mail(body.purpose(), body.to(), body.subject(), body.text(), files)));
    }
}
