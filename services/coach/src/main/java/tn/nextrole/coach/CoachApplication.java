package tn.nextrole.coach;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import tn.nextrole.platform.security.PlatformSecurity;
import tn.nextrole.platform.web.InternalKey;

/**
 * Coach: the practice room (Salle d'entraînement) and everything about coaches. Questions and
 * feedback come from ai, with the candidate's own token.
 */
@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(CoachApplication.CoachProperties.class)
public class CoachApplication {

    public static final String AUDIENCE = "coach";

    public static void main(String[] args) {
        SpringApplication.run(CoachApplication.class, args);
    }

    /**
     * @param freeSessionsPerWeek practice sessions in 7 days without a Pass Coach
     * @param aiTimeout           a question set or a feedback may take a while on the free models
     * @param commissionPercent   what nextrole keeps on a paid session (to be confirmed: 15 %)
     */
    @ConfigurationProperties("nextrole.coach")
    public record CoachProperties(
            String aiUrl,
            String accountUrl,
            String careerUrl,
            @DefaultValue("2") int freeSessionsPerWeek,
            @DefaultValue("100s") Duration aiTimeout,
            @DefaultValue("15") int commissionPercent) {
    }

    @Configuration
    static class Security {

        @Bean
        SecurityFilterChain security(HttpSecurity http) throws Exception {
            PlatformSecurity.apply(http).authorizeHttpRequests(a -> a
                    .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/prometheus", "/error").permitAll()
                    // Calls between services: the internal key is checked by each controller.
                    .requestMatchers("/internal/**").permitAll()
                    .requestMatchers("/api/coach/admin/**").hasRole("ADMIN")
                    .requestMatchers("/api/coach/pro/**").hasAnyRole("COACH", "ADMIN")
                    .requestMatchers("/api/coach/**").authenticated()
                    .anyRequest().denyAll());
            return http.build();
        }

        @Bean
        InternalKey internalKey(@Value("${nextrole.internal-api-key:}") String key) {
            return new InternalKey(key);
        }
    }
}
