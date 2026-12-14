package tn.nextrole.account.user;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import tn.nextrole.account.AccountProperties;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.security.Role;

/**
 * Local and test clusters only (SEED_ACCOUNTS=true): creates the admin and the two test accounts
 * from .env when they do not exist. Never logs an e-mail or a password.
 */
@Component
class AccountSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AccountSeeder.class);

    private final AccountProperties properties;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final Rls rls;

    AccountSeeder(AccountProperties properties, UserRepository users, PasswordEncoder encoder, Rls rls) {
        this.properties = properties;
        this.users = users;
        this.encoder = encoder;
        this.rls = rls;
    }

    @Override
    public void run(ApplicationArguments args) {
        AccountProperties.Seed seed = properties.seed();
        if (!seed.enabled()) {
            return;
        }
        int created = seed(seed.adminEmail(), seed.adminPassword(), Role.ADMIN, "Admin")
                + seed(seed.candidateEmail(), seed.candidatePassword(), Role.CANDIDATE, "Candidat test")
                + seed(seed.coachEmail(), seed.coachPassword(), Role.COACH, "Coach test");
        log.info("Seed accounts: {} created", created);
    }

    private int seed(String email, String password, Role role, String displayName) {
        if (email == null || email.isBlank() || password == null || password.isBlank()) {
            return 0;
        }
        String normalized = AuthService.normalizeEmail(email);
        return rls.asSystem(() -> {
            if (users.findCredentials(normalized).isPresent()) {
                return 0;
            }
            users.insert(normalized, encoder.encode(password), displayName, role, true);
            return 1;
        });
    }
}
