package tn.nextrole.account.mail;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.account.AccountProperties;
import tn.nextrole.platform.web.RateLimiter;

/**
 * « Gmail » for the signed-in person: its state, connecting (Google's page), the test mail and disconnecting. The
 * browser comes back on the sign-in's Google callback, which hands the Gmail flow to {@link GmailService#finish}.
 */
@RestController
@RequestMapping("/api/account/gmail")
class GmailController {

    record Url(String url) {
    }

    /** The sign-in's short cookie (see OAuthController): the gateway passes only this name, and only to account. */
    private static final String COOKIE = "nr_oauth";
    private static final String COOKIE_PATH = "/api/account/oauth";

    private final GmailService gmail;
    private final AccountProperties account;
    private final RateLimiter limiter;

    GmailController(GmailService gmail, AccountProperties account, RateLimiter limiter) {
        this.gmail = gmail;
        this.account = account;
        this.limiter = limiter;
    }

    @GetMapping
    GmailService.Status status(@AuthenticationPrincipal Jwt jwt) {
        return gmail.status(me(jwt));
    }

    /** Where the browser goes next (Google's page), with the short cookie of this browser set. */
    @PostMapping("/connect")
    ResponseEntity<Url> connect(@AuthenticationPrincipal Jwt jwt) {
        UUID me = me(jwt);
        limiter.check("gmail-connect:" + me, 10, Duration.ofMinutes(15));
        GmailService.Start start = gmail.start(me);
        String cookie = ResponseCookie.from(COOKIE, start.cookieValue()).httpOnly(true).secure(account.cookieSecure())
                .sameSite("Lax").path(COOKIE_PATH).maxAge(Duration.ofMinutes(10)).build().toString();
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new Url(start.redirect()));
    }

    @DeleteMapping
    ResponseEntity<Void> disconnect(@AuthenticationPrincipal Jwt jwt) {
        UUID me = me(jwt);
        limiter.check("gmail-disconnect:" + me, 10, Duration.ofMinutes(15));
        gmail.disconnect(me);
        return ResponseEntity.noContent().build();
    }

    /** A short mail from the person's Gmail to the same address. */
    @PostMapping("/test")
    Map<String, Object> test(@AuthenticationPrincipal Jwt jwt) {
        UUID me = me(jwt);
        limiter.check("gmail-test:" + me, 5, Duration.ofHours(1));
        gmail.test(me);
        return Map.of("sent", true);
    }

    private static UUID me(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
