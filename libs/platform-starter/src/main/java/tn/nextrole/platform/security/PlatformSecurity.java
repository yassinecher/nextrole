package tn.nextrole.platform.security;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import tn.nextrole.platform.web.JsonErrors;

/**
 * The security every service shares. A service calls {@link #apply} in its own filter chain, then
 * adds its own rules with {@code authorizeHttpRequests}.
 */
public final class PlatformSecurity {

    public static final AuthenticationEntryPoint UNAUTHENTICATED = (request, response, e) ->
            JsonErrors.write(response, 401, "unauthenticated", "Connectez-vous pour continuer.");
    public static final AccessDeniedHandler FORBIDDEN = (request, response, e) ->
            JsonErrors.write(response, 403, "forbidden", "Vous n’avez pas accès à cette page.");

    private PlatformSecurity() {
    }

    public static HttpSecurity apply(HttpSecurity http) {
        http
                // No cookie reaches a service except account's own session cookie, and the gateway
                // checks CSRF on every request from the browser before it is forwarded.
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .headers(h -> h
                        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(UNAUTHENTICATED)
                        .accessDeniedHandler(FORBIDDEN))
                .oauth2ResourceServer(o -> o
                        .jwt(j -> j.jwtAuthenticationConverter(PlatformJwt::authentication))
                        .authenticationEntryPoint(UNAUTHENTICATED)
                        .accessDeniedHandler(FORBIDDEN))
                .addFilterAfter(new ActorContextFilter(), BearerTokenAuthenticationFilter.class);
        return http;
    }
}
