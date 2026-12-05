package tn.nextrole.account.payment;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import tn.nextrole.account.audit.AuditLog;
import tn.nextrole.account.payment.OrderRepository.EarningRow;
import tn.nextrole.account.payment.OrderRepository.OrderRow;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tn.nextrole.platform.events.Outbox;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;

/**
 * Orders paid through the Konnect sandbox: a Pass Coach, or a coach session. Konnect is asked about
 * an order when the payer's browser comes back, while the return page waits, and by a sweep every
 * minute (the payer may close the tab before coming back). Paid means Konnect says
 * {@code completed} for this order, this amount, in dinars; then coach learns it through an event,
 * in the same transaction. Refunds are virtual.
 */
@Service
public class PaymentService {

    /** Pass Coach: days → price in millimes (15, 39 and 89 DT, to validate with the user). */
    static final Map<Integer, Integer> PASSES = new TreeMap<>(Map.of(7, 15_000, 30, 39_000, 90, 89_000));
    static final String RETURN_PATH = "/api/account/payments/konnect/return";
    static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");

    /** coach gives a booking 30 minutes to be paid (BookingService.PAYMENT_WINDOW). */
    private static final Duration BOOKING_WINDOW = Duration.ofMinutes(30);
    private static final Duration PAGE_CHECK = Duration.ofSeconds(5);
    private static final Duration SWEEP_CHECK = Duration.ofMinutes(2);
    /** After its page closed, an unpaid order waits this long before it is called expired. */
    private static final Duration GRACE = Duration.ofMinutes(5);
    /** Konnect never answered about it: the order is given up. */
    private static final Duration GIVE_UP = Duration.ofHours(24);
    private static final Pattern REASON = Pattern.compile("[a-z_]{1,40}");
    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    public record Started(UUID orderId, String payUrl) {
    }

    /** {@code payUrl} only while the order can still be paid. */
    public record OrderView(UUID id, String kind, Integer passDays, UUID bookingId, String title, int amountMillimes,
                            String status, String payUrl, OffsetDateTime createdAt, OffsetDateTime expiresAt,
                            OffsetDateTime paidAt, OffsetDateTime refundedAt) {

        static OrderView of(OrderRow o) {
            return new OrderView(o.id(), o.kind(), o.passDays(), o.bookingId(), o.title(), o.amountMillimes(), o.status(),
                    o.open() ? o.payUrl() : null, o.createdAt(), o.expiresAt(), o.paidAt(), o.refundedAt());
        }
    }

    public record Pass(int days, int priceMillimes) {
    }

    /** S45. Payouts are simulated: the Monday after the session, nothing moves (demo). */
    public record Earnings(String month, List<String> months, int commissionPercent, int count, int paidMillimes,
                           int commissionMillimes, int netMillimes, int refundedMillimes, int paidOutMillimes,
                           Payout next, List<Week> weeks, List<Line> lines, List<Payout> payouts) {
    }

    public record Week(LocalDate monday, int paidMillimes, boolean current) {
    }

    public record Payout(LocalDate on, int netMillimes, int count, boolean done) {
    }

    public record Line(UUID id, String client, String title, OffsetDateTime sessionAt, OffsetDateTime paidAt,
                       int paidMillimes, int commissionMillimes, int netMillimes, String status, LocalDate payoutOn,
                       boolean paidOut) {
    }

    private final PaymentProperties properties;
    private final OrderRepository orders;
    private final CouponRepository coupons;
    private final KonnectClient konnect;
    private final CoachBookings coach;
    private final AuditLog audit;
    private final Outbox outbox;
    private final Rls rls;
    private final RateLimiter limiter;
    private final TransactionTemplate tx;

    PaymentService(PaymentProperties properties, OrderRepository orders, CouponRepository coupons, KonnectClient konnect,
                   CoachBookings coach,
                   AuditLog audit, Outbox outbox, Rls rls, RateLimiter limiter, PlatformTransactionManager transactions) {
        this.properties = properties;
        this.orders = orders;
        this.coupons = coupons;
        this.konnect = konnect;
        this.coach = coach;
        this.audit = audit;
        this.outbox = outbox;
        this.rls = rls;
        this.limiter = limiter;
        this.tx = new TransactionTemplate(transactions);
        String problem = properties.problem();
        if (problem != null) {
            log.warn("Payments are off: {}", problem);
        } else {
            log.info("Payments through the Konnect sandbox {}", properties.konnectBaseUrl());
        }
    }

