package tn.nextrole.account.payment;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Payments (S17 Pass Coach, the « Payer » of a booking, the return page, S45 earnings). The amount
 * is never read from the request: the pass prices are here, a session's price comes from coach.
 */
@RestController
@RequestMapping("/api/account/payments")
class PaymentController {

    record StartRequest(@NotBlank @Pattern(regexp = "pass|coach_session") String kind, Integer days, UUID bookingId,
                        @Size(max = 40) String coupon) {
    }

    record CouponCheck(String code, int percent) {
    }

    /** {@code ready}: false until the Konnect demo keys are in .env. */
    record PassesView(boolean ready, List<PaymentService.Pass> passes) {
    }

    private final PaymentService payments;

    PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    @GetMapping("/passes")
    PassesView passes() {
        return new PassesView(payments.ready(), payments.passes());
    }

    /** Opens a Konnect payment page and answers its address; the browser goes there. */
    @PostMapping
    ResponseEntity<PaymentService.Started> start(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody StartRequest body) {
        PaymentService.Started started = payments.start(me(jwt), body.kind(), body.days(), body.bookingId(), body.coupon());
        return ResponseEntity.status(HttpStatus.CREATED).body(started);
    }

    /** What a promo code takes off, before buying; 400 when it cannot be used. */
    @GetMapping("/coupons/{code}")
    CouponCheck coupon(@AuthenticationPrincipal Jwt jwt, @PathVariable String code) {
        String c = PaymentService.couponCode(code);
        if (c == null) {
            throw tn.nextrole.platform.web.ApiException.badRequest("bad_coupon", "Ce code promo n’est pas valable.");
        }
        return new CouponCheck(c, payments.couponPercent(me(jwt), c));
    }

    @GetMapping("/{id}")
    PaymentService.OrderView order(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return payments.order(me(jwt), id);
    }

    /** Konnect's webhook: the payer's browser comes back here, then goes to the return page. */
    @GetMapping("/konnect/return")
    ResponseEntity<Void> konnectReturn(@RequestParam(name = "payment_ref", required = false) String paymentRef,
                                       HttpServletRequest request) {
        String target = payments.returned(paymentRef, request.getRemoteAddr())
                .map(id -> "/paiement/retour?commande=" + id)
                .orElse("/paiement/retour?erreur=introuvable");
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, URI.create(target).toString())
                .cacheControl(CacheControl.noStore())
                .build();
    }

    /** S45: the coach's own payments, commission and (simulated) payouts for a month, {@code 2026-11}. */
    @GetMapping("/earnings")
    PaymentService.Earnings earnings(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String month) {
        return payments.earnings(me(jwt), month);
    }

    private static UUID me(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
