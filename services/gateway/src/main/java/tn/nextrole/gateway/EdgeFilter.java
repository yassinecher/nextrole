package tn.nextrole.gateway;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;
import tn.nextrole.platform.web.JsonErrors;
import tn.nextrole.platform.web.MutableHeadersRequest;
import tn.nextrole.platform.web.RateLimiter;

/**
 * Everything the gateway does to a browser request on {@code /api/**} before routing it:
 * <ol>
 *   <li>a rate limit per client address;</li>
 *   <li>CSRF on POST, PUT, PATCH and DELETE: the Origin must be the web app, and the
 *       {@code X-XSRF-TOKEN} header must equal the {@code XSRF-TOKEN} cookie;</li>
 *   <li>headers a browser must not choose are dropped (Authorization, X-Internal-Key, X-Forwarded-*);</li>
 *   <li>the session cookie becomes {@code Authorization: Bearer <token for that service>}; only
 *       account still receives the cookie itself (sign-out), no other service sees a cookie.</li>
 * </ol>
 */
public class EdgeFilter extends OncePerRequestFilter {

    public static final String SESSION_COOKIE = "nr_session";
    public static final String CSRF_COOKIE = "XSRF-TOKEN";
    static final String OAUTH_COOKIE = "nr_oauth";
    private static final java.util.regex.Pattern OAUTH_VALUE = java.util.regex.Pattern.compile("[a-z]{1,12}\\.[A-Za-z0-9_-]{20,64}\\.[A-Za-z0-9_-]{20,64}");
    public static final String CSRF_HEADER = "X-XSRF-TOKEN";
    static final String LOGOUT_PATH = "/api/account/auth/logout";
    static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");

    private static final Logger log = LoggerFactory.getLogger(EdgeFilter.class);
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    private static final List<String> DROPPED = List.of(HttpHeaders.AUTHORIZATION, "X-Internal-Key", CSRF_HEADER,
            "Forwarded", "X-Forwarded-For", "X-Forwarded-Host", "X-Forwarded-Proto", "X-Forwarded-Port",
            "X-Forwarded-Prefix", "X-Real-Ip");
    private static final String UNAVAILABLE = "Le service est momentanément indisponible. Réessayez dans un instant.";

    private final GatewayProperties properties;
    private final SessionExchange exchange;
    private final RateLimiter limiter;

    public EdgeFilter(GatewayProperties properties, SessionExchange exchange, RateLimiter limiter) {
        this.properties = properties;
        this.exchange = exchange;
        this.limiter = limiter;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String client = request.getRemoteAddr();
        if (!limiter.tryAcquire("ip:" + client, properties.requestsPerMinute(), Duration.ofMinutes(1))) {
            JsonErrors.write(response, 429, "rate_limited", "Trop de demandes. Réessayez dans quelques minutes.");
            return;
        }
        if (!SAFE_METHODS.contains(request.getMethod()) && !csrfAccepted(request)) {
            JsonErrors.write(response, 403, "csrf", "La demande a été refusée. Rechargez la page puis réessayez.");
            return;
        }
        String service = serviceOf(request.getRequestURI());
        if (service == null || !properties.services().contains(service)) {
            // The gateway's own endpoints (/api/csrf) or no route at all (404).
            chain.doFilter(request, response);
            return;
        }

        String session = cookie(request, SESSION_COOKIE);
        if (session != null && !TOKEN.matcher(session).matches()) {
            session = null;
        }
        MutableHeadersRequest forwarded = new MutableHeadersRequest(request);
        // X-Forwarded-For is added again by the routes, from the address Tomcat resolved.
        DROPPED.forEach(forwarded::remove);
        // account alone gets cookies: the session, and the short sign-in cookie of Google, GitHub or Microsoft.
        String oauth = "account".equals(service) ? cookie(request, OAUTH_COOKIE) : null;
        if (oauth != null && !OAUTH_VALUE.matcher(oauth).matches()) {
            oauth = null;
        }
        java.util.List<String> kept = new java.util.ArrayList<>();
        if ("account".equals(service) && session != null) {
            kept.add(SESSION_COOKIE + "=" + session);
        }
        if (oauth != null) {
            kept.add(OAUTH_COOKIE + "=" + oauth);
        }
        if (kept.isEmpty()) {
            forwarded.remove(HttpHeaders.COOKIE);
        } else {
            forwarded.set(HttpHeaders.COOKIE, String.join("; ", kept));
        }
        if (session != null) {
            try {
                exchange.bearer(session, service).ifPresent(token ->
                        forwarded.set(HttpHeaders.AUTHORIZATION, "Bearer " + token));
            } catch (SessionExchange.AccountUnavailable e) {
                log.warn("Session check failed: {}", e.getMessage());
                JsonErrors.write(response, 503, "unavailable", UNAVAILABLE);
                return;
            }
        }

        try {
            chain.doFilter(forwarded, response);
        } catch (ServletException | IOException | RuntimeException e) {
            if (response.isCommitted()) {
                throw e;
            }
            log.warn("Upstream call failed: {} {} ({})", request.getMethod(), request.getRequestURI(), e.toString());
            response.reset();
            JsonErrors.write(response, 503, "unavailable", UNAVAILABLE);
        } finally {
            if (session != null && LOGOUT_PATH.equals(request.getRequestURI())) {
                exchange.evict(session);
            }
        }
    }

    private boolean csrfAccepted(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin != null && !origin.equals(properties.appOrigin())) {
            return false;
        }
        if ("cross-site".equals(request.getHeader("Sec-Fetch-Site"))) {
            return false;
        }
        String cookie = cookie(request, CSRF_COOKIE);
        String header = request.getHeader(CSRF_HEADER);
        return cookie != null && header != null && TOKEN.matcher(cookie).matches()
                && MessageDigest.isEqual(cookie.getBytes(StandardCharsets.US_ASCII), header.getBytes(StandardCharsets.US_ASCII));
    }

    /** {@code /api/coach/sessions} → {@code coach}. */
    static String serviceOf(String path) {
        int start = "/api/".length();
        int end = path.indexOf('/', start);
        String service = end < 0 ? path.substring(start) : path.substring(start, end);
        return service.isEmpty() ? null : service;
    }

    static String cookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
