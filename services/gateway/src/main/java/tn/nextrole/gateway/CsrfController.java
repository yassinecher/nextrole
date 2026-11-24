package tn.nextrole.gateway;

import jakarta.servlet.http.HttpServletRequest;
import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The web app calls {@code GET /api/csrf} once at start. The cookie is readable by the page (not
 * HttpOnly): Angular copies it into the {@code X-XSRF-TOKEN} header, which another site cannot do.
 */
@RestController
class CsrfController {

    private final GatewayProperties properties;
    private final SecureRandom random = new SecureRandom();

    CsrfController(GatewayProperties properties) {
        this.properties = properties;
    }

    @GetMapping("/api/csrf")
    ResponseEntity<Void> csrf(HttpServletRequest request) {
        String existing = EdgeFilter.cookie(request, EdgeFilter.CSRF_COOKIE);
        ResponseEntity.HeadersBuilder<?> answer = ResponseEntity.noContent().header(HttpHeaders.CACHE_CONTROL, "no-store");
        if (existing != null && EdgeFilter.TOKEN.matcher(existing).matches()) {
            return answer.build();
        }
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        ResponseCookie cookie = ResponseCookie.from(EdgeFilter.CSRF_COOKIE,
                        Base64.getUrlEncoder().withoutPadding().encodeToString(raw))
                .path("/")
                .sameSite("Lax")
                .secure(properties.cookieSecure())
                .httpOnly(false)
                .build();
        return answer.header(HttpHeaders.SET_COOKIE, cookie.toString()).build();
    }
}
