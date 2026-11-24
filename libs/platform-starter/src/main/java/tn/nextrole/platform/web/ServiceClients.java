package tn.nextrole.platform.web;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.RestClient;

/**
 * REST clients to other services inside the cluster: short timeouts, no redirects. The user's own
 * internal token travels on: the receiving service checks it and applies its rules for that user.
 */
public final class ServiceClients {

    private ServiceClients() {
    }

    public static RestClient create(String baseUrl, Duration readTimeout) {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(readTimeout);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    /** {@code Bearer <token>} of the request being served, when a user made it. */
    public static Optional<String> currentBearer() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwt) {
            return Optional.of("Bearer " + jwt.getToken().getTokenValue());
        }
        return Optional.empty();
    }
}
