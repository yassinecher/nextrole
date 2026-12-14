package tn.nextrole.account.user;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tn.nextrole.platform.security.Role;

/**
 * SQL on {@code accounts.users}. Row-level security decides what each actor sees or changes: a
 * user sees only themself, an admin everyone; only an admin or the system changes a role, a status
 * or an e-mail (trigger {@code guard_user_update}).
 */
@Repository
public class UserRepository {

    /** @param confirmed the person proved that the address is theirs */
    public record Credentials(UUID id, String passwordHash, Role role, String status, boolean confirmed) {
    }

    public record UserRow(UUID id, String email, String displayName, Role role, String status, String locale,
                          OffsetDateTime createdAt, OffsetDateTime lastLoginAt, boolean hasPassword) {
    }

    private static final String COLUMNS = "id, email, display_name, role, status, locale, created_at, last_login_at, has_password";
    /** Name or e-mail contains the words; the role, when given, matches. */
    private static final String SEARCH = """
             where (cast(? as text) is null or role = cast(? as text))
               and (cast(? as text) is null or strpos(lower(display_name || ' ' || email), lower(cast(? as text))) > 0)""";

    private final JdbcClient jdbc;

    UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Credentials> findCredentials(String email) {
        return jdbc.sql("select id, password_hash, role, status, email_verified_at from accounts.users where lower(email) = lower(?)")
                .param(email)
                .query((rs, n) -> new Credentials(rs.getObject("id", UUID.class), rs.getString("password_hash"),
                        Role.fromDb(rs.getString("role")), rs.getString("status"), rs.getObject("email_verified_at") != null))
                .optional();
    }

    /** @param confirmed false: the account waits for the code sent to its address */
    public UUID insert(String email, String passwordHash, String displayName, Role role, boolean confirmed) {
        return jdbc.sql("""
                        insert into accounts.users (email, password_hash, display_name, role, email_verified_at)
                        values (?, ?, ?, ?, case when ? then now() end) returning id""")
                .params(email, passwordHash, displayName, role.dbName(), confirmed)
                .query(UUID.class)
                .single();
    }

    /**
     * An account made with Google, GitHub or Microsoft: no password of its own (an unusable hash).
     *
     * @param confirmed the provider itself checked the address
     */
    public UUID insertExternal(String email, String unusableHash, String displayName, Role role, boolean confirmed) {
        return jdbc.sql("""
                        insert into accounts.users (email, password_hash, display_name, role, has_password, email_verified_at)
                        values (?, ?, ?, ?, false, case when ? then now() end) returning id""")
                .params(email, unusableHash, displayName, role.dbName(), confirmed)
                .query(UUID.class)
                .single();
    }

    /** A sign-up that nobody confirmed nor opened starts again with the new password and name; empty for any other account. */
    public Optional<UUID> startAgain(String email, String passwordHash, String displayName) {
        return jdbc.sql("""
                        update accounts.users set password_hash = ?, display_name = ?, has_password = true
                        where lower(email) = lower(?) and email_verified_at is null and last_login_at is null
                          and role = 'candidate' and status = 'active' returning id""")
                .params(passwordHash, displayName, email)
                .query(UUID.class)
                .optional();
    }

    /** True when the address was not confirmed until now. */
    public boolean confirmEmail(UUID id) {
        return jdbc.sql("update accounts.users set email_verified_at = now() where id = ? and email_verified_at is null")
                .param(id).update() == 1;
    }

    public Optional<UserRow> findById(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from accounts.users where id = ?")
                .param(id)
                .query(UserRepository::row)
                .optional();
    }

    public List<UserRow> search(String q, String role, int offset, int limit) {
        return jdbc.sql("select " + COLUMNS + " from accounts.users " + SEARCH + " order by created_at desc, id limit ? offset ?")
                .params(role, role, q, q, limit, offset)
                .query(UserRepository::row)
                .list();
    }

    public long count(String q, String role) {
        return jdbc.sql("select count(*) from accounts.users " + SEARCH).params(role, role, q, q).query(Long.class).single();
    }

    /** Accounts by role, for the admin pages. */
    public Map<String, Long> countByRole() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (Role role : Role.values()) {
            counts.put(role.dbName(), 0L);
        }
        jdbc.sql("select role, count(*) as n from accounts.users group by role")
                .query((rs, n) -> counts.put(rs.getString("role"), rs.getLong("n")))
                .list();
        return counts;
    }

    /** Display names by id (no e-mail): for the other services, through /internal/users/names. */
    public Map<UUID, String> displayNames(List<UUID> ids) {
        Map<UUID, String> names = new LinkedHashMap<>();
        jdbc.sql("select id, display_name from accounts.users where id = any(?)")
                .param(ids.toArray(UUID[]::new))
                .query((rs, n) -> names.put(rs.getObject("id", UUID.class), rs.getString("display_name")))
                .list();
        return names;
    }

    public void touchLogin(UUID id) {
        jdbc.sql("update accounts.users set last_login_at = now() where id = ?").param(id).update();
    }

    /** The name and the language the user chose (S16). */
    public Optional<UserRow> updateProfile(UUID id, String displayName, String locale) {
        return jdbc.sql("update accounts.users set display_name = ?, locale = ? where id = ? returning " + COLUMNS)
                .params(displayName, locale, id)
                .query(UserRepository::row)
                .optional();
    }

    /** @param usable false: a hash nobody knows the password of, the account signs in with Google or GitHub only */
    public void updatePassword(UUID id, String passwordHash, boolean usable) {
        jdbc.sql("update accounts.users set password_hash = ?, has_password = ? where id = ?").params(passwordHash, usable, id).update();
    }

    /** The outside sign-ins (Google, GitHub, Microsoft) of the account: unlinked, they open nothing any more. */
    public List<String> deleteIdentities(UUID id) {
        return jdbc.sql("delete from accounts.identities where user_id = ? returning provider")
                .param(id).query(String.class).list();
    }

    /** The Gmail connected for the automatic applications, when there is one. */
    public void deleteGmail(UUID id) {
        jdbc.sql("delete from mail.gmail_links where user_id = ?").param(id).update();
    }

    /** Its sessions go with it; its orders stay, without the person (payments.orders, on delete set null). */
    public boolean delete(UUID id) {
        return jdbc.sql("delete from accounts.users where id = ?").param(id).update() == 1;
    }

    /** Null keeps the current value. */
    public Optional<UserRow> updateRoleAndStatus(UUID id, String role, String status) {
        return jdbc.sql("""
                        update accounts.users
                        set role = coalesce(cast(? as text), role), status = coalesce(cast(? as text), status)
                        where id = ?
                        returning\s""" + COLUMNS)
                .params(role, status, id)
                .query(UserRepository::row)
                .optional();
    }

    private static UserRow row(ResultSet rs, int n) throws SQLException {
        return new UserRow(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("display_name"),
                Role.fromDb(rs.getString("role")), rs.getString("status"), rs.getString("locale"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("last_login_at", OffsetDateTime.class),
                rs.getBoolean("has_password"));
    }
}
