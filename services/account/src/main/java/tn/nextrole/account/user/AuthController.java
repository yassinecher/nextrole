package tn.nextrole.account.user;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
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
            String password) {

        LoginRequest {
            email = strip(email);
        }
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

    @PostMapping("/register")
    ResponseEntity<UserView> register(@Valid @RequestBody RegisterRequest body, HttpServletRequest request) {
        if (!properties.openRegistration()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "registration_closed", "Les inscriptions sont fermées pour le moment.");
        }
        limiter.check("register-ip:" + request.getRemoteAddr(), 10, Duration.ofHours(1));
        AuthService.Opened opened = auth.register(body.email(), body.password(), body.displayName());
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(HttpHeaders.SET_COOKIE, cookies.open(opened.sessionToken()))
                .body(opened.user());
    }

    @PostMapping("/login")
    ResponseEntity<UserView> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        limiter.check("login-ip:" + request.getRemoteAddr(), 30, Duration.ofMinutes(15));
        limiter.check("login-email:" + AuthService.normalizeEmail(body.email()), 10, Duration.ofMinutes(15));
        AuthService.Opened opened = auth.login(body.email(), body.password());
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
