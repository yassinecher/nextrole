package tn.nextrole.career.apply;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.chrono.HijrahDate;
import java.time.temporal.ChronoField;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;
import tools.jackson.databind.JsonNode;

/**
 * When an approved application leaves: while people work, at the company's own hours when its site gives them, never on a
 * public holiday or at lunch, one at a time and at no fixed hour, as someone who writes their mails one after the other does.
 * Pure: the clock, the choices and the chance are given.
 */
public final class SendPlan {

    /** The person's choice, in their time zone. days: 1 is Monday; perDay: the most that leaves in one day. */
    public record Window(ZoneId zone, List<Integer> days, int from, int to, int perDay) {
    }

    /** The company's opening hours, in the time of its country. */
    public record Hours(List<Integer> days, LocalTime from, LocalTime to, ZoneId zone) {
    }

    /** A mail that left or will leave. */
    public record Taken(Instant at, String company) {
    }

    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");
    private static final LocalTime LUNCH = LocalTime.of(12, 30);
    private static final LocalTime AFTER_LUNCH = LocalTime.of(13, 45);
    /** Two mails are never closer than this. */
    static final int APART = 11;
    /** The days without a mail to a company that just got one. */
    static final int QUIET_DAYS = 2;
    private static final Set<MonthDay> HOLIDAYS = Set.of(MonthDay.of(1, 1), MonthDay.of(3, 20), MonthDay.of(4, 9), MonthDay.of(5, 1),
            MonthDay.of(7, 25), MonthDay.of(8, 13), MonthDay.of(10, 15), MonthDay.of(12, 17));

    private SendPlan() {
    }

    /**
     * The next good moment for one mail.
     *
     * @param hours   null when the company's site does not give them
     * @param company its key, empty when the offer does not name it
     * @param taken   what left these last days and what is planned
     */
    public static ZonedDateTime next(ZonedDateTime now, Window w, Hours hours, String company, boolean tunisia, List<Taken> taken,
                                     RandomGenerator random) {
        LocalDate today = now.withZoneSameInstant(w.zone()).toLocalDate();
        for (int d = 0; d < 60; d++) {
            LocalDate day = today.plusDays(d);
            if (!w.days().contains(day.getDayOfWeek().getValue()) || tunisia && holiday(day)
                    || hours != null && !hours.days().isEmpty() && !hours.days().contains(day.getDayOfWeek().getValue())) {
                continue;
            }
            List<ZonedDateTime> that = taken.stream().map(t -> t.at().atZone(w.zone())).filter(t -> t.toLocalDate().equals(day)).sorted().toList();
            if (that.size() >= w.perDay() || !company.isEmpty() && taken.stream().anyMatch(t -> t.company().equals(company)
                    && Math.abs(Duration.between(t.at().atZone(w.zone()).toLocalDate().atStartOfDay(), day.atStartOfDay()).toDays()) < QUIET_DAYS)) {
                continue;
            }
            ZonedDateTime open = day.atTime(w.from(), 0).atZone(w.zone());
            ZonedDateTime close = (w.to() == 24 ? day.atTime(23, 59) : day.atTime(w.to(), 0)).atZone(w.zone()).minusMinutes(8);
            if (hours != null) {
                ZonedDateTime theirs = day.atTime(hours.from()).atZone(hours.zone()).plusMinutes(10);
                ZonedDateTime end = day.atTime(hours.to()).atZone(hours.zone()).minusMinutes(20);
                open = theirs.isAfter(open) ? theirs : open;
                close = end.isBefore(close) ? end : close;
            }
            ZonedDateTime soonest = now.withZoneSameInstant(w.zone()).plusMinutes(random.nextInt(5, 20));
            // The first of the day comes some time after the opening; the next ones follow each other
            ZonedDateTime at = open.plusMinutes(random.nextInt(4, 95));
            if (!that.isEmpty() && that.getLast().isAfter(at.minusMinutes(APART))) {
                at = that.getLast().plusMinutes(random.nextInt(APART + 1, 48));
            }
            if (d == 0 && (soonest.isAfter(open) && that.isEmpty() || soonest.isAfter(at))) {
                at = soonest;
            }
            at = settle(at, that, taken, w.zone(), random);
            if (at != null && !at.isAfter(close) && at.toLocalDate().equals(day)) {
                return at;
            }
        }
        // A window no day opens (a company open on the person's only closed days): in a week, at the person's hours
        return today.plusDays(7).atTime(w.from(), random.nextInt(6, 55)).atZone(w.zone());
    }

