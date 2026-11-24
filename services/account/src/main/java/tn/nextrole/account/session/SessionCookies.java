package tn.nextrole.account.session;

import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import tn.nextrole.account.AccountProperties;

/** The {@code nr_session} cookie: HttpOnly, SameSite=Lax, Secure outside plain-http local runs. */
@Component
public class SessionCookies {

    public static final String NAME = "nr_session";

    private final AccountProperties properties;

    SessionCookies(AccountProperties properties) {
        this.properties = properties;
    }

    public String open(String token) {
        return base(token).maxAge(properties.sessionTtl()).build().toString();
    }

    public String cleared() {
        return base("").maxAge(0).build().toString();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(properties.cookieSecure())
                .sameSite("Lax")
                .path("/");
    }
}
