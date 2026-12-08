package tn.nextrole.career;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.web.SecurityFilterChain;
import tn.nextrole.platform.security.PlatformSecurity;
import tn.nextrole.platform.web.InternalKey;

/**
 * Career: the onboarding interview (« Entretien de départ »), the profile, skills and links, the CV
 * in French and English with its versions; the applications with their CV, letter, follow-up and
 * preparation; the deep search shared by the members. The AI is reached through ai, with the candidate's own
 * token; contact details never go there.
 */
@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(CareerApplication.CareerProperties.class)
public class CareerApplication {

    public static final String AUDIENCE = "career";

    public static void main(String[] args) {
        SpringApplication.run(CareerApplication.class, args);
    }

    /** @param aiTimeout a CV in two languages may take a while on the free models */
    @ConfigurationProperties("nextrole.career")
    public record CareerProperties(String aiUrl, String accountUrl, @DefaultValue("120s") Duration aiTimeout,
                                   @DefaultValue("http://coach:8080") String coachUrl) {
    }

    @Configuration
    static class Security {

        @Bean
        SecurityFilterChain security(HttpSecurity http) throws Exception {
            PlatformSecurity.apply(http).authorizeHttpRequests(a -> a
                    .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/prometheus", "/error").permitAll()
                    .requestMatchers("/internal/**").permitAll()
                    .requestMatchers("/api/career/admin/**").hasRole("ADMIN")
                    .requestMatchers("/api/career/**").authenticated()
                    .anyRequest().denyAll());
            return http.build();
        }

        @Bean
        InternalKey internalKey(@Value("${nextrole.internal-api-key:}") String key) {
            return new InternalKey(key);
        }
    }
}
