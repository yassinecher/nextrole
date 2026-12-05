package tn.nextrole.account.payment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Promo codes, for admins only (security: /api/account/admin/**). */
@RestController
@RequestMapping("/api/account/admin/coupons")
class AdminCouponController {

    /** No code: one is made (« NR-7K2M… »). */
    record CreateRequest(@Size(max = 32) String code, int percent, int maxUses, int days, @Size(max = 80) String note) {
    }

    private final PaymentService payments;

    AdminCouponController(PaymentService payments) {
        this.payments = payments;
    }

    @GetMapping
    List<PaymentService.CouponView> list() {
        return payments.coupons();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    PaymentService.CouponView create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateRequest body) {
        return payments.createCoupon(UUID.fromString(jwt.getSubject()), body.code(), body.percent(), body.maxUses(), body.days(),
                body.note());
    }

    @PostMapping("/{code}/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void disable(@PathVariable String code) {
        payments.disableCoupon(code);
    }
}