    /** Moves a moment until nothing is wrong with it: lunch, another mail too close, a round minute, yesterday's hour. */
    private static ZonedDateTime settle(ZonedDateTime from, List<ZonedDateTime> that, List<Taken> taken, ZoneId zone, RandomGenerator random) {
        ZonedDateTime at = from.withSecond(random.nextInt(60)).withNano(0);
        for (int i = 0; i < 80; i++) {
            ZonedDateTime t = at;
            LocalTime clock = t.toLocalTime();
            if (!clock.isBefore(LUNCH) && clock.isBefore(AFTER_LUNCH)) {
                at = t.with(AFTER_LUNCH).plusMinutes(random.nextInt(1, 25)).withSecond(random.nextInt(60));
                continue;
            }
            ZonedDateTime close = that.stream().filter(x -> Math.abs(Duration.between(x, t).toMinutes()) < APART).findFirst().orElse(null);
            if (close != null) {
                at = close.plusMinutes(random.nextInt(APART + 1, 38));
                continue;
            }
            if (clock.getMinute() % 5 == 0) {
                at = t.plusMinutes(random.nextInt(1, 5));
                continue;
            }
            boolean same = i < 40 && taken.stream().map(x -> x.at().atZone(zone)).filter(x -> !x.toLocalDate().equals(t.toLocalDate()))
                    .anyMatch(x -> Math.abs(Duration.between(x.toLocalTime(), clock).toMinutes()) < 4);
            if (same) {
                at = t.plusMinutes(random.nextInt(5, 14));
                continue;
            }
            return t;
        }
        return null;
    }

    /** True when a mail may leave now: what was planned still holds after a stop of the service or a change of the settings. */
    public static boolean open(ZonedDateTime now, Window w, boolean tunisia) {
        ZonedDateTime t = now.withZoneSameInstant(w.zone());
        return w.days().contains(t.getDayOfWeek().getValue()) && t.getHour() >= w.from() && t.getHour() < w.to()
                && !(tunisia && holiday(t.toLocalDate()));
    }

    /** Tunisia's public holidays. Those of the moon calendar are computed: they can be a day off. */
    static boolean holiday(LocalDate day) {
        if (HOLIDAYS.contains(MonthDay.from(day))) {
            return true;
        }
        try {
            HijrahDate h = HijrahDate.from(day);
            int month = h.get(ChronoField.MONTH_OF_YEAR);
            int date = h.get(ChronoField.DAY_OF_MONTH);
            return month == 10 && date <= 2 || month == 12 && (date == 10 || date == 11) || month == 1 && date == 1 || month == 3 && date == 12;
        } catch (DateTimeException e) {
            return false;
        }
    }

    /** {"days": [1,2,3,4,5], "from": "08:30", "to": "17:30"} as a company's site gives them; null when there is nothing to use. */
    public static Hours hours(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        try {
            LocalTime from = LocalTime.parse(node.path("from").asString(""));
            LocalTime to = LocalTime.parse(node.path("to").asString(""));
            List<Integer> days = node.path("days").valueStream().map(d -> d.asInt(0)).filter(d -> d >= 1 && d <= 7).toList();
            return Duration.between(from, to).toHours() < 3 ? null : new Hours(days, from, to, TUNIS);
        } catch (DateTimeException e) {
            return null;
        }
    }
}
