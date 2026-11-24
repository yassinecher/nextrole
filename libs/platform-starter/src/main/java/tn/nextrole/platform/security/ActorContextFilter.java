package tn.nextrole.platform.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/** Sets the actor of the request (row-level security) from the verified internal token. */
public class ActorContextFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Actor actor = authentication instanceof JwtAuthenticationToken token && token.isAuthenticated()
                ? PlatformJwt.actor(token.getToken())
                : Actor.ANONYMOUS;
        ActorContext.set(actor);
        try {
            chain.doFilter(request, response);
        } finally {
            ActorContext.clear();
        }
    }
}
