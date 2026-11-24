package tn.nextrole.platform.web;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.HttpStatus;

/**
 * Fixed-window counters in memory, enough for one replica. With several replicas, move the
 * counters to Redis behind this same class.
 */
public class RateLimiter {

    private static final long SWEEP_EVERY_MS = 600_000;
    private static final int MAX_KEYS = 200_000;

    private record Window(long start, long length, int count) {
    }

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final AtomicLong lastSweep = new AtomicLong(System.currentTimeMillis());

    /** Counts one hit for {@code key}; false once {@code limit} hits were counted in {@code window}. */
    public boolean tryAcquire(String key, int limit, Duration window) {
        long now = System.currentTimeMillis();
        sweepIfDue(now);
        long length = window.toMillis();
        Window w = windows.compute(key, (k, old) ->
                old == null || now - old.start >= old.length ? new Window(now, length, 1)
                        : new Window(old.start, old.length, old.count + 1));
        return w.count <= limit;
    }

    /** Same as {@link #tryAcquire}, but answers 429 to the caller. */
    public void check(String key, int limit, Duration window) {
        if (!tryAcquire(key, limit, window)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "rate_limited",
                    "Trop de demandes. Réessayez dans quelques minutes.");
        }
    }

    private void sweepIfDue(long now) {
        long last = lastSweep.get();
        boolean due = now - last >= SWEEP_EVERY_MS || windows.size() > MAX_KEYS;
        if (due && lastSweep.compareAndSet(last, now)) {
            windows.entrySet().removeIf(e -> now - e.getValue().start >= e.getValue().length);
        }
    }
}
