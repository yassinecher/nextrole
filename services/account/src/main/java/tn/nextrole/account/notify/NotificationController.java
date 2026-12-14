package tn.nextrole.account.notify;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tn.nextrole.platform.web.RateLimiter;
import tools.jackson.databind.JsonNode;

/** §7: the user's notifications and choices; the admin's view of the providers. */
@RestController
class NotificationController {

    record PrefsBody(boolean email, boolean sms, @Size(max = 24) String phone,
                     @Pattern(regexp = "fr|ar|en", message = "Langue inconnue.") String language,
                     @Size(max = 10) List<@Pattern(regexp = "[a-z_]{3,40}") String> muted) {
    }

    private final Notifier notifier;
    private final RateLimiter limiter;

    NotificationController(Notifier notifier, RateLimiter limiter) {
        this.notifier = notifier;
        this.limiter = limiter;
    }

    private static UUID me(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }

    @GetMapping("/api/account/notifications")
    Notifier.Inbox inbox(@AuthenticationPrincipal Jwt jwt) {
        return notifier.inbox(me(jwt));
    }

    /** Cheap, for the bell (read every minute by the web app). */
    @GetMapping("/api/account/notifications/unread")
    Map<String, Long> unread(@AuthenticationPrincipal Jwt jwt) {
        return Map.of("unread", notifier.unread(me(jwt)));
    }

    @PostMapping("/api/account/notifications/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        notifier.read(me(jwt), id);
    }

    @PostMapping("/api/account/notifications/read-all")
    Map<String, Integer> readAll(@AuthenticationPrincipal Jwt jwt) {
        return Map.of("read", notifier.readAll(me(jwt)));
    }

    @DeleteMapping("/api/account/notifications/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        notifier.delete(me(jwt), id);
    }

    @GetMapping("/api/account/notifications/preferences")
    Notifier.Prefs prefs(@AuthenticationPrincipal Jwt jwt) {
        return notifier.prefs(me(jwt));
    }

    @PutMapping("/api/account/notifications/preferences")
    Notifier.Prefs save(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PrefsBody body) {
        limiter.check("notify-prefs:" + jwt.getSubject(), 30, Duration.ofHours(1));
        return notifier.save(me(jwt), new Notifier.Prefs(body.email(), body.sms(), body.phone(),
                body.language() == null ? "fr" : body.language(), body.muted()));
    }

    @GetMapping("/api/account/admin/notifications")
    Map<String, Object> status() {
        return notifier.status();
    }

    /** The admin sends a test to themself: in the app, and by e-mail or SMS per their own choices. */
    @PostMapping("/api/account/admin/notifications/test")
    Map<String, Object> test(@AuthenticationPrincipal Jwt jwt) {
        limiter.check("notify-test:" + jwt.getSubject(), 10, Duration.ofHours(1));
        UUID id = notifier.test(me(jwt));
        return Map.of("sent", id != null);
    }

    /** Another service asks for a notification (ids and facts only). */
    @Component
    static class Requested implements EventHandler {

        private final Notifier notifier;

        Requested(Notifier notifier) {
            this.notifier = notifier;
        }

        @Override
        public String type() {
            return Event.Types.NOTIFY;
        }

        @Override
        public void handle(Event event) {
            JsonNode p = event.payload();
            Map<String, String> params = new java.util.LinkedHashMap<>();
            JsonNode given = p.get("params");
            if (given != null && given.isObject()) {
                for (Map.Entry<String, JsonNode> e : given.properties()) {
                    params.put(e.getKey(), e.getValue().asString());
                }
            }
            notifier.notify(UUID.fromString(p.get("userId").asString()), p.get("kind").asString(), params,
                    p.hasNonNull("link") ? p.get("link").asString() : null, p.get("applications"));
        }
    }

    /** coach wrote a practice report: the candidate hears about it. */
    @Component
    static class PracticeReported implements EventHandler {

        private final Notifier notifier;

        PracticeReported(Notifier notifier) {
            this.notifier = notifier;
        }

        @Override
        public String type() {
            return Event.Types.PRACTICE_REPORTED;
        }

        @Override
        public void handle(Event event) {
            JsonNode p = event.payload();
            if (!p.hasNonNull("userId") || !p.hasNonNull("sessionId")) {
                return;
            }
            notifier.notify(UUID.fromString(p.get("userId").asString()), "practice_report", Map.of(),
                    "/app/entrainement/seances/" + UUID.fromString(p.get("sessionId").asString()) + "/rapport");
        }
    }
}
