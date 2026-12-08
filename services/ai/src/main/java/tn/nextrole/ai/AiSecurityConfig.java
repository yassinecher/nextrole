package tn.nextrole.ai;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import tn.nextrole.ai.model.SecretBox;
import tn.nextrole.platform.security.PlatformSecurity;
import tn.nextrole.platform.web.InternalKey;

@Configuration
class AiSecurityConfig {

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        PlatformSecurity.apply(http).authorizeHttpRequests(a -> a
                .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/prometheus", "/error").permitAll()
                // A user's internal token (aud ai) or the internal key: checked in InternalChatController
                .requestMatchers(HttpMethod.POST, "/internal/chat", "/internal/usage").permitAll()
                // Only with the user's internal token: coach passes it on
                .requestMatchers(HttpMethod.POST, "/internal/live").authenticated()
                .requestMatchers("/api/ai/admin/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/ai/voice", "/api/ai/voice/sessions", "/api/ai/voice/sessions/*/beat",
                        "/api/ai/voice/sessions/*/end").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/ai/usage/me").authenticated()
                // Only with the user's internal token: coach asks before a practice session opens
                .requestMatchers(HttpMethod.GET, "/internal/quota/interview").authenticated()
                .requestMatchers("/api/ai/speak", "/api/ai/live").authenticated()
                .anyRequest().denyAll());
        return http.build();
    }

    @Bean
    InternalKey internalKey(@Value("${nextrole.internal-api-key:}") String key) {
        return new InternalKey(key);
    }

    @Bean
    SecretBox secretBox(AiProperties properties) {
        return new SecretBox(properties.keyEncryptionKey());
    }
}
