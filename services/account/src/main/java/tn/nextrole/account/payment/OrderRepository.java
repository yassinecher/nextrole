package tn.nextrole.account.payment;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * SQL on {@code payments.orders}. Row-level security: the payer and the coach read their orders,
 * only the system writes. Every status change is a guarded update, so two checks at once (the
 * browser coming back, the page polling, the sweep) change an order once.
 */
@Repository
class OrderRepository {

    record OrderRow(UUID id, UUID userId, String kind, Integer passDays, UUID bookingId, UUID coachId, String title,
                    OffsetDateTime sessionAt, int amountMillimes, int commissionMillimes, String status,
                    String paymentRef, String payUrl, OffsetDateTime createdAt, OffsetDateTime expiresAt,
                    OffsetDateTime paidAt, OffsetDateTime checkedAt, OffsetDateTime refundedAt, String refundReason) {

        boolean open() {
            return "created".equals(status) || "pending".equals(status);
        }
    }

    /** A paid (or refunded) coach session, with the client's display name, for the earnings page. */
    record EarningRow(UUID id, String clientName, String title, OffsetDateTime sessionAt, int amountMillimes,
                      int commissionMillimes, String status, OffsetDateTime paidAt, OffsetDateTime refundedAt) {
    }

    private static final String COLUMNS = """
            id, user_id, kind, pass_days, booking_id, coach_id, title, session_at, amount_millimes,
            commission_millimes, status, payment_ref, pay_url, created_at, expires_at, paid_at, checked_at,
            refunded_at, refund_reason""";

    private final JdbcClient jdbc;

    OrderRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    UUID insert(UUID userId, String kind, Integer passDays, UUID bookingId, UUID coachId, String title,
                OffsetDateTime sessionAt, int amountMillimes, int commissionMillimes, OffsetDateTime expiresAt,
                String couponCode, int discountMillimes) {
        return jdbc.sql("""
                        insert into payments.orders (user_id, kind, pass_days, booking_id, coach_id, title, session_at,
                                                     amount_millimes, commission_millimes, expires_at, coupon_code,
                                                     discount_millimes)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(userId, kind, passDays, bookingId, coachId, title, sessionAt, amountMillimes, commissionMillimes,
                        expiresAt, couponCode, discountMillimes)
                .query(UUID.class)
                .single();
    }

    Optional<OrderRow> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from payments.orders where id = ?").param(id)
                .query(OrderRepository::row).optional();
    }

    Optional<OrderRow> findByRef(String paymentRef) {
        return jdbc.sql("select " + COLUMNS + " from payments.orders where payment_ref = ?").param(paymentRef)
                .query(OrderRepository::row).optional();
    }

    /** The open order of a booking, when the payer clicks « Payer » again. */
    Optional<OrderRow> openForBooking(UUID bookingId) {
        return jdbc.sql("select " + COLUMNS + " from payments.orders where booking_id = ? and status in ('created', 'pending')")
                .param(bookingId).query(OrderRepository::row).optional();
    }

    /** A pass order of the same length still open long enough, so two clicks make one payment page. */
    Optional<OrderRow> openPass(UUID userId, int days, OffsetDateTime openUntil) {
        return jdbc.sql("select " + COLUMNS + """
                         from payments.orders
                        where user_id = ? and kind = 'pass' and pass_days = ? and status = 'pending'
                          and pay_url is not null and expires_at > ?
                        order by created_at desc limit 1""")
                .params(userId, days, openUntil).query(OrderRepository::row).optional();
    }

    List<OrderRow> ofUser(UUID userId, int limit) {
        return jdbc.sql("select " + COLUMNS + " from payments.orders where user_id = ? order by created_at desc limit ?")
                .params(userId, limit).query(OrderRepository::row).list();
    }

    int started(UUID id, String paymentRef, String payUrl) {
        return jdbc.sql("""
                        update payments.orders set status = 'pending', payment_ref = ?, pay_url = ?
                        where id = ? and status = 'created'""")
                .params(paymentRef, payUrl, id).update();
    }

    int failed(UUID id) {
        return jdbc.sql("update payments.orders set status = 'failed' where id = ? and status in ('created', 'pending')")
                .param(id).update();
    }

    /**
     * Takes the right to ask Konnect about an order: false when someone asked less than
     * {@code every} ago (database time). Keeps the calls far under Konnect's 100 a minute.
     */
    boolean claimCheck(UUID id, Duration every) {
        return jdbc.sql("""
                        update payments.orders set checked_at = now()
                        where id = ? and (checked_at is null or checked_at <= now() - make_interval(secs => ?))""")
                .params(id, (double) every.toSeconds()).update() > 0;
    }

    /** Konnect said completed. A late payment on an expired order still counts: the money was taken. */
    Optional<OrderRow> markPaid(UUID id, OffsetDateTime paidAt) {
        return jdbc.sql("update payments.orders set status = 'paid', paid_at = ? where id = ? and status in ('created', 'pending', 'expired') returning "
                        + COLUMNS)
                .params(paidAt, id).query(OrderRepository::row).optional();
    }

    int expire(UUID id) {
        return jdbc.sql("update payments.orders set status = 'expired' where id = ? and status in ('created', 'pending')")
                .param(id).update();
    }

    /** Virtual: no money moves, the order says it was given back. */
    Optional<OrderRow> markRefunded(UUID id, UUID bookingId, String reason) {
        return jdbc.sql("""
                        update payments.orders set status = 'refunded', refunded_at = now(), refund_reason = ?
                        where id = ? and booking_id = ? and status = 'paid'
                        """ + "returning " + COLUMNS)
                .params(reason, id, bookingId).query(OrderRepository::row).optional();
    }

    /** Open orders nobody asked Konnect about lately, oldest check first. */
    List<OrderRow> toCheck(OffsetDateTime checkedBefore, int limit) {
        return jdbc.sql("select " + COLUMNS + """
                         from payments.orders
                        where status in ('created', 'pending') and (checked_at is null or checked_at < ?)
                        order by checked_at nulls first, created_at limit ?""")
                .params(checkedBefore, limit).query(OrderRepository::row).list();
    }

    /** Coach sessions paid to a coach in [from, to), most recent first. Runs as the system for the names. */
    List<EarningRow> earnings(UUID coachId, OffsetDateTime from, OffsetDateTime to) {
        return jdbc.sql("""
                        select o.id, u.display_name, o.title, o.session_at, o.amount_millimes, o.commission_millimes,
                               o.status, o.paid_at, o.refunded_at
                          from payments.orders o
                          left join accounts.users u on u.id = o.user_id
                         where o.coach_id = ? and o.kind = 'coach_session' and o.status in ('paid', 'refunded')
                           and o.paid_at >= ? and o.paid_at < ?
                         order by o.paid_at desc""")
                .params(coachId, from, to)
                .query((rs, n) -> new EarningRow(rs.getObject("id", UUID.class), rs.getString("display_name"),
                        rs.getString("title"), rs.getObject("session_at", OffsetDateTime.class),
                        rs.getInt("amount_millimes"), rs.getInt("commission_millimes"), rs.getString("status"),
                        rs.getObject("paid_at", OffsetDateTime.class), rs.getObject("refunded_at", OffsetDateTime.class)))
                .list();
    }

    /** The first month a coach was paid, for the month list. */
    Optional<OffsetDateTime> firstPaid(UUID coachId) {
        return jdbc.sql("""
                        select paid_at from payments.orders
                         where coach_id = ? and kind = 'coach_session' and paid_at is not null
                         order by paid_at limit 1""")
                .param(coachId).query(OffsetDateTime.class).optional();
    }

    private static OrderRow row(ResultSet rs, int n) throws SQLException {
        return new OrderRow(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("kind"),
                (Integer) rs.getObject("pass_days"), rs.getObject("booking_id", UUID.class),
                rs.getObject("coach_id", UUID.class), rs.getString("title"),
                rs.getObject("session_at", OffsetDateTime.class), rs.getInt("amount_millimes"),
                rs.getInt("commission_millimes"), rs.getString("status"), rs.getString("payment_ref"),
                rs.getString("pay_url"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("expires_at", OffsetDateTime.class), rs.getObject("paid_at", OffsetDateTime.class),
                rs.getObject("checked_at", OffsetDateTime.class), rs.getObject("refunded_at", OffsetDateTime.class),
                rs.getString("refund_reason"));
    }
}