    public boolean ready() {
        return properties.ready();
    }

    public List<Pass> passes() {
        return PASSES.entrySet().stream().map(e -> new Pass(e.getKey(), e.getValue())).toList();
    }

    // ---------------------------------------------------------------- start

    public Started start(UUID me, String kind, Integer days, UUID bookingId) {
        return start(me, kind, days, bookingId, null);
    }

    /** With a promo code: a share off the price; at 100 % the order is paid at once, without Konnect. */
    public Started start(UUID me, String kind, Integer days, UUID bookingId, String coupon) {
        String code = couponCode(coupon);
        Integer percent = code == null ? null : couponPercent(me, code);
        if (!properties.ready() && (percent == null || percent < 100)) {
            throw ApiException.unavailable("payments_off", "Le paiement n’est pas encore configuré.");
        }
        limiter.check("pay:" + me, 10, Duration.ofMinutes(10));
        Discount discount = code == null ? null : new Discount(code, percent);
        return switch (kind) {
            case "pass" -> startPass(me, days, discount);
            case "coach_session" -> startSession(me, bookingId, discount);
            default -> throw ApiException.badRequest("unknown_kind", "Achat inconnu.");
        };
    }

    private Started startPass(UUID me, Integer days, Discount discount) {
        Integer price = days == null ? null : PASSES.get(days);
        if (price == null) {
            throw ApiException.badRequest("unknown_pass", "Ce pass n’existe pas.");
        }
        Optional<OrderRow> open = discount != null ? Optional.empty()
                : rls.asSystem(() -> orders.openPass(me, days, OffsetDateTime.now().plusMinutes(5)));
        if (open.isPresent()) {
            return new Started(open.get().id(), open.get().payUrl());
        }
        String title = "Pass Coach " + days + " jours";
        return open(me, "pass", days, null, null, title, null, price, 0, (int) properties.lifespan().toMinutes(),
                title + " · nextrole", discount);
    }

    private Started startSession(UUID me, UUID bookingId, Discount discount) {
        if (bookingId == null) {
            throw ApiException.badRequest("booking_required", "Choisissez la réservation à payer.");
        }
        CoachBookings.Booking b;
        try {
            b = coach.find(bookingId).orElseThrow(ApiException::notFound);
        } catch (RestClientException e) {
            log.warn("coach did not answer about booking {}: {}", bookingId, e.getMessage());
            throw ApiException.unavailable("coach_unavailable", "Le service des coachs ne répond pas. Réessayez dans un instant.");
        }
        if (!b.candidateId().equals(me)) {
            throw ApiException.notFound();
        }
        if (!"awaiting_payment".equals(b.status()) || b.priceMillimes() < 1000) {
            throw ApiException.conflict("not_payable", "Cette réservation n’attend pas de paiement.");
        }
        OffsetDateTime now = OffsetDateTime.now();
        Optional<OrderRow> open = rls.asSystem(() -> orders.openForBooking(bookingId));
        if (open.isPresent()) {
            OrderRow o = open.get();
            if (discount == null && o.payUrl() != null && o.expiresAt().isAfter(now.plusMinutes(2))) {
                return new Started(o.id(), o.payUrl());
            }
            // An old page (or a code given now): it may have been paid; otherwise it makes room for a new one.
            OrderRow checked = check(o, Duration.ZERO);
            if ("paid".equals(checked.status())) {
                throw ApiException.conflict("already_paid", "Cette réservation est déjà payée.");
            }
            rls.asSystem(() -> orders.expire(o.id()));
        }
        long left = Duration.between(now, b.createdAt().plus(BOOKING_WINDOW)).toMinutes();
        if (left < 5) {
            throw ApiException.conflict("too_late", "Le délai de paiement de cette réservation est passé. Réservez à nouveau.");
        }
        int minutes = (int) Math.min(properties.lifespan().toMinutes(), left);
        int commission = (int) Math.round(b.priceMillimes() * properties.commissionPercent() / 100.0);
        return open(me, "coach_session", null, b.id(), b.coachId(), cut(b.title(), 120), b.startsAt(), b.priceMillimes(),
                commission, minutes, "Séance de coaching · nextrole", discount);
    }

    /** A promo code given with a purchase, and its share off. */
    private record Discount(String code, int percent) {
    }

