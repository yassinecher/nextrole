package tn.nextrole.account.user;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.account.session.SessionCookies;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;

/** The signed-in user's own account (S16): their name, their language, their password. */
@RestController
class MeController {

    record ProfileBody(
            @NotBlank(message = "Champ obligatoire.") @Size(max = 80, message = "80 caractères au plus.") String displayName,
            @Pattern(regexp = "fr|en", message = "Langue inconnue.") String locale) {
    }

    record PasswordBody(
            @NotBlank(message = "Champ obligatoire.") @Size(max = 128, message = "128 caractères au plus.") String current,
            @NotBlank(message = "Champ obligatoire.") @Size(min = 10, max = 128, message = "Entre 10 et 128 caractères.") String next) {
    }

    private final UserRepository users;
    private final AuthService auth;
    private final SessionCookies cookies;
    private final RateLimiter limiter;
    private final Rls rls;

    MeController(UserRepository users, AuthService auth, SessionCookies cookies, RateLimiter limiter, Rls rls) {
        this.users = users;
        this.auth = auth;
        this.cookies = cookies;
        this.limiter = limiter;
        this.rls = rls;
    }

    /** Runs as the user: row-level security returns their own row only. */
    @GetMapping("/api/account/me")
    UserView me(@AuthenticationPrincipal Jwt jwt) {
        return users.findById(UUID.fromString(jwt.getSubject())).map(UserView::of).orElseThrow(ApiException::notFound);
    }

    @PutMapping("/api/account/me")
    UserView save(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ProfileBody body) {
        UUID me = UUID.fromString(jwt.getSubject());
        String locale = body.locale() == null ? "fr" : body.locale();
        return rls.asSystem(() -> users.updateProfile(me, body.displayName().strip(), locale))
                .map(UserView::of).orElseThrow(ApiException::notFound);
    }

    /** Every other session closes; this browser gets a new one. */
    @PostMapping("/api/account/me/password")
    ResponseEntity<UserView> password(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PasswordBody body) {
        UUID me = UUID.fromString(jwt.getSubject());
        limiter.check("password:" + me, 10, Duration.ofMinutes(15));
        AuthService.Opened opened = auth.changePassword(me, body.current(), body.next());
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookies.open(opened.sessionToken())).body(opened.user());
    }
}
