package tn.nextrole.platform.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Reads the {@code nr_session} cookie (HttpOnly; the database keeps only its SHA-256) and sets the
 * user for Spring Security and for row-level security.
 */
public class SessionCookieFilter extends OncePerRequestFilter {

    public static final String COOKIE = "nr_session";

    private final SessionResolver resolver;

    public SessionCookieFilter(SessionResolver resolver) {
        this.resolver = resolver;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = readCookie(request);
        AuthenticatedUser user = token == null ? null : resolver.resolve(token).orElse(null);
        try {
            if (user != null) {
                var authentication = UsernamePasswordAuthenticationToken.authenticated(
                        user, null, List.of(new SimpleGrantedAuthority("ROLE_" + user.role().name())));
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(authentication);
                SecurityContextHolder.setContext(context);
                ActorContext.set(Actor.of(user));
            } else {
                ActorContext.set(Actor.ANONYMOUS);
            }
            chain.doFilter(request, response);
        } finally {
            ActorContext.clear();
        }
    }

    private static String readCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (COOKIE.equals(cookie.getName())) {
                String value = cookie.getValue();
                return value != null && value.matches("[A-Za-z0-9_-]{43}") ? value : null;
            }
        }
        return null;
    }
}
