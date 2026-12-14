package tn.nextrole.account.oauth;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.account.AccountProperties;
import tn.nextrole.account.mail.GmailService;
import tn.nextrole.account.session.SessionCookies;
import tn.nextrole.platform.web.RateLimiter;

/**
 * « Continuer avec Google, GitHub ou Microsoft » (Main, S08b). Plain browser navigations: start
 * sends the browser to the provider, the callback comes back here, opens the session and sends
 * the browser into the app. Any refusal goes back to the sign-in page with a code.
 */
@RestController
@RequestMapping("/api/account/oauth")
class OAuthController {

    record ProviderView(String id, String label) {
    }

    static final String COOKIE = "nr_oauth";
    private static final String COOKIE_PATH = "/api/account/oauth";

    private static final Logger log = LoggerFactory.getLogger(OAuthController.class);

    private final OAuthService oauth;
    private final OAuthProperties properties;
    private final AccountProperties account;
    private final SessionCookies sessions;
    private final RateLimiter limiter;
    private final GmailService gmailService;

    OAuthController(OAuthService oauth, OAuthProperties properties, AccountProperties account, SessionCookies sessions,
                    RateLimiter limiter, GmailService gmailService) {
        this.oauth = oauth;
        this.properties = properties;
        this.account = account;
        this.sessions = sessions;
        this.limiter = limiter;
        this.gmailService = gmailService;
    }

    @GetMapping("/providers")
    List<ProviderView> providers() {
        return oauth.providers().entrySet().stream().map(e -> new ProviderView(e.getKey(), e.getValue())).toList();
    }

    @GetMapping("/{provider}/start")
    ResponseEntity<Void> start(@PathVariable String provider, HttpServletRequest request) {
        if (!limiter.tryAcquire("oauth-ip:" + request.getRemoteAddr(), 30, Duration.ofMinutes(15))) {
            return back("rate_limited", null);
        }
        try {
            OAuthService.Start start = oauth.start(provider);
            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(URI.create(start.redirect()))
                    .header(HttpHeaders.SET_COOKIE, cookie(start.cookieValue(), Duration.ofMinutes(10)))
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .build();
        } catch (OAuthService.Refused e) {
            return back(e.code(), null);
        }
    }

    @GetMapping("/{provider}/callback")
    ResponseEntity<Void> callback(@PathVariable String provider,
                                  @RequestParam(required = false) String code,
                                  @RequestParam(required = false) String state,
                                  @RequestParam(required = false) String error,
                                  @CookieValue(name = COOKIE, required = false) String cookie,
                                  @AuthenticationPrincipal Jwt jwt,
                                  HttpServletRequest request) {
        String cleared = cookie("", Duration.ZERO);
        if (!limiter.tryAcquire("oauth-ip:" + request.getRemoteAddr(), 30, Duration.ofMinutes(15))) {
            return back("rate_limited", cleared);
        }
        // « Connecter Gmail » comes back on the same Google callback (already registered at Google).
        if ("google".equals(provider) && cookie != null && cookie.startsWith(GmailService.COOKIE_PREFIX)) {
            return gmail(code, state, error, cookie, jwt, cleared);
        }
        if (error != null) {
            return back("oauth_cancelled", cleared);
        }
        try {
            OAuthService.Done done = oauth.finish(provider, code, state, cookie);
            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(URI.create(properties.publicBaseUrl() + (done.created() ? "/app/premiers-pas" : "/connexion")))
                    .header(HttpHeaders.SET_COOKIE, cleared)
                    .header(HttpHeaders.SET_COOKIE, sessions.open(done.opened().sessionToken()))
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .build();
        } catch (OAuthService.Refused e) {
            return back(e.code(), cleared);
        } catch (tn.nextrole.platform.web.ApiException e) {
            return back("account_disabled".equals(e.code()) ? "account_disabled" : "oauth_failed", cleared);
        }
    }

    /** Back to « Candidatures automatiques » with ?gmail=ok or a code; the session stays as it was. */
    private ResponseEntity<Void> gmail(String code, String state, String error, String cookie, Jwt jwt, String cleared) {
        String result;
        if (error != null) {
            result = "gmail_cancelled";
        } else {
            try {
                gmailService.finish(jwt == null ? null : UUID.fromString(jwt.getSubject()), code, state, cookie);
                result = "ok";
            } catch (GmailService.Refused e) {
                result = e.code();
            } catch (RuntimeException e) {
                log.warn("Gmail connect failed ({})", e.getClass().getSimpleName());
                result = "gmail_failed";
            }
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(properties.publicBaseUrl() + "/app/candidatures/auto?gmail=" + result))
                .header(HttpHeaders.SET_COOKIE, cleared)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .build();
    }

    private ResponseEntity<Void> back(String code, String cookie) {
        ResponseEntity.BodyBuilder out = ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(properties.publicBaseUrl() + "/connexion?erreur=" + code))
                .header(HttpHeaders.CACHE_CONTROL, "no-store");
        if (cookie != null) {
            out.header(HttpHeaders.SET_COOKIE, cookie);
        }
        return out.build();
    }

    private String cookie(String value, Duration age) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(account.cookieSecure()).sameSite("Lax")
                .path(COOKIE_PATH).maxAge(age).build().toString();
    }

    static Map<String, String> labels() {
        return OAuthService.LABELS;
    }
}
