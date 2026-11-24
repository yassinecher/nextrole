package tn.nextrole.account.user;

import java.util.UUID;

/** What the signed-in user sees about themself. */
public record UserView(UUID id, String email, String displayName, String role, String locale, boolean hasPassword) {

    static UserView of(UserRepository.UserRow row) {
        return new UserView(row.id(), row.email(), row.displayName(), row.role().dbName(), row.locale(), row.hasPassword());
    }
}
