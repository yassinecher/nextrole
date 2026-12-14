package tn.nextrole.account.support;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.account.notify.NotifyProperties;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;

/** Help and support: the contact form, the user's requests, and the admin's answers. */
@RestController
class SupportController {

    static final String TOPIC = "account|cv|offers|practice|coaching|payment|abroad|bug|partnership|other";

    record ContactBody(
            @Email(message = "Adresse e-mail invalide.") @Size(max = 254) String email,
            @NotNull @Pattern(regexp = TOPIC, message = "Sujet inconnu.") String topic,
            @NotBlank(message = "Donnez un titre.") @Size(min = 3, max = 120, message = "Entre 3 et 120 caractères.") String subject,
            @NotBlank(message = "Écrivez votre message.") @Size(max = 4000, message = "4 000 caractères au plus.") String text,
            // A field people do not see: a robot fills it.
            @Size(max = 0) String website) {
    }

    record TextBody(@NotBlank(message = "Écrivez votre message.") @Size(max = 4000, message = "4 000 caractères au plus.") String text) {
    }

    record StatusBody(@NotNull @Pattern(regexp = "open|answered|closed") String status) {
    }

    private final SupportService support;
    private final RateLimiter limiter;
    private final NotifyProperties notify;

    SupportController(SupportService support, RateLimiter limiter, NotifyProperties notify) {
        this.support = support;
        this.limiter = limiter;
        this.notify = notify;
    }

    @GetMapping("/api/account/support/info")
    Map<String, Object> info() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("email", notify.supportEmail());
        out.put("contactEmail", notify.contactEmail());
        out.put("answerDays", 2);
        // Whether e-mails and SMS really leave (a provider is set), so the pages do not promise what does not happen.
        out.put("emailActive", "brevo".equals(notify.effective("email")));
        out.put("smsActive", "brevo".equals(notify.effective("sms")));
        return out;
    }

    /** Open to visitors: a visitor gives an e-mail; a signed-in user follows the request in « Aide ». */
    @PostMapping("/api/account/support/contact")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> contact(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ContactBody body, HttpServletRequest request) {
        UUID user = jwt == null ? null : UUID.fromString(jwt.getSubject());
        limiter.check("support:" + (user != null ? user : request.getRemoteAddr()), 5, Duration.ofHours(1));
        if (user == null && (body.email() == null || body.email().isBlank())) {
            throw ApiException.badRequest("email_needed", "Donnez votre e-mail pour recevoir la réponse.");
        }
        UUID id = support.open(user, body.email() == null ? null : body.email().strip(), body.topic(), body.subject(), body.text());
        return Map.of("id", id, "followed", user != null);
    }

    @GetMapping("/api/account/support/requests")
    List<SupportService.Request> mine(@AuthenticationPrincipal Jwt jwt) {
        return support.mine(UUID.fromString(jwt.getSubject()));
    }

    @GetMapping("/api/account/support/requests/{id}")
    SupportService.Thread thread(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return support.thread(UUID.fromString(jwt.getSubject()), id);
    }

    @PostMapping("/api/account/support/requests/{id}/messages")
    SupportService.Thread write(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody TextBody body) {
        limiter.check("support-write:" + jwt.getSubject(), 30, Duration.ofHours(1));
        return support.write(UUID.fromString(jwt.getSubject()), id, body.text());
    }

    @PostMapping("/api/account/support/requests/{id}/close")
    SupportService.Thread close(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return support.close(UUID.fromString(jwt.getSubject()), id);
    }

    // ------------------------------------------------------------------ admin

    @GetMapping("/api/account/admin/support")
    Map<String, Object> all(@RequestParam(defaultValue = "open") String status) {
        if (!status.matches("open|answered|closed|all")) {
            throw ApiException.badRequest("bad_status", "Filtre inconnu.");
        }
        return Map.of("items", support.all(status), "counts", support.counts());
    }

    @GetMapping("/api/account/admin/support/{id}")
    SupportService.Thread adminThread(@PathVariable UUID id) {
        return support.adminThread(id);
    }

    @PostMapping("/api/account/admin/support/{id}/messages")
    SupportService.Thread answer(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody TextBody body) {
        return support.answer(UUID.fromString(jwt.getSubject()), id, body.text());
    }

    @PostMapping("/api/account/admin/support/{id}/status")
    SupportService.Thread status(@PathVariable UUID id, @Valid @RequestBody StatusBody body) {
        return support.setStatus(id, body.status());
    }
}
