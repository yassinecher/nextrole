package tn.nextrole.career.apply;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Applications leave at human hours, whatever the day and the chance. */
class SendPlanTest {

    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");
    private static final SendPlan.Window WORK = new SendPlan.Window(TUNIS, List.of(1, 2, 3, 4, 5), 9, 17, 4);

    @Test
    void everySendingIsAtAWorkingHourAndApartFromTheOthers() {
        for (int seed = 0; seed < 120; seed++) {
            Random random = new Random(seed);
            ZonedDateTime now = ZonedDateTime.of(2026, 12, 14, 7 + seed % 14, seed % 60, 0, 0, TUNIS);
            List<SendPlan.Taken> taken = new ArrayList<>();
            List<ZonedDateTime> all = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                ZonedDateTime at = SendPlan.next(now, WORK, null, "company " + i, true, taken, random);
                assertThat(at).isAfter(now.plusMinutes(4));
                assertThat(at.getDayOfWeek()).isNotIn(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
                assertThat(at.getHour()).isBetween(9, 16);
                assertThat(at.getMinute() % 5).as("never a round minute").isNotZero();
                assertThat(at.toLocalTime().isBefore(LocalTime.of(12, 30)) || !at.toLocalTime().isBefore(LocalTime.of(13, 45))).as("not at lunch").isTrue();
                assertThat(at.toLocalDate()).as("17 December is a public holiday").isNotEqualTo(LocalDate.of(2026, 12, 17));
                for (ZonedDateTime other : all) {
                    assertThat(Math.abs(Duration.between(other, at).toMinutes())).isGreaterThanOrEqualTo(SendPlan.APART);
                }
                all.add(at);
                taken.add(new SendPlan.Taken(at.toInstant(), "company " + i));
            }
            Map<LocalDate, Long> perDay = all.stream().collect(Collectors.groupingBy(ZonedDateTime::toLocalDate, Collectors.counting()));
            assertThat(perDay.values()).allMatch(n -> n <= 4);
        }
    }

    @Test
    void theHourIsNotTheSameEveryDay() {
        Random random = new Random(7);
        List<SendPlan.Taken> taken = new ArrayList<>();
        Set<LocalTime> hours = new HashSet<>();
        ZonedDateTime now = ZonedDateTime.of(2027, 2, 1, 6, 0, 0, 0, TUNIS);
        SendPlan.Window one = new SendPlan.Window(TUNIS, List.of(1, 2, 3, 4, 5), 9, 17, 1);
        for (int i = 0; i < 12; i++) {
            ZonedDateTime at = SendPlan.next(now, one, null, "c" + i, true, taken, random);
            taken.add(new SendPlan.Taken(at.toInstant(), "c" + i));
            hours.add(at.toLocalTime().withSecond(0));
        }
        assertThat(hours).hasSize(12);
    }

    @Test
    void duringTheDayTheFirstOneLeavesSoon() {
        ZonedDateTime now = ZonedDateTime.of(2026, 12, 15, 10, 2, 0, 0, TUNIS);
        for (int seed = 0; seed < 50; seed++) {
            ZonedDateTime at = SendPlan.next(now, WORK, null, "a", true, List.of(), new Random(seed));
            assertThat(Duration.between(now, at).toMinutes()).isBetween(5L, 26L);
        }
    }

    @Test
    void aCompanyIsNeverWrittenToTwoDaysInARow() {
        ZonedDateTime now = ZonedDateTime.of(2026, 12, 14, 8, 0, 0, 0, TUNIS);
        for (int seed = 0; seed < 50; seed++) {
            Random random = new Random(seed);
            ZonedDateTime first = SendPlan.next(now, WORK, null, "vermeg", true, List.of(), random);
            List<SendPlan.Taken> taken = List.of(new SendPlan.Taken(first.toInstant(), "vermeg"));
            ZonedDateTime second = SendPlan.next(now, WORK, null, "vermeg", true, taken, random);
            assertThat(second.toLocalDate()).isAfter(first.toLocalDate().plusDays(1));
            // An offer that names no company is not held back by another one
            assertThat(SendPlan.next(now, WORK, null, "", true, List.of(new SendPlan.Taken(first.toInstant(), "")), random).toLocalDate())
                    .isEqualTo(first.toLocalDate());
        }
    }

