package tn.nextrole.coach.coaching;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import tn.nextrole.coach.coaching.CoachingRepository.Busy;
import tn.nextrole.coach.coaching.CoachingRepository.Window;

/**
 * The free hours of a coach: the weekly slots, minus the booked sessions and a pause around them,
 * from 24 hours ahead to 30 days ahead, every half hour. Tunis time.
 */
public final class Slots {

    public static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");
    public static final Duration NOTICE = Duration.ofHours(24);
    public static final int PAUSE_MINUTES = 15;
    public static final int STEP_MINUTES = 30;
    public static final int HORIZON_DAYS = 30;

    private Slots() {
    }

    public static List<OffsetDateTime> free(List<Window> windows, List<Busy> busy, int minutes, Instant now, int days) {
        TreeSet<ZonedDateTime> slots = new TreeSet<>();
        Instant earliest = now.plus(NOTICE);
        LocalDate today = now.atZone(TUNIS).toLocalDate();
        for (int d = 0; d <= Math.min(days, HORIZON_DAYS); d++) {
            LocalDate day = today.plusDays(d);
            int weekday = day.getDayOfWeek().getValue();
            for (Window w : windows) {
                if (w.weekday() != weekday) {
                    continue;
                }
                for (int m = w.startMinute(); m + minutes <= w.endMinute(); m += STEP_MINUTES) {
                    ZonedDateTime start = day.atStartOfDay(TUNIS).plusMinutes(m);
                    Instant s = start.toInstant();
                    if (s.isBefore(earliest) || taken(busy, s, s.plusSeconds(minutes * 60L))) {
                        continue;
                    }
                    slots.add(start);
                }
            }
        }
        List<OffsetDateTime> result = new ArrayList<>(slots.size());
        slots.forEach(z -> result.add(z.toOffsetDateTime()));
        return result;
    }

    /** Whether a given start is one of the free hours. */
    public static boolean isFree(List<Window> windows, List<Busy> busy, int minutes, Instant now, OffsetDateTime start) {
        return free(windows, busy, minutes, now, HORIZON_DAYS).stream().anyMatch(s -> s.isEqual(start));
    }

    static boolean taken(List<Busy> busy, Instant start, Instant end) {
        for (Busy b : busy) {
            Instant from = b.startsAt().toInstant().minusSeconds(PAUSE_MINUTES * 60L);
            Instant to = b.startsAt().toInstant().plusSeconds((b.minutes() + PAUSE_MINUTES) * 60L);
            if (start.isBefore(to) && end.isAfter(from)) {
                return true;
            }
        }
        return false;
    }
}
