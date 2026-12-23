/*
 * Metaheuristic, Copyright (C) 2017-2026, Innovation platforms, LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package ai.metaheuristic.ai.dispatcher.schedule;

import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleCadenceUtils.*;
import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.CadenceKind.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * In America/Los_Angeles the clock jumps from 02:00 to 03:00 on 2027-03-14 (10:00Z) and goes back from 02:00 to 01:00 on
 * 2027-11-07 (09:00Z).
 */
@Execution(ExecutionMode.CONCURRENT)
public class ScheduleCadenceUtilsTest {

    private static final String LA = "America/Los_Angeles";
    private static final long MIN = 60_000L;
    // 2026-12-22 09:00 local
    private static final long NOW = t("2026-12-22T17:00:00Z");

    private static long t(String instant) {
        return Instant.parse(instant).toEpochMilli();
    }

    private static ScheduleParams.Cadence cron(String cron) {
        return new ScheduleParams.Cadence(CRON, LA, cron, null, null);
    }

    private static ScheduleParams.Cadence every(ScheduleEnums.CadenceKind kind, @Nullable Integer minutes, @Nullable Long startOn) {
        return new ScheduleParams.Cadence(kind, LA, null, minutes, startOn);
    }

    private static ScheduleParams.Cadence once(@Nullable Long startOn) {
        return new ScheduleParams.Cadence(ONCE, LA, null, null, startOn);
    }

    /** Every occurrence in (from, to]. */
    private static List<String> between(ScheduleParams.Cadence cadence, String from, String to) {
        final List<String> times = new ArrayList<>();
        Long next = t(from);
        while ((next = next(cadence, NOW, null, next)) != null && next <= t(to)) {
            times.add(Instant.ofEpochMilli(next).toString());
        }
        return times;
    }

    private static void assertRefused(String code, ScheduleParams.Cadence cadence, @Nullable Long endOn) {
        final List<String> errors = check(cadence, endOn, NOW);
        assertEquals(1, errors.size(), "one error is expected, actual: " + errors);
        assertTrue(errors.getFirst().startsWith(code), "expected " + code + ", actual: " + errors);
    }

    // --- cron and the change of the clock

    @Test
    public void test_cron_timeWhichDoesNotExist_firesAsMuchLaterAsTheClockJumped() {
        assertEquals(List.of("2027-03-13T10:30:00Z", "2027-03-14T10:30:00Z", "2027-03-15T09:30:00Z"),
                between(cron("30 2 * * *"), "2027-03-13T00:00:00Z", "2027-03-16T00:00:00Z"));
    }

    @Test
    public void test_cron_timeWhichDoesNotExist_isFoundAlsoRightAfterTheJump() {
        // 03:10 local, the clock has jumped already, 02:30 is fired at 03:30
        assertEquals(t("2027-03-14T10:30:00Z"), next(cron("30 2 * * *"), NOW, null, t("2027-03-14T10:10:00Z")));
        assertEquals(t("2027-03-15T09:30:00Z"), next(cron("30 2 * * *"), NOW, null, t("2027-03-14T10:30:00Z")));
    }

    @Test
    public void test_cron_timeWhichExistsTwice_firesOnceTheFirstTime() {
        assertEquals(List.of("2027-11-06T08:30:00Z", "2027-11-07T08:30:00Z", "2027-11-08T09:30:00Z"),
                between(cron("30 1 * * *"), "2027-11-06T00:00:00Z", "2027-11-09T00:00:00Z"));
        // 01:10 local of the second pass
        assertEquals(t("2027-11-08T09:30:00Z"), next(cron("30 1 * * *"), NOW, null, t("2027-11-07T09:10:00Z")));
    }

    @Test
    public void test_cron_everyHour_keepsItsStepOverBothChanges() {
        for (String day : List.of("2027-03-14", "2027-11-07")) {
            long prev = t(day + "T00:00:00Z");
            for (int i = 0; i < 72; i++) {
                final Long next = next(cron("*/30 * * * *"), NOW, null, prev);
                assertNotNull(next);
                assertEquals(30 * MIN, next - prev, day + ", after " + Instant.ofEpochMilli(prev));
                prev = next;
            }
        }
    }

    @Test
    public void test_cron_twoHoursWhichBecomeOneMoment_fireOnce() {
        assertEquals(List.of("2027-03-14T10:00:00Z", "2027-03-15T09:00:00Z", "2027-03-15T10:00:00Z"),
                between(cron("0 2,3 * * *"), "2027-03-14T00:00:00Z", "2027-03-15T12:00:00Z"));
    }

