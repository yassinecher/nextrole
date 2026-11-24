package tn.nextrole.platform.web;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Fixed-window counters in memory, enough for one instance. With several instances, move the
 * counters to Postgres or Redis behind this same interface.
 */
@Component
public class RateLimiter {

    private record Window(long start, long length, int count) {
    }

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    /** Counts one hit for {@code key}; over {@code limit} in {@code window}, answers 429. */
    public void check(String key, int limit, Duration window) {
        long now = System.currentTimeMillis();
        long length = window.toMillis();
        Window w = windows.compute(key, (k, old) ->
                old == null || now - old.start >= old.length ? new Window(now, length, 1)
                        : new Window(old.start, old.length, old.count + 1));
        if (w.count > limit) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "rate_limited",
                    "Trop de demandes. Réessayez dans quelques minutes.");
        }
    }

    @Scheduled(fixedDelay = 600_000)
    void sweep() {
        long now = System.currentTimeMillis();
        windows.entrySet().removeIf(e -> now - e.getValue().start >= e.getValue().length);
    }
}
