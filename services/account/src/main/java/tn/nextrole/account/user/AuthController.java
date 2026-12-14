package tn.nextrole.account.user;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.account.AccountProperties;
import tn.nextrole.account.session.SessionCookies;
import tn.nextrole.account.session.SessionService;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;

@RestController
@RequestMapping("/api/account/auth")
class AuthController {

    record RegisterRequest(
            @NotBlank(message = "Champ obligatoire.") @Email(message = "E-mail invalide.")
            @Size(max = 254, message = "E-mail trop long.") String email,
            @NotBlank(message = "Champ obligatoire.")
            @Size(min = 10, max = 128, message = "Entre 10 et 128 caractères.") String password,
            @NotBlank(message = "Champ obligatoire.") @Size(max = 80, message = "80 caractères au plus.")
            String displayName) {

        /** Spaces around a pasted e-mail or name are not an error. */
        RegisterRequest {
            email = strip(email);
            displayName = strip(displayName);
        }
    }

    record LoginRequest(
            @NotBlank(message = "Champ obligatoire.") @Size(max = 254, message = "E-mail trop long.") String email,
            @NotBlank(message = "Champ obligatoire.") @Size(max = 128, message = "128 caractères au plus.")
            String password,
            @Pattern(regexp = CODE, message = "6 chiffres.") String code) {

        LoginRequest {
            email = strip(email);
            code = digits(code);
        }
    }

    record ForgotRequest(
            @NotBlank(message = "Champ obligatoire.") @Email(message = "E-mail invalide.")
            @Size(max = 254, message = "E-mail trop long.") String email) {

        ForgotRequest {
            email = strip(email);
        }
    }

    record ResetRequest(
            @NotBlank(message = "Champ obligatoire.") @Size(max = 254, message = "E-mail trop long.") String email,
            @NotBlank(message = "Champ obligatoire.") @Pattern(regexp = CODE, message = "6 chiffres.") String code,
            @NotBlank(message = "Champ obligatoire.")
            @Size(min = 10, max = 128, message = "Entre 10 et 128 caractères.") String password) {

        ResetRequest {
            email = strip(email);
            code = digits(code);
        }
    }

    private static final String CODE = "[0-9]{6}";

    /** « 123 456 » pasted from an e-mail is the same code. */
    private static String digits(String value) {
        return value == null || value.isBlank() ? null : value.replaceAll("\\s", "");
    }

    private static String strip(String value) {
        return value == null ? null : value.strip();
    }

    private final AuthService auth;
    private final SessionService sessions;
    private final SessionCookies cookies;
    private final RateLimiter limiter;
    private final AccountProperties properties;

    AuthController(AuthService auth, SessionService sessions, SessionCookies cookies, RateLimiter limiter,
                   AccountProperties properties) {
        this.auth = auth;
        this.sessions = sessions;
        this.cookies = cookies;
        this.limiter = limiter;
        this.properties = properties;
    }

    /** 201 and a session; or 202 {@code {"next":"code"}}: a code left, and signing in with it opens the account. */
    @PostMapping("/register")
    ResponseEntity<?> register(@Valid @RequestBody RegisterRequest body, HttpServletRequest request) {
        if (!properties.openRegistration()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "registration_closed", "Les inscriptions sont fermées pour le moment.");
        }
        limiter.check("register-ip:" + request.getRemoteAddr(), 10, Duration.ofHours(1));
        AuthService.Opened opened = auth.register(body.email(), body.password(), body.displayName());
        if (opened.waitsForCode()) {
            return ResponseEntity.accepted().body(Map.of("next", "code"));
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(HttpHeaders.SET_COOKIE, cookies.open(opened.sessionToken()))
                .body(opened.user());
    }

    /** 403 {@code email_not_verified}: a code left (or left less than a minute ago); the same call with it opens the session. */
    @PostMapping("/login")
    ResponseEntity<UserView> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        limiter.check("login-ip:" + request.getRemoteAddr(), 30, Duration.ofMinutes(15));
        limiter.check("login-email:" + AuthService.normalizeEmail(body.email()), 10, Duration.ofMinutes(15));
        AuthService.Opened opened = auth.login(body.email(), body.password(), body.code());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookies.open(opened.sessionToken()))
                .body(opened.user());
    }

    /** Always 202: the answer never says whether the address has an account. */
    @PostMapping("/password/forgot")
    ResponseEntity<Void> forgot(@Valid @RequestBody ForgotRequest body, HttpServletRequest request) {
        limiter.check("forgot-ip:" + request.getRemoteAddr(), 10, Duration.ofHours(1));
        limiter.check("forgot-email:" + AuthService.normalizeEmail(body.email()), 5, Duration.ofHours(1));
        auth.forgot(body.email());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/password/reset")
    ResponseEntity<UserView> reset(@Valid @RequestBody ResetRequest body, HttpServletRequest request) {
        limiter.check("reset-ip:" + request.getRemoteAddr(), 30, Duration.ofMinutes(15));
        limiter.check("reset-email:" + AuthService.normalizeEmail(body.email()), 15, Duration.ofMinutes(15));
        AuthService.Opened opened = auth.reset(body.email(), body.code(), body.password());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookies.open(opened.sessionToken()))
                .body(opened.user());
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@CookieValue(name = SessionCookies.NAME, required = false) String token) {
        sessions.delete(token);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.cleared()).build();
    }
}
