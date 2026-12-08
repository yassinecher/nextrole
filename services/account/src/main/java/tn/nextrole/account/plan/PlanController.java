package tn.nextrole.account.plan;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The plans for the candidate (what each brings, no buy button: billing is off) and for the admin (S: « Forfaits »).
 * Security: /api/account/admin/** is for admins only.
 */
@RestController
class PlanController {

    /** @param billingEnabled false: no payment, no upgrade; Free is the only active plan */
    record Catalog(String current, boolean billingEnabled, List<Plans.Plan> plans) {
    }

    record AdminCatalog(boolean billingEnabled, Map<String, Long> members, List<Plans.Plan> plans) {
    }

    record ChangeBody(@Size(min = 1, max = 40) String name, @Size(max = 160) String tagline,
                      @Size(max = 20) List<@Size(max = 120) String> features, String status, Plans.Limits limits,
                      @Size(max = 30) List<Plans.Price> prices) {
    }

    record AssignBody(@NotBlank @Size(max = 20) String plan) {
    }

    private final Plans plans;

    PlanController(Plans plans) {
        this.plans = plans;
    }

    @GetMapping("/api/account/plans")
    Catalog catalog(@AuthenticationPrincipal Jwt jwt) {
        return new Catalog(plans.effective(UUID.fromString(jwt.getSubject())), plans.billingEnabled(), plans.all());
    }

    @GetMapping("/api/account/admin/plans")
    AdminCatalog admin() {
        return new AdminCatalog(plans.billingEnabled(), plans.members(), plans.all());
    }

    @PutMapping("/api/account/admin/plans/{code}")
    Plans.Plan update(@AuthenticationPrincipal Jwt jwt, @PathVariable String code, @Valid @RequestBody ChangeBody body) {
        return plans.update(UUID.fromString(jwt.getSubject()), code,
                new Plans.Change(body.name(), body.tagline(), body.features(), body.status(), body.limits(), body.prices()));
    }

    @PutMapping("/api/account/admin/users/{id}/plan")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void assign(@PathVariable UUID id, @Valid @RequestBody AssignBody body) {
        plans.assign(id, body.plan());
    }
}
