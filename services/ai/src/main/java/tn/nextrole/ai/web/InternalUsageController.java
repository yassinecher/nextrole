package tn.nextrole.ai.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.ai.model.UsageRecorder;
import tn.nextrole.platform.web.InternalKey;

/**
 * §8: the other services tell ai about their requests to outside APIs (Apify, GitHub, job boards' APIs), so that one
 * page shows every consumption. For coach and career only (the gateway never routes /internal). Figures only.
 *
 * @see UsageRecorder
 */
@RestController
class InternalUsageController {

    /**
     * @param units    what the API bills (requests, results…), in {@code unit}
     * @param costUsd  the provider's own cost of the request when it gives one (Apify's usageTotalUsd); else the price
     *                 version of provider + model is used, and without one the line stays incomplete
     */
    record UsageBody(@NotBlank @Size(max = 60) String feature, @NotBlank @Size(max = 60) String provider,
                     @NotBlank @Size(max = 120) String model, @NotNull Boolean ok, @Size(max = 60) String error,
                     @DecimalMin("0") BigDecimal units, @Pattern(regexp = "request|result|second|character|token") String unit,
                     @DecimalMin("0") BigDecimal costUsd, @Min(0) @Max(3_600_000) Long ms, UUID sessionId) {
    }

    private final UsageRecorder usage;
    private final InternalKey key;

    InternalUsageController(UsageRecorder usage, InternalKey key) {
        this.usage = usage;
        this.key = key;
    }

    @PostMapping("/internal/usage")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void record(@AuthenticationPrincipal Jwt jwt, @RequestHeader(name = InternalKey.HEADER, required = false) String internalKey,
                @Valid @RequestBody UsageBody body) {
        UUID user = null;
        if (jwt != null) {
            user = UUID.fromString(jwt.getSubject());
        } else {
            key.require(internalKey);
        }
        String unit = body.unit() == null ? "request" : body.unit();
        BigDecimal units = body.units() == null && "request".equals(unit) ? BigDecimal.ONE : body.units();
        usage.record(new UsageRecorder.Line("api", user, body.feature(), null, body.provider(), body.model(), body.ok(), body.error(),
                0, 0, 0, units != null || body.costUsd() != null, units, unit, body.ms() == null ? 0 : body.ms(), body.sessionId(),
                null, body.costUsd()));
    }
}
