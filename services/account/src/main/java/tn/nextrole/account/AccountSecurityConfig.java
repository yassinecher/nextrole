package tn.nextrole.account;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import tn.nextrole.account.token.TokenService;
import tn.nextrole.platform.security.PlatformSecurity;

@Configuration
class AccountSecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    @Bean
    JwtDecoder jwtDecoder(TokenService tokens) {
        return tokens.decoder(AccountApplication.AUDIENCE);
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        PlatformSecurity.apply(http).authorizeHttpRequests(a -> a
                .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/prometheus", "/error").permitAll()
                .requestMatchers(HttpMethod.POST,
                        "/api/account/auth/register", "/api/account/auth/login", "/api/account/auth/logout",
                        "/api/account/auth/password/forgot", "/api/account/auth/password/reset").permitAll()
                // A page seen: counted for a visitor only with consent (§8 C)
                .requestMatchers(HttpMethod.POST, "/api/account/analytics/hit").permitAll()
                // Help: the contact form and the support e-mail are open to visitors (rate limited by address)
                .requestMatchers(HttpMethod.POST, "/api/account/support/contact").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/account/support/info").permitAll()
                // Checked with the internal key in the controller
                .requestMatchers(HttpMethod.POST, "/internal/sessions/exchange", "/internal/users/names",
                        "/internal/users/github", "/internal/gmail/status", "/internal/gmail/send",
                        "/internal/tokens/background").permitAll()
                .requestMatchers(HttpMethod.GET, "/internal/jwks").permitAll()
                // Konnect sends the payer's browser back here; it only makes account ask Konnect.
                .requestMatchers(HttpMethod.GET, "/api/account/payments/konnect/return").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/account/oauth/**").permitAll()
                .requestMatchers("/api/account/payments/earnings").hasRole("COACH")
                .requestMatchers("/api/account/admin/**").hasRole("ADMIN")
                .requestMatchers("/api/account/**").authenticated()
                .anyRequest().denyAll());
        return http.build();
    }
}
