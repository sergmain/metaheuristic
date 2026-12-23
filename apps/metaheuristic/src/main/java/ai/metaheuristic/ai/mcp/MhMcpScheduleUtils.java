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

package ai.metaheuristic.ai.mcp;

import ai.metaheuristic.ai.dispatcher.data.ScheduleData;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Schedules as an agent reads them. Epoch millis say nothing to it, so every time is an ISO one with the offset of the
 * schedule's zone: 2026-12-22T09:00:00-08:00.
 *
 * <p>Date: 12/22/2026
 */
public class MhMcpScheduleUtils {

    /** @param count how many occurrences the run stands for; many skipped or missed ones in a row are one run */
    public record RunDto(
            Long id, ScheduleEnums.RunKind kind, ScheduleEnums.RunState state, String scheduledOn, int count, @Nullable String lastScheduledOn,
            @Nullable String firedOn, @Nullable String finishedOn, @Nullable Long execContextId, boolean execContextDeleted,
            int attempts, List<String> errors, int errorTasks, List<Long> activeExecContextIds) {}

    /** @param fires "fires once at ..." or "REPEATS: ..." */
    public record ScheduleDto(
            Long id, String name, String sourceCodeUid, String fires, ScheduleEnums.State state, @Nullable String disabledReason,
            boolean production, @Nullable String nextFireOn, @Nullable RunDto lastRun) {}

    public record SchedulesDto(boolean onHold, @Nullable String lastTickOn, List<ScheduleDto> schedules) {}

    /** @param runs newest first */
    public record ScheduleDetailsDto(
            ScheduleDto schedule, @Nullable String desc, Map<String, ScheduleParams.InputValue> inputs, ScheduleEnums.UidMatch uidMatch,
            int instances, ScheduleEnums.Missed missed, int missedGraceSeconds, int disableAfterFailures, int failuresInRow, int keepRuns,
            @Nullable String startOn, @Nullable String endOn, List<String> nextTimes, List<RunDto> runs) {}

    /** The first thing an agent has to see: whether what it has made is one run or many. */
    public static String fires(ScheduleEnums.CadenceKind kind, String cadenceInWords, String timeZone) {
        return kind == ScheduleEnums.CadenceKind.ONCE
                ? "fires " + cadenceInWords + ", " + timeZone
                : "REPEATS: " + cadenceInWords + ", " + timeZone;
    }

    /** What stands in front of the JSON of a saved schedule. */
    public static String summary(ScheduleData.ScheduleResult r) {
        final ScheduleData.ScheduleItem s = r.schedule;
        final ZoneId zone = ZoneId.of(s.timeZone());
        final boolean repeats = s.kind() != ScheduleEnums.CadenceKind.ONCE;
        return Stream.concat(
                Stream.of(
                        fires(s.kind(), s.cadence(), s.timeZone()) + (repeats
                                ? ", until somebody disables it. Next times: " + r.nextTimes.stream().map(t -> asText(t, zone)).collect(Collectors.joining(", "))
                                : ""),
                        "Schedule #" + s.id() + " '" + s.name() + "' is " + s.state() + (s.state() == ScheduleEnums.State.DISABLED
                                ? ": nothing fires until mh_schedule_target_state enables it" : "")),
                r.getInfoMessagesAsList().stream()
        ).collect(Collectors.joining("\n"));
    }

    public static SchedulesDto toDto(ScheduleData.SchedulesResult r) {
        return new SchedulesDto(
                r.onHold, r.lastTickOn == null ? null : asText(r.lastTickOn, ZoneId.of("UTC")), r.items.stream().map(MhMcpScheduleUtils::toDto).toList());
    }

    public static ScheduleDto toDto(ScheduleData.ScheduleItem s) {
        final ZoneId zone = ZoneId.of(s.timeZone());
        return new ScheduleDto(
                s.id(), s.name(), s.sourceCodeUid(), fires(s.kind(), s.cadence(), s.timeZone()), s.state(), s.disabledReason(),
                s.production(), asTextNullable(s.nextFireOn(), zone), s.lastRun() == null ? null : toDto(s.lastRun(), zone));
    }

    public static ScheduleDetailsDto toDto(ScheduleData.ScheduleResult r, List<ScheduleData.RunItem> runs) {
        final ScheduleParams p = r.params;
        final ZoneId zone = ZoneId.of(r.schedule.timeZone());
        return new ScheduleDetailsDto(
                toDto(r.schedule), p.desc, p.inputs, p.uidMatch, p.instances, p.missed, p.missedGraceSeconds, p.disableAfterFailures,
                p.failuresInRow, p.keepRuns, asTextNullable(p.cadence.startOn, zone), asTextNullable(p.endOn, zone),
                r.nextTimes.stream().map(t -> asText(t, zone)).toList(), runs.stream().map(run -> toDto(run, zone)).toList());
    }

    public static RunDto toDto(ScheduleData.RunItem r, ZoneId zone) {
        return new RunDto(
                r.id(), r.kind(), r.state(), asText(r.scheduledOn(), zone), r.count(), asTextNullable(r.lastScheduledOn(), zone),
                asTextNullable(r.firedOn(), zone), asTextNullable(r.finishedOn(), zone), r.execContextId(), r.execContextDeleted(),
                r.attempts(), r.errors(), r.errorTasks(), r.activeExecContextIds());
    }

    public static String asText(long time, ZoneId zone) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochMilli(time).truncatedTo(ChronoUnit.SECONDS).atZone(zone));
    }

    private static @Nullable String asTextNullable(@Nullable Long time, ZoneId zone) {
        return time == null ? null : asText(time, zone);
    }

    private MhMcpScheduleUtils() {}
}