    @Test
    public void test_cron_gapShorterThanAnHour_timesStayInOrder() {
        // Lord Howe: the clock jumps by half an hour, from 02:00 to 02:30, on 2027-10-03 (2027-10-02T15:30Z).
        // 02:10 doesn't exist and is fired at 02:40, 02:35 exists
        final ScheduleParams.Cadence cadence = new ScheduleParams.Cadence(CRON, "Australia/Lord_Howe", "10,35 2 * * *", null, null);
        assertEquals(List.of("2027-10-02T15:35:00Z", "2027-10-02T15:40:00Z"),
                between(cadence, "2027-10-02T15:00:00Z", "2027-10-02T18:00:00Z"));
    }

    @Test
    public void test_at() {
        final ZoneId zone = ZoneId.of(LA);
        assertEquals(t("2026-12-22T17:00:00Z"), at(LocalDateTime.parse("2026-12-22T09:00"), zone));
        assertEquals(t("2027-03-14T10:30:00Z"), at(LocalDateTime.parse("2027-03-14T02:30"), zone));
        assertEquals(t("2027-11-07T08:30:00Z"), at(LocalDateTime.parse("2027-11-07T01:30"), zone));
    }

    // --- cron: start and end

    @Test
    public void test_cron_startAndEnd() {
        final ScheduleParams.Cadence cadence = cron("0 9 * * *");
        cadence.startOn = t("2026-12-24T17:00:00Z");
        assertEquals(t("2026-12-24T17:00:00Z"), next(cadence, NOW, null, NOW), "the start is an occurrence itself");
        assertEquals(t("2026-12-25T17:00:00Z"), next(cadence, NOW, null, t("2026-12-24T17:00:00Z")));

        assertEquals(t("2026-12-25T17:00:00Z"), next(cadence, NOW, t("2026-12-25T17:00:00Z"), t("2026-12-24T17:00:00Z")),
                "the end is an occurrence itself");
        assertNull(next(cadence, NOW, t("2026-12-25T16:59:59Z"), t("2026-12-24T17:00:00Z")));
    }

    @Test
    public void test_cron_onceBeforeTheEndDate() {
        final ScheduleParams.Cadence cadence = cron("0 22 28 12 *");
        final long endOn = t("2027-12-29T08:00:00Z");

        // the one of 2026 and the one of 2027
        assertEquals(List.of(t("2026-12-29T06:00:00Z")), preview(cadence, NOW, t("2026-12-30T08:00:00Z"), NOW, 5));
        final Long next = next(cadence, NOW, endOn, t("2027-01-01T00:00:00Z"));
        assertEquals(t("2027-12-29T06:00:00Z"), next);
        assertNull(next(cadence, NOW, endOn, next));
    }

    // --- interval

    @Test
    public void test_interval_keepsItsGridAfterAGap() {
        final long start = t("2026-12-22T17:00:00Z");
        final ScheduleParams.Cadence cadence = every(INTERVAL, 7, start);

        assertEquals(start, next(cadence, NOW, null, start - 1));
        assertEquals(start + 7 * MIN, next(cadence, NOW, null, start));

        final long afterTwoWeeks = start + 14 * 24 * 60 * MIN + 30_000;
        final Long next = next(cadence, NOW, null, afterTwoWeeks);
        assertNotNull(next);
        assertTrue(next > afterTwoWeeks);
        assertTrue(next - afterTwoWeeks <= 7 * MIN);
        assertEquals(0, (next - start) % (7 * MIN), "the grid is counted from the start");
    }

    @Test
    public void test_interval_dueCountsWhatLiesBetween() {
        final long start = t("2026-12-22T17:00:00Z");
        final ScheduleParams.Cadence cadence = every(INTERVAL, 5, start);

        assertEquals(new Due(start, 1), due(cadence, NOW, start, start));
        assertEquals(new Due(start, 1), due(cadence, NOW, start, start + 4 * MIN));
        assertEquals(new Due(start + 20 * MIN, 5), due(cadence, NOW, start, start + 22 * MIN));
        // two weeks of 5 minutes
        assertEquals(new Due(start + 14L * 24 * 60 * MIN, 14 * 24 * 12 + 1), due(cadence, NOW, start, start + 14L * 24 * 60 * MIN));
    }

