package tn.nextrole.career.clients;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tn.nextrole.career.CareerApplication.CareerProperties;
import tn.nextrole.platform.web.InternalKey;
import tn.nextrole.platform.web.ServiceClients;

/**
 * §8: each request career makes to a paid or limited outside API (Apify, GitHub) is told to ai, which keeps every
 * consumption in one place. Figures only, never what was asked or answered. Sent in the background: a failure here never
 * stops a search.
 */
@Component
public class UsageClient {

    private static final Logger log = LoggerFactory.getLogger(UsageClient.class);

    private final RestClient http;
    private final InternalKey key;
    private final ExecutorService background = Executors.newVirtualThreadPerTaskExecutor();

    UsageClient(CareerProperties properties, InternalKey key) {
        this.http = ServiceClients.create(properties.aiUrl(), Duration.ofSeconds(5));
        this.key = key;
    }

    /**
     * @param units   what the API bills, in {@code unit} (request, result…)
     * @param costUsd the provider's own figure of the cost, when it gives one; null: ai uses its price versions
     */
    public void record(String feature, String provider, String model, boolean ok, String error, BigDecimal units, String unit,
                       BigDecimal costUsd, long ms) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("feature", feature);
        body.put("provider", provider);
        body.put("model", model);
        body.put("ok", ok);
        body.put("error", error == null ? null : error.length() > 60 ? error.substring(0, 60) : error);
        body.put("units", units);
        body.put("unit", unit);
        body.put("costUsd", costUsd);
        body.put("ms", ms);
        background.execute(() -> {
            try {
                http.post().uri("/internal/usage").header(InternalKey.HEADER, key.value())
                        .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity();
            } catch (RuntimeException e) {
                log.info("Usage not sent to ai: {}", e.getClass().getSimpleName());
            }
        });
    }
}
