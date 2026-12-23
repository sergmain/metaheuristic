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
import ai.metaheuristic.commons.S;
import org.jspecify.annotations.Nullable;
import org.springframework.scheduling.support.CronExpression;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.zone.ZoneOffsetTransition;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The times of a schedule. Everything here is a function of its arguments: the current time is always one of them.
 *
 * <p>Clock changes. A cron expression whose hour field is '*' is computed with the time zone, so it keeps its step over a
 * change of the clock. Every other expression, and the date and time of a ONCE, are local time: a time which doesn't exist
 * that day fires as much later as the clock jumped, a time which exists twice fires once, the first time.
 *
 * <p>Error code prefix: {@code 01.872.} (unique to this class).
 *
 * <p>Date: 12/22/2026
 */
public class ScheduleCadenceUtils {

    private static final long MINUTE = 60_000L;
    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT);

    /**
     * @param scheduledOn the latest due occurrence
     * @param count how many due occurrences it stands for
     */
    public record Due(long scheduledOn, int count) {}

    /** The instant of a local date and time, see "Clock changes" above. */
    public static long at(LocalDateTime local, ZoneId zone) {
        // ofLocal(): in a gap - later by the length of the gap, in an overlap - the earlier offset, i.e. the first time
        return ZonedDateTime.ofLocal(local, zone, null).toInstant().toEpochMilli();
    }

    /** Why the cadence can't be saved; empty - it can be. */
    public static List<String> check(ScheduleParams.Cadence cadence, @Nullable Long endOn, long now) {
        //noinspection ConstantValue
        if (cadence.kind == null) {
            return List.of("01.872.020 the kind of the cadence must be given: ONCE - one run, CRON, INTERVAL or AFTER_END - runs which repeat");
        }
        final List<String> errors = new ArrayList<>();
        if (!isZone(cadence.timeZone)) {
            errors.add("01.872.040 unknown time zone '" + cadence.timeZone + "', a name like America/Los_Angeles is expected");
        }
        if (cadence.startOn != null && cadence.startOn % MINUTE != 0) {
            errors.add("01.872.060 the start must be a whole minute, actual: " + Instant.ofEpochMilli(cadence.startOn));
        }
        if (cadence.kind != ScheduleEnums.CadenceKind.CRON && cadence.cron != null) {
            errors.add("01.872.080 a cadence of the kind " + cadence.kind + " doesn't have a cron expression, actual: '" + cadence.cron + "'");
        }
        switch (cadence.kind) {
            case CRON -> {
                if (cadence.everyMinutes != null) {
                    errors.add("01.872.100 a cadence of the kind CRON doesn't have a period, actual: " + cadence.everyMinutes);
                }
                final String cronError = checkCron(cadence.cron, now);
                if (cronError != null) {
                    errors.add(cronError);
                }
            }
            case INTERVAL, AFTER_END -> {
                if (cadence.everyMinutes == null || cadence.everyMinutes < 1) {
                    errors.add("01.872.120 a cadence of the kind " + cadence.kind + " needs a period of 1 minute or more, actual: " + cadence.everyMinutes);
                }
            }
            case ONCE -> {
                if (cadence.everyMinutes != null) {
                    errors.add("01.872.140 a cadence of the kind ONCE doesn't have a period, actual: " + cadence.everyMinutes);
                }
                if (endOn != null) {
                    errors.add("01.872.160 a cadence of the kind ONCE doesn't have an end date, actual: " + Instant.ofEpochMilli(endOn));
                }
                if (cadence.startOn == null) {
                    errors.add("01.872.180 a cadence of the kind ONCE needs a date and time");
                }
                else if (cadence.startOn <= now) {
                    errors.add("01.872.200 the time of the only run has passed: " + Instant.ofEpochMilli(cadence.startOn) +
                            ". Set a new time, or use run now");
                }
            }
        }
        if (errors.isEmpty() && next(cadence, now, endOn, now) == null) {
            errors.add("01.872.220 there is no time left before the end date " + (endOn == null ? null : Instant.ofEpochMilli(endOn)));
        }
        return errors;
    }

    /**
     * The first occurrence strictly later than {@code after}; null - there is none.
     *
     * <p>AFTER_END: only the first time of the schedule. Every other one is counted from the end of a run - see
     * {@link #nextAfterEnd}.
     *
     * @param createdOn when the schedule was created - the start of an INTERVAL which has none of its own
     */
    public static @Nullable Long next(ScheduleParams.Cadence cadence, long createdOn, @Nullable Long endOn, long after) {
        final Long next = switch (cadence.kind) {
            case ONCE -> cadence.startOn != null && cadence.startOn > after ? cadence.startOn : null;
            case CRON -> nextOfCron(cadence, cadence.startOn == null ? after : Math.max(after, cadence.startOn - 1));
            case INTERVAL -> nextOfInterval(startOfInterval(cadence, createdOn), periodOf(cadence), after);
            case AFTER_END -> Math.max(cadence.startOn == null ? Long.MIN_VALUE : cadence.startOn, wholeMinuteAfter(after));
        };
        return beforeEnd(next, endOn);
    }

    /**
     * The next occurrence of an AFTER_END schedule: the period after {@code end}, as a whole minute, and not earlier than its
     * start; null - there is none.
     */
    public static @Nullable Long nextAfterEnd(ScheduleParams.Cadence cadence, @Nullable Long endOn, long end) {
        // a whole minute, not earlier than the period after the end
        final long next = wholeMinuteAfter(end + periodOf(cadence) - 1);
        return beforeEnd(cadence.startOn == null ? next : Math.max(next, cadence.startOn), endOn);
    }

    /**
     * What is due at {@code now}, given that {@code nextFireOn} is: the latest occurrence, and how many there were since
     * {@code nextFireOn}, both included.
     */
    public static Due due(ScheduleParams.Cadence cadence, long createdOn, long nextFireOn, long now) {
        return switch (cadence.kind) {
            case ONCE, AFTER_END -> new Due(nextFireOn, 1);
            case INTERVAL -> {
                final long more = Math.max(0, (now - nextFireOn) / periodOf(cadence));
                yield new Due(nextFireOn + more * periodOf(cadence), (int) Math.min(Integer.MAX_VALUE, more + 1));
            }
            case CRON -> {
                long latest = nextFireOn;
                int count = 1;
                Long next;
                while ((next = next(cadence, createdOn, null, latest)) != null && next <= now) {
                    latest = next;
                    count++;
                }
                yield new Due(latest, count);
            }
        };
    }

    /** The first {@code count} occurrences later than {@code after}; of an AFTER_END - the first one only. */
    public static List<Long> preview(ScheduleParams.Cadence cadence, long createdOn, @Nullable Long endOn, long after, int count) {
        final int max = cadence.kind == ScheduleEnums.CadenceKind.AFTER_END ? Math.min(1, count) : count;
        final List<Long> times = new ArrayList<>();
        Long next = after;
        while (times.size() < max && (next = next(cadence, createdOn, endOn, next)) != null) {
            times.add(next);
        }
        return times;
    }

    /**
     * When the clock ticks next: at the start of the minute after the previous tick has ended.
     *
     * @param lastCompletion null - there was no tick yet: the first one is a minute or more after the start of the Dispatcher
     */
    public static Instant nextTickOn(@Nullable Instant lastCompletion, Instant now) {
        return Instant.ofEpochMilli(wholeMinuteAfter(lastCompletion == null ? now.toEpochMilli() + MINUTE - 1 : lastCompletion.toEpochMilli()));
    }

    /** For a list of schedules: "every 5 min", "once at 2026-12-22 09:00". */
    public static String inWords(ScheduleParams.Cadence cadence) {
        return switch (cadence.kind) {
            case CRON -> "cron " + cadence.cron;
            case INTERVAL -> "every " + cadence.everyMinutes + " min";
            case AFTER_END -> cadence.everyMinutes + " min after the end of the previous run";
            case ONCE -> "once at " + (cadence.startOn == null ? "?" : asLocal(cadence.startOn, ZoneId.of(cadence.timeZone)));
        };
    }

    /** 2026-12-22 09:00 */
    public static String asLocal(long time, ZoneId zone) {
        return LOCAL.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(time), zone));
    }

    private static @Nullable Long beforeEnd(@Nullable Long time, @Nullable Long endOn) {
        return time == null || (endOn != null && time > endOn) ? null : time;
    }

    private static long periodOf(ScheduleParams.Cadence cadence) {
        if (cadence.everyMinutes == null || cadence.everyMinutes < 1) {
            throw new IllegalStateException("01.872.240 a cadence of the kind " + cadence.kind + " without a period");
        }
        return cadence.everyMinutes * MINUTE;
    }

    private static long startOfInterval(ScheduleParams.Cadence cadence, long createdOn) {
        return cadence.startOn == null ? wholeMinuteAfter(createdOn) : cadence.startOn;
    }

    /** The first whole minute strictly later than {@code time}. */
    private static long wholeMinuteAfter(long time) {
        return Math.floorDiv(time, MINUTE) * MINUTE + MINUTE;
    }

    private static long nextOfInterval(long start, long period, long after) {
        return after < start ? start : start + ((after - start) / period + 1) * period;
    }

    private static boolean isZone(@Nullable String timeZone) {
        if (S.b(timeZone)) {
            return false;
        }
        try {
            ZoneId.of(timeZone);
            return true;
        }
        catch (DateTimeException e) {
            return false;
        }
    }

    private static @Nullable String checkCron(@Nullable String cron, long now) {
        if (S.b(cron)) {
            return "01.872.260 a cadence of the kind CRON needs a cron expression";
        }
        final String[] fields = cron.strip().split("\\s+");
        if (fields.length != 5) {
            return "01.872.280 a cron expression has five fields - minute, hour, day of month, month, day of week, actual: '" + cron + "'";
        }
        if (isRestricted(fields[2]) && isRestricted(fields[4])) {
            return "01.872.300 a cron expression can restrict the day of month or the day of week, not both, actual: '" + cron + "'";
        }
        final CronExpression expression;
        try {
            expression = parse(cron);
        }
        catch (IllegalArgumentException e) {
            return "01.872.320 wrong cron expression '" + cron + "': " + e.getMessage();
        }
        // whether an expression fires at all doesn't depend on the zone
        if (expression.next(LocalDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneId.of("UTC"))) == null) {
            return "01.872.340 the cron expression '" + cron + "' never fires";
        }
        return null;
    }

    private static boolean isRestricted(String field) {
        return !"*".equals(field) && !"?".equals(field);
    }

    private static CronExpression parse(String cron) {
        return CronExpression.parse("0 " + cron.strip());
    }

    private static @Nullable Long nextOfCron(ScheduleParams.Cadence cadence, long after) {
        if (cadence.cron == null) {
            throw new IllegalStateException("01.872.360 a cadence of the kind CRON without a cron expression");
        }
        final CronExpression expression = parse(cadence.cron);
        final ZoneId zone = ZoneId.of(cadence.timeZone);
        final boolean everyHour = "*".equals(cadence.cron.strip().split("\\s+")[1]);
        return everyHour ? nextWithZone(expression, zone, after) : nextOfLocalTime(expression, zone, after);
    }

    private static @Nullable Long nextWithZone(CronExpression expression, ZoneId zone, long after) {
        final ZonedDateTime next = expression.next(Instant.ofEpochMilli(after).atZone(zone));
        return next == null ? null : next.toInstant().toEpochMilli();
    }

    /**
     * The earliest instant later than {@code after} over the local times of the expression. Local times go in ascending
     * order, their instants almost do: a time in a gap moves past the gap, where another time of the expression may
     * precede it. So the search ends only at a local time which is later than the clock shows at the best instant found.
     */
    private static @Nullable Long nextOfLocalTime(CronExpression expression, ZoneId zone, long after) {
        LocalDateTime local = startOfSearch(zone, after);
        Long best = null;
        while ((local = expression.next(local)) != null) {
            if (best != null && local.isAfter(LocalDateTime.ofInstant(Instant.ofEpochMilli(best), zone))) {
                return best;
            }
            final long time = at(local, zone);
            if (time > after && (best == null || time < best)) {
                best = time;
            }
        }
        return best;
    }

    /** The local time of {@code after}; right after a gap - the beginning of the gap, whose times are fired after it. */
    private static LocalDateTime startOfSearch(ZoneId zone, long after) {
        final Instant instant = Instant.ofEpochMilli(after);
        final ZoneOffsetTransition last = zone.getRules().previousTransition(instant.plusMillis(1));
        if (last != null && last.isGap() && Duration.between(last.getInstant(), instant).compareTo(last.getDuration()) < 0) {
            // next() is strictly later than its argument
            return last.getDateTimeBefore().minusMinutes(1);
        }
        return LocalDateTime.ofInstant(instant, zone);
    }
}