    @Test
    public void test_interval_withoutAStart_isCountedFromTheNextWholeMinuteAfterItsCreation() {
        final ScheduleParams.Cadence cadence = every(INTERVAL, 5, null);
        final long createdOn = t("2026-12-22T17:00:30Z");
        assertEquals(t("2026-12-22T17:01:00Z"), next(cadence, createdOn, null, createdOn));
        assertEquals(t("2026-12-22T17:06:00Z"), next(cadence, createdOn, null, t("2026-12-22T17:01:00Z")));
    }

    // --- after the end of the previous run

    @Test
    public void test_afterEnd() {
        final ScheduleParams.Cadence cadence = every(AFTER_END, 10, null);
        assertEquals(t("2026-12-22T17:01:00Z"), next(cadence, NOW, null, t("2026-12-22T17:00:30Z")), "the first time");
        assertEquals(List.of(t("2026-12-22T17:01:00Z")), preview(cadence, NOW, null, NOW, 5), "the other ones aren't known");

        assertEquals(t("2026-12-22T17:10:00Z"), nextAfterEnd(cadence, null, t("2026-12-22T17:00:00Z")));
        assertEquals(t("2026-12-22T17:11:00Z"), nextAfterEnd(cadence, null, t("2026-12-22T17:00:01Z")), "not earlier than the period");
        assertNull(nextAfterEnd(cadence, t("2026-12-22T17:10:00Z"), t("2026-12-22T17:00:01Z")), "the end date");
        assertEquals(new Due(NOW, 1), due(cadence, NOW, NOW, NOW + 60 * MIN));

        final ScheduleParams.Cadence later = every(AFTER_END, 10, t("2026-12-23T17:00:00Z"));
        assertEquals(t("2026-12-23T17:00:00Z"), next(later, NOW, null, NOW), "the start is the earliest time");
        assertEquals(t("2026-12-23T17:01:00Z"), next(later, NOW, null, t("2026-12-23T17:00:00Z")));
        assertEquals(t("2026-12-23T17:00:00Z"), nextAfterEnd(later, null, NOW), "the start was moved while a run was going");
        assertEquals(t("2026-12-23T17:15:00Z"), nextAfterEnd(later, null, t("2026-12-23T17:05:00Z")));
    }

    // --- once

    @Test
    public void test_once() {
        final long time = t("2026-12-22T18:00:00Z");
        final ScheduleParams.Cadence cadence = once(time);
        assertEquals(List.of(), check(cadence, null, NOW));
        assertEquals(time, next(cadence, NOW, null, NOW));
        assertNull(next(cadence, NOW, null, time));
        assertEquals(List.of(time), preview(cadence, NOW, null, NOW, 5));
        assertEquals(new Due(time, 1), due(cadence, NOW, time, time + 60 * MIN));
    }

    // --- due and preview of a cron expression

    @Test
    public void test_cron_dueAndPreview() {
        final ScheduleParams.Cadence cadence = cron("0 9 * * *");
        final long first = t("2026-12-22T17:00:00Z");
        assertEquals(new Due(first, 1), due(cadence, NOW, first, first + 120_000));
        assertEquals(new Due(t("2026-12-26T17:00:00Z"), 5), due(cadence, NOW, first, t("2026-12-27T00:00:00Z")));

        assertEquals(List.of(t("2026-12-23T17:00:00Z"), t("2026-12-24T17:00:00Z"), t("2026-12-25T17:00:00Z")),
                preview(cadence, NOW, null, NOW, 3));
        assertEquals(List.of(t("2026-12-23T17:00:00Z")), preview(cadence, NOW, t("2026-12-24T00:00:00Z"), NOW, 3));
    }

    @Test
    public void test_inWords() {
        assertEquals("cron 0 9 * * *", inWords(cron("0 9 * * *")));
        assertEquals("every 5 min", inWords(every(INTERVAL, 5, null)));
        assertEquals("10 min after the end of the previous run", inWords(every(AFTER_END, 10, null)));
        assertEquals("once at 2026-12-22 09:00", inWords(once(NOW)));
    }

    // --- the clock

