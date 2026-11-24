package tn.nextrole.account;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * account: accounts, roles, sessions and the internal tokens every other service checks (JWKS);
 * the audit journal; payments through the Konnect sandbox (passes, coach sessions, earnings).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class AccountApplication {

    /** The audience of the internal tokens this service accepts. */
    public static final String AUDIENCE = "account";

    public static void main(String[] args) {
        SpringApplication.run(AccountApplication.class, args);
    }
}
