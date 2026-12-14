package tn.nextrole.account.mail;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Base64;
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

    /** @param attachmentBase64 one PDF, 3 MB at most */
    record SendRequest(@NotNull UUID userId, @NotBlank @Size(max = 20) String purpose, @NotBlank @Size(max = 254) String to,
                       @NotBlank @Size(max = 300) String subject, @NotBlank @Size(max = 20000) String text,
                       @Size(max = 160) String attachmentName, @Size(max = 4_400_000) String attachmentBase64) {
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
        Mime.Attachment attachment = null;
        if (body.attachmentBase64() != null && !body.attachmentBase64().isBlank()) {
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(body.attachmentBase64());
            } catch (IllegalArgumentException e) {
                throw ApiException.badRequest("bad_attachment", "La pièce jointe n’est pas lisible.");
            }
            String name = body.attachmentName() == null || body.attachmentName().isBlank() ? "CV.pdf" : body.attachmentName();
            attachment = new Mime.Attachment(name, "application/pdf", bytes);
        }
        return new Sent(gmail.send(body.userId(),
                new GmailService.Mail(body.purpose(), body.to(), body.subject(), body.text(), attachment)));
    }
}