    @Test
    public void test_nextTickOn() {
        final Instant now = Instant.parse("2026-12-22T09:05:00Z");
        assertEquals(Instant.parse("2026-12-22T09:01:00Z"), nextTickOn(Instant.parse("2026-12-22T09:00:00.200Z"), now));
        assertEquals(Instant.parse("2026-12-22T09:02:00Z"), nextTickOn(Instant.parse("2026-12-22T09:01:30Z"), now), "the tick took longer than a minute");
        assertEquals(Instant.parse("2026-12-22T09:01:00Z"), nextTickOn(Instant.parse("2026-12-22T09:00:00Z"), now));
        assertEquals(Instant.parse("2026-12-22T09:00:00Z"), nextTickOn(Instant.parse("2026-12-22T08:59:59.998Z"), now), "a timer which fired early");

        assertEquals(Instant.parse("2026-12-22T09:02:00Z"), nextTickOn(null, Instant.parse("2026-12-22T09:00:30Z")), "after the start");
        assertEquals(Instant.parse("2026-12-22T09:01:00Z"), nextTickOn(null, Instant.parse("2026-12-22T09:00:00Z")));
    }

    // --- check

    @Test
    public void test_check_canBeSaved() {
        assertEquals(List.of(), check(cron("0 9 * * *"), null, NOW));
        assertEquals(List.of(), check(cron("0 9 13 * *"), null, NOW));
        assertEquals(List.of(), check(cron("0 9 * * MON-FRI"), null, NOW));
        assertEquals(List.of(), check(cron("0 9 29 2 *"), null, NOW), "February 29th fires, not every year");
        assertEquals(List.of(), check(every(INTERVAL, 5, null), null, NOW));
        assertEquals(List.of(), check(every(INTERVAL, 5, NOW - 60 * MIN), null, NOW), "a start in the past is the grid");
        assertEquals(List.of(), check(every(AFTER_END, 1, null), NOW + 60 * MIN, NOW));
    }

    @Test
    public void test_check_cron() {
        assertRefused("01.872.260", new ScheduleParams.Cadence(CRON, LA, null, null, null), null);
        assertRefused("01.872.280", cron("0 0 9 * * *"), null);
        assertRefused("01.872.280", cron("@daily"), null);
        assertRefused("01.872.300", cron("0 9 13 * 5"), null);
        assertRefused("01.872.320", cron("0 25 * * *"), null);
        assertRefused("01.872.340", cron("0 9 30 2 *"), null);
        assertRefused("01.872.100", new ScheduleParams.Cadence(CRON, LA, "0 9 * * *", 5, null), null);
        assertRefused("01.872.220", cron("0 9 * * *"), NOW + 60 * MIN);
    }

    @Test
    public void test_check_common() {
        final ScheduleParams.Cadence noKind = new ScheduleParams.Cadence();
        noKind.timeZone = LA;
        assertRefused("01.872.020", noKind, null);
        assertRefused("01.872.040", new ScheduleParams.Cadence(CRON, "America/Nowhere", "0 9 * * *", null, null), null);
        assertRefused("01.872.040", new ScheduleParams.Cadence(CRON, "", "0 9 * * *", null, null), null);
        assertRefused("01.872.060", every(INTERVAL, 5, NOW + 1), null);
    }

    @Test
    public void test_check_period() {
        assertRefused("01.872.120", every(INTERVAL, 0, null), null);
        assertRefused("01.872.120", every(INTERVAL, null, null), null);
        assertRefused("01.872.120", every(AFTER_END, -1, null), null);
        assertRefused("01.872.080", new ScheduleParams.Cadence(INTERVAL, LA, "0 9 * * *", 5, null), null);
    }

    @Test
    public void test_check_once() {
        final long time = NOW + 60 * MIN;
        assertRefused("01.872.180", once(null), null);
        assertRefused("01.872.200", once(NOW), null);
        assertRefused("01.872.200", once(NOW - 60 * MIN), null);
        assertRefused("01.872.080", new ScheduleParams.Cadence(ONCE, LA, "0 9 * * *", null, time), null);
        assertRefused("01.872.140", new ScheduleParams.Cadence(ONCE, LA, null, 5, time), null);
        assertRefused("01.872.160", once(time), time + 60 * MIN);
    }

    @Test
    public void test_check_severalErrorsAtOnce() {
        final List<String> errors = check(new ScheduleParams.Cadence(ONCE, "America/Nowhere", "0 9 * * *", 5, null), NOW, NOW);
        assertEquals(List.of("01.872.040", "01.872.080", "01.872.140", "01.872.160", "01.872.180"),
                errors.stream().map(e -> e.substring(0, 10)).toList());
    }
}
