package tn.nextrole.platform.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Every request carries an {@code X-Request-Id}: kept when the caller sent a sane one (the
 * gateway, another service), created otherwise. It is in the logs ({@code requestId}) and in the
 * response, so a user's error can be traced across services.
 */
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "requestId";
    private static final Pattern SANE = Pattern.compile("[A-Za-z0-9-]{8,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = request.getHeader(HEADER);
        HttpServletRequest forwarded = request;
        if (id == null || !SANE.matcher(id).matches()) {
            id = UUID.randomUUID().toString();
            MutableHeadersRequest wrapped = new MutableHeadersRequest(request);
            wrapped.set(HEADER, id);
            forwarded = wrapped;
        }
        response.setHeader(HEADER, id);
        MDC.put(MDC_KEY, id);
        try {
            chain.doFilter(forwarded, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }
}