    /** « test-100 » → « TEST-100 »; null when no code was given. */
    static String couponCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String code = raw.strip().toUpperCase(java.util.Locale.ROOT);
        if (!COUPON.matcher(code).matches()) {
            throw ApiException.badRequest("bad_coupon", "Ce code promo n’est pas valable.");
        }
        return code;
    }

    private static final Pattern COUPON = Pattern.compile("[A-Z0-9-]{4,32}");

    /** The share a code takes off, if it can still be used; codes are not guessed by trying (rate limit). */
    public int couponPercent(UUID me, String code) {
        limiter.check("coupon:" + me, 20, Duration.ofMinutes(10));
        return rls.asSystem(() -> coupons.find(code)).filter(c -> c.usable(OffsetDateTime.now()))
                .map(CouponRepository.Coupon::percent)
                .orElseThrow(() -> ApiException.badRequest("bad_coupon", "Ce code promo n’est pas valable."));
    }

    private Started open(UUID me, String kind, Integer days, UUID bookingId, UUID coachId, String title,
                         OffsetDateTime sessionAt, int price, int fullCommission, int minutes, String description,
                         Discount discount) {
        int off = discount == null ? 0 : (int) Math.round(price * discount.percent() / 100.0);
        // Konnect asks for 1 DT at least: a code never leaves less than that, but 0 is free.
        if (price - off > 0 && price - off < 1000) {
            off = Math.max(0, price - 1000);
        }
        int amount = price - off;
        int commission = price == 0 ? 0 : (int) Math.round(fullCommission * (double) amount / price);
        int discounted = off;
        if (discount != null && rls.asSystem(() -> coupons.take(discount.code())).isEmpty()) {
            throw ApiException.badRequest("bad_coupon", "Ce code promo n’est pas valable.");
        }
        String code = discount == null ? null : discount.code();
        OffsetDateTime expiresAt = OffsetDateTime.now().plusMinutes(minutes);
        UUID id;
        try {
            id = rls.asSystem(() -> orders.insert(me, kind, days, bookingId, coachId, title, sessionAt, amount, commission,
                    expiresAt, code, discounted));
        } catch (DuplicateKeyException e) {
            giveBack(code);
            throw ApiException.conflict("payment_in_progress", "Un paiement est déjà en cours. Réessayez dans un instant.");
        }
        if (amount == 0) {
            // Nothing to pay: paid now, the same way as a Konnect payment (event to coach, journal).
            paid(id, OffsetDateTime.now());
            audit.record("billing.coupon_used", "order", id, Map.of("kind", kind, "coupon", code, "discountMillimes", discounted));
            return new Started(id, "/paiement/retour?commande=" + id);
        }
        KonnectClient.Started page;
        try {
            page = konnect.start(id, amount, description, minutes, properties.publicBaseUrl() + RETURN_PATH);
        } catch (RuntimeException e) {
            log.warn("Konnect did not start the payment of order {}: {}", id, e.getClass().getSimpleName());
            giveBack(code);
            rls.asSystem(() -> orders.failed(id));
            audit.record("billing.start_failed", "order", id, Map.of("kind", kind));
            throw new ApiException(HttpStatus.BAD_GATEWAY, "payment_unavailable",
                    "Le paiement ne répond pas. Réessayez dans un instant.");
        }
        rls.asSystem(() -> orders.started(id, page.paymentRef(), page.payUrl()));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("kind", kind);
        details.put("amountMillimes", amount);
        if (days != null) {
            details.put("passDays", days);
        }
        if (bookingId != null) {
            details.put("bookingId", bookingId);
        }
        if (code != null) {
            details.put("coupon", code);
            details.put("discountMillimes", discounted);
        }
        audit.record("billing.order_created", "order", id, details);
        return new Started(id, page.payUrl());
    }

    private void giveBack(String code) {
        if (code != null) {
            rls.asSystem(() -> coupons.giveBack(code));
        }
    }

    // ---------------------------------------------------------------- promo codes (admin)

    public record CouponView(String code, int percent, int maxUses, int uses, OffsetDateTime expiresAt, String note,
                             boolean active, boolean usable, OffsetDateTime createdAt) {
    }

    private static final String CODE_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    public CouponView createCoupon(UUID admin, String rawCode, int percent, int maxUses, int days, String note) {
        if (percent < 1 || percent > 100 || maxUses < 1 || maxUses > 10_000 || days < 1 || days > 365) {
            throw ApiException.badRequest("bad_coupon", "Réduction de 1 à 100 %, 1 à 10 000 utilisations, 1 à 365 jours.");
        }
        String code = couponCode(rawCode);
        if (code == null) {
            StringBuilder b = new StringBuilder("NR-");
            for (int i = 0; i < 8; i++) {
                b.append(CODE_LETTERS.charAt(RANDOM.nextInt(CODE_LETTERS.length())));
            }
            code = b.toString();
        }
        String c = code;
        String n = note == null || note.isBlank() ? null : cut(note.strip(), 80);
        try {
            rls.asSystem(() -> coupons.insert(c, percent, maxUses, OffsetDateTime.now().plusDays(days), n, admin));
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("coupon_exists", "Ce code existe déjà.");
        }
        audit.record("billing.coupon_created", "coupon", c, Map.of("code", c, "percent", percent, "maxUses", maxUses));
        return coupons().stream().filter(x -> x.code().equals(c)).findFirst().orElseThrow();
    }

    public List<CouponView> coupons() {
        OffsetDateTime now = OffsetDateTime.now();
        return rls.asSystem(() -> coupons.list(200)).stream().map(c -> new CouponView(c.code(), c.percent(), c.maxUses(),
                c.uses(), c.expiresAt(), c.note(), c.active(), c.usable(now), c.createdAt())).toList();
    }

    public void disableCoupon(String rawCode) {
        String code = couponCode(rawCode);
        if (code == null || rls.asSystem(() -> coupons.disable(code)) == 0) {
            throw ApiException.notFound();
        }
        audit.record("billing.coupon_disabled", "coupon", code, Map.of("code", code));
    }

    // ---------------------------------------------------------------- checks

    /** The payer's order, asked again to Konnect while it waits. Another person's order is not found. */
    public OrderView order(UUID me, UUID id) {
        OrderRow o = orders.find(id).filter(x -> me.equals(x.userId())).orElseThrow(ApiException::notFound);
        return OrderView.of(check(o, PAGE_CHECK));
    }

    /**
     * Konnect sent the payer's browser back with {@code ?payment_ref=}. Anyone can call this address,
     * so it only makes nextrole ask Konnect, and says nothing but where to go next.
     */
    public Optional<UUID> returned(String paymentRef, String ip) {
        limiter.check("pay-return:" + ip, 30, Duration.ofMinutes(1));
        if (paymentRef == null || !KonnectClient.REF.matcher(paymentRef).matches()) {
            return Optional.empty();
        }
        Optional<OrderRow> order = rls.asSystem(() -> orders.findByRef(paymentRef));
        // Coming back is the sign the payment moved: ask now (the address is limited per IP above).
        order.ifPresent(o -> check(o, Duration.ZERO));
        return order.map(OrderRow::id);
    }

    @Scheduled(fixedDelayString = "${nextrole.payments.sweep-delay:60s}", initialDelayString = "${nextrole.payments.sweep-delay:60s}")
    public void sweep() {
        if (!properties.ready()) {
            return;
        }
        try {
            OffsetDateTime now = OffsetDateTime.now();
            for (OrderRow o : rls.asSystem(() -> orders.toCheck(now.minus(SWEEP_CHECK), 20))) {
                if (o.paymentRef() == null) {
                    if (now.isAfter(o.expiresAt())) {
                        rls.asSystem(() -> orders.expire(o.id()));
                    }
                } else {
                    check(o, SWEEP_CHECK);
                }
            }
        } catch (RuntimeException e) {
            log.warn("Payment sweep failed: {}", e.getMessage());
        }
    }

    /** Asks Konnect about an order not yet paid, at most once per {@code every}; returns it as it is now. */
    OrderRow check(OrderRow o, Duration every) {
        boolean askable = o.open() || "expired".equals(o.status());
        if (o.paymentRef() == null || !askable || !properties.ready()) {
            return o;
        }
        OffsetDateTime now = OffsetDateTime.now();
        if (!rls.asSystem(() -> orders.claimCheck(o.id(), every))) {
            return o;
        }
        KonnectClient.Payment payment;
        try {
            payment = konnect.payment(o.paymentRef());
        } catch (RuntimeException e) {
            log.warn("Konnect did not answer about order {}: {}", o.id(), e.getClass().getSimpleName());
            if (o.open() && o.createdAt().isBefore(now.minus(GIVE_UP))) {
                rls.asSystem(() -> orders.expire(o.id()));
            }
            return reload(o);
        }
        if (payment.completed()) {
            String problem = mismatch(o, payment);
            if (problem == null) {
                paid(o.id(), now);
            } else {
                log.error("Order {} not marked paid: {}", o.id(), problem);
                rls.asSystem(() -> {
                    orders.failed(o.id());
                    audit.record("billing.mismatch", "order", o.id(), Map.of("problem", problem));
                });
            }
        } else if (o.open() && now.isAfter(o.expiresAt().plus(GRACE))) {
            rls.asSystem(() -> orders.expire(o.id()));
        }
        return reload(o);
    }

    /** Konnect's answer must be about this order: same id, same amount, in dinars. */
    private static String mismatch(OrderRow o, KonnectClient.Payment p) {
        if (p.orderId() != null && !p.orderId().equals(o.id().toString())) {
            return "another order id";
        }
        if (p.amount() != null && p.amount() != o.amountMillimes()) {
            return "amount " + p.amount() + " instead of " + o.amountMillimes();
        }
        if (p.token() != null && !"TND".equalsIgnoreCase(p.token())) {
            return "currency " + p.token();
        }
        return null;
    }

    /** One transaction: the order is paid, coach is told (outbox) and the journal says it. */
    private void paid(UUID id, OffsetDateTime paidAt) {
        rls.asSystem(() -> tx.executeWithoutResult(s -> orders.markPaid(id, paidAt).ifPresent(o -> {
            Map<String, Object> payload = new LinkedHashMap<>();
            if ("pass".equals(o.kind())) {
                if (o.userId() != null) {
                    payload.put("userId", o.userId());
                    payload.put("orderId", o.id());
                    payload.put("days", o.passDays());
                    payload.put("paidAt", paidAt.toString());
                    outbox.add(Event.Types.PASS_ACTIVATED, payload);
                }
            } else {
                payload.put("bookingId", o.bookingId());
                payload.put("orderId", o.id());
                payload.put("paidAt", paidAt.toString());
                outbox.add(Event.Types.COACH_SESSION_PAID, payload);
            }
            audit.record("billing.paid", "order", o.id(), Map.of("kind", o.kind(), "amountMillimes", o.amountMillimes()));
        })));
    }

    private OrderRow reload(OrderRow o) {
        return rls.asSystem(() -> orders.find(o.id())).orElse(o);
    }

    /** coach gave a paid booking back (declined, not confirmed in time, cancelled early, paid too late). */
    void refund(UUID orderId, UUID bookingId, String reason) {
        String why = reason != null && REASON.matcher(reason).matches() ? reason : "refund";
        orders.markRefunded(orderId, bookingId, why).ifPresentOrElse(
                o -> audit.record("billing.refunded", "order", o.id(), Map.of("reason", why, "amountMillimes", o.amountMillimes())),
                () -> log.info("Refund of order {} skipped: not paid, or already refunded", orderId));
    }

    @Component
    static class RefundDue implements EventHandler {

        private final PaymentService payments;

        RefundDue(PaymentService payments) {
            this.payments = payments;
        }

        @Override
        public String type() {
            return Event.Types.BOOKING_REFUND_DUE;
        }

        /** {"bookingId", "orderId", "userId", "amountMillimes", "reason"}. Runs as the system. */
        @Override
        public void handle(Event event) {
            var p = event.payload();
            payments.refund(UUID.fromString(p.get("orderId").asString()), UUID.fromString(p.get("bookingId").asString()),
                    p.hasNonNull("reason") ? p.get("reason").asString() : null);
        }
    }

    // ---------------------------------------------------------------- earnings (S45)

    public Earnings earnings(UUID coachId, String monthParam) {
        LocalDate today = LocalDate.now(TUNIS);
        YearMonth current = YearMonth.from(today);
        YearMonth month;
        try {
            month = monthParam == null || monthParam.isBlank() ? current : YearMonth.parse(monthParam);
        } catch (RuntimeException e) {
            throw ApiException.badRequest("bad_month", "Mois inconnu.");
        }
        if (month.isAfter(current) || month.isBefore(current.minusMonths(24))) {
            throw ApiException.badRequest("bad_month", "Mois inconnu.");
        }
        OffsetDateTime from = month.atDay(1).atStartOfDay(TUNIS).toOffsetDateTime();
        OffsetDateTime to = month.plusMonths(1).atDay(1).atStartOfDay(TUNIS).toOffsetDateTime();
        List<EarningRow> rows = rls.asSystem(() -> orders.earnings(coachId, from, to));
        // Payouts of sessions paid earlier can fall later: the next one looks at the last 3 months.
        List<EarningRow> recent = rls.asSystem(() -> orders.earnings(coachId, OffsetDateTime.now().minusMonths(3),
                OffsetDateTime.now().plusDays(1)));

        List<Line> lines = rows.stream().map(r -> line(r, today)).toList();
        int paid = 0;
        int commission = 0;
        int refunded = 0;
        int paidOut = 0;
        for (Line l : lines) {
            if ("refunded".equals(l.status())) {
                refunded += l.paidMillimes();
            } else {
                paid += l.paidMillimes();
                commission += l.commissionMillimes();
                if (l.paidOut()) {
                    paidOut += l.netMillimes();
                }
            }
        }

        Map<LocalDate, int[]> byDay = new TreeMap<>();
        for (Line l : lines) {
            if (!"refunded".equals(l.status())) {
                int[] p = byDay.computeIfAbsent(l.payoutOn(), d -> new int[2]);
                p[0] += l.netMillimes();
                p[1]++;
            }
        }
        List<Payout> payouts = new ArrayList<>();
        byDay.forEach((day, p) -> payouts.add(new Payout(day, p[0], p[1], !day.isAfter(today))));
        payouts.sort((a, b) -> b.on().compareTo(a.on()));

        Map<LocalDate, int[]> upcoming = new TreeMap<>();
        for (EarningRow r : recent) {
            Line l = line(r, today);
            if (!"refunded".equals(l.status()) && !l.paidOut()) {
                int[] p = upcoming.computeIfAbsent(l.payoutOn(), d -> new int[2]);
                p[0] += l.netMillimes();
                p[1]++;
            }
        }
        Payout next = upcoming.isEmpty() ? null : upcoming.entrySet().stream().findFirst()
                .map(e -> new Payout(e.getKey(), e.getValue()[0], e.getValue()[1], false)).orElse(null);

        return new Earnings(month.toString(), months(coachId, current), properties.commissionPercent(),
                (int) lines.stream().filter(l -> !"refunded".equals(l.status())).count(), paid, commission, paid - commission,
                refunded, paidOut, next, weeks(month, today, lines), lines, payouts);
    }

    private Line line(EarningRow r, LocalDate today) {
        LocalDate session = (r.sessionAt() != null ? r.sessionAt() : r.paidAt()).atZoneSameInstant(TUNIS).toLocalDate();
        LocalDate payout = session.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        boolean refunded = "refunded".equals(r.status());
        return new Line(r.id(), r.clientName() == null ? "Compte supprimé" : r.clientName(), r.title(), r.sessionAt(),
                r.paidAt(), r.amountMillimes(), r.commissionMillimes(), r.amountMillimes() - r.commissionMillimes(),
                r.status(), refunded ? null : payout, !refunded && !payout.isAfter(today));
    }

    /** The weeks that start in the month (and the week before, when it holds a payment), up to this one. */
    private static List<Week> weeks(YearMonth month, LocalDate today, List<Line> lines) {
        LocalDate first = month.atDay(1);
        LocalDate firstMonday = first.with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
        LocalDate thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        Map<LocalDate, Integer> sums = new TreeMap<>();
        for (Line l : lines) {
            if (!"refunded".equals(l.status())) {
                LocalDate day = l.paidAt().atZoneSameInstant(TUNIS).toLocalDate();
                sums.merge(day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), l.paidMillimes(), Integer::sum);
            }
        }
        List<Week> weeks = new ArrayList<>();
        LocalDate before = firstMonday.minusWeeks(1);
        if (!firstMonday.equals(first) && sums.containsKey(before)) {
            weeks.add(new Week(before, sums.get(before), before.equals(thisMonday)));
        }
        for (LocalDate m = firstMonday; !m.isAfter(month.atEndOfMonth()) && !m.isAfter(thisMonday); m = m.plusWeeks(1)) {
            weeks.add(new Week(m, sums.getOrDefault(m, 0), m.equals(thisMonday)));
        }
        return weeks;
    }

    /** From the first paid month (or this one) to this month, most recent first, a year at most. */
    private List<String> months(UUID coachId, YearMonth current) {
        YearMonth first = rls.asSystem(() -> orders.firstPaid(coachId))
                .map(d -> YearMonth.from(d.atZoneSameInstant(TUNIS)))
                .orElse(current);
        List<String> months = new ArrayList<>();
        for (YearMonth m = current; !m.isBefore(first) && months.size() < 12; m = m.minusMonths(1)) {
            months.add(m.toString());
        }
        return months;
    }

    private static String cut(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