    @Test
    void theCompanysHoursAndThePersonsTimeZoneCount() {
        SendPlan.Hours hours = SendPlan.hours(JsonMapper.builder().build().readTree("{\"days\":[2,3,4],\"from\":\"13:00\",\"to\":\"16:30\"}"));
        for (int seed = 0; seed < 50; seed++) {
            ZonedDateTime at = SendPlan.next(ZonedDateTime.of(2027, 2, 1, 8, 0, 0, 0, TUNIS), WORK, hours, "a", true, List.of(), new Random(seed));
            assertThat(at.getDayOfWeek().getValue()).isIn(2, 3, 4);
            assertThat(at.toLocalTime()).isBetween(LocalTime.of(13, 45), LocalTime.of(16, 10));
        }
        // Someone in Montréal who writes between 9 and 17 there never writes to a company in Tunisia at its night
        SendPlan.Window far = new SendPlan.Window(ZoneId.of("America/Toronto"), List.of(1, 2, 3, 4, 5), 9, 17, 4);
        SendPlan.Hours office = SendPlan.hours(JsonMapper.builder().build().readTree("{\"days\":[1,2,3,4,5],\"from\":\"08:00\",\"to\":\"17:30\"}"));
        for (int seed = 0; seed < 50; seed++) {
            ZonedDateTime at = SendPlan.next(ZonedDateTime.of(2027, 2, 1, 8, 0, 0, 0, TUNIS), far, office, "a", true, List.of(), new Random(seed));
            assertThat(at.getHour()).isGreaterThanOrEqualTo(9);
            assertThat(at.withZoneSameInstant(TUNIS).toLocalTime()).isBefore(LocalTime.of(17, 11));
        }
        assertThat(SendPlan.hours(null)).isNull();
        assertThat(SendPlan.hours(JsonMapper.builder().build().readTree("{\"from\":\"x\",\"to\":\"17:00\"}"))).isNull();
    }

    @Test
    void nothingLeavesAtNightOnHolidaysOrOnClosedDays() {
        assertThat(SendPlan.open(ZonedDateTime.of(2026, 12, 14, 10, 0, 0, 0, TUNIS), WORK, true)).isTrue();
        assertThat(SendPlan.open(ZonedDateTime.of(2026, 12, 14, 8, 59, 0, 0, TUNIS), WORK, true)).isFalse();
        assertThat(SendPlan.open(ZonedDateTime.of(2026, 12, 14, 17, 0, 0, 0, TUNIS), WORK, true)).isFalse();
        assertThat(SendPlan.open(ZonedDateTime.of(2026, 12, 13, 10, 0, 0, 0, TUNIS), WORK, true)).as("Sunday").isFalse();
        assertThat(SendPlan.open(ZonedDateTime.of(2026, 12, 17, 10, 0, 0, 0, TUNIS), WORK, true)).isFalse();
        assertThat(SendPlan.open(ZonedDateTime.of(2026, 12, 17, 10, 0, 0, 0, TUNIS), WORK, false)).as("a company abroad").isTrue();
        // Aïd el-Fitr 2026 was about 20 March, Aïd el-Idha about 27 May
        assertThat(List.of(19, 20, 21, 22).stream().filter(d -> SendPlan.holiday(LocalDate.of(2026, 3, d))).count()).isGreaterThanOrEqualTo(2);
        assertThat(List.of(26, 27, 28, 29).stream().filter(d -> SendPlan.holiday(LocalDate.of(2026, 5, d))).count()).isEqualTo(2);
        assertThat(SendPlan.holiday(LocalDate.of(2026, 12, 14))).isFalse();
    }
}
