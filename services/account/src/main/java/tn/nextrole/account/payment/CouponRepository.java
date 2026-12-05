package tn.nextrole.account.payment;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL on {@code payments.coupons}; always run as the system. A use is taken in one guarded update. */
@Repository
class CouponRepository {

    record Coupon(String code, int percent, int maxUses, int uses, OffsetDateTime expiresAt, String note, boolean active,
                  OffsetDateTime createdAt) {

        boolean usable(OffsetDateTime now) {
            return active && uses < maxUses && expiresAt.isAfter(now);
        }
    }

    private static final String COLUMNS = "code, percent, max_uses, uses, expires_at, note, active, created_at";

    private final JdbcClient jdbc;

    CouponRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(String code, int percent, int maxUses, OffsetDateTime expiresAt, String note, UUID admin) {
        jdbc.sql("insert into payments.coupons (code, percent, max_uses, expires_at, note, created_by) values (?, ?, ?, ?, ?, ?)")
                .params(code, percent, maxUses, expiresAt, note, admin).update();
    }

    List<Coupon> list(int limit) {
        return jdbc.sql("select " + COLUMNS + " from payments.coupons order by created_at desc limit ?").param(limit)
                .query(CouponRepository::row).list();
    }

    Optional<Coupon> find(String code) {
        return jdbc.sql("select " + COLUMNS + " from payments.coupons where code = ?").param(code)
                .query(CouponRepository::row).optional();
    }

    private static Coupon row(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new Coupon(rs.getString("code"), rs.getInt("percent"), rs.getInt("max_uses"), rs.getInt("uses"),
                rs.getObject("expires_at", OffsetDateTime.class), rs.getString("note"), rs.getBoolean("active"),
                rs.getObject("created_at", OffsetDateTime.class));
    }

    /** Takes one use if the code still has one; its percent, or empty. */
    Optional<Integer> take(String code) {
        return jdbc.sql("""
                        update payments.coupons set uses = uses + 1
                        where code = ? and active and expires_at > now() and uses < max_uses returning percent""")
                .param(code).query(Integer.class).optional();
    }

    /** Gives a use back when the payment page could not be opened. */
    void giveBack(String code) {
        jdbc.sql("update payments.coupons set uses = uses - 1 where code = ? and uses > 0").param(code).update();
    }

    int disable(String code) {
        return jdbc.sql("update payments.coupons set active = false where code = ? and active").param(code).update();
    }
}
