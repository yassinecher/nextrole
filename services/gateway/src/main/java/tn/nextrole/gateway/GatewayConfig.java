package tn.nextrole.gateway;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tn.nextrole.platform.web.RateLimiter;

@Configuration
class GatewayConfig {

    @Bean
    SessionExchange sessionExchange(GatewayProperties properties) {
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(3));
        RestClient account = RestClient.builder().baseUrl(properties.accountUrl()).requestFactory(factory).build();
        return new SessionExchange(account, properties);
    }

    /** Right after the request id (the starter's first filter), before the routes. */
    @Bean
    FilterRegistrationBean<EdgeFilter> edgeFilter(GatewayProperties properties, SessionExchange exchange,
                                                  RateLimiter limiter) {
        FilterRegistrationBean<EdgeFilter> registration =
                new FilterRegistrationBean<>(new EdgeFilter(properties, exchange, limiter));
        registration.addUrlPatterns("/api/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }
}
