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

import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.data.SourceCodeData;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.Missed;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.RunKind;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.RunState;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.State;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.UidMatch;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import ai.metaheuristic.api.EnumsApi;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The decisions of the scheduler. Everything here is a function of its arguments.
 *
 * <p>Error code prefix: {@code 01.873.} (unique to this class).
 *
 * <p>Date: 12/22/2026
 */
public class ScheduleUtils {

    /** The input Variable which makes a run a production one. */
    public static final String PRODUCTION = "production";

    /** How many ids of the ExecContexts which hold the places a SKIPPED run keeps. */
    public static final int MAX_ACTIVE_IDS = 10;

    private static final long MINUTE = 60_000L;

    // the delay after the 1st, the 2nd and the 3rd failed attempt to launch
    private static final int[] ATTEMPT_DELAYS_MINUTES = {1, 5, 15};

    /** What the occurrence becomes: CLAIMED, SKIPPED or MISSED. {@code active} - how many places are taken. */
    public static RunState decide(ScheduleParams params, long scheduledOn, long now, int active) {
        if (params.missed == Missed.DROP && now - scheduledOn > params.missedGraceSeconds * 1000L) {
            return RunState.MISSED;
        }
        return active < params.instances ? RunState.CLAIMED : RunState.SKIPPED;
    }

    /** What a schedule looks like after an occurrence of it was dealt with. */
    public record Fired(State state, @Nullable Long nextFireOn) {}

    /**
     * The next time of a schedule which has fired; without one it is COMPLETED - at once, whatever becomes of the run. Only an
     * AFTER_END schedule whose run is going stays ENABLED without a next time: it gets one when the run ends.
     *
     * @param decision what the occurrence has become, see {@link #decide}
     */
    public static Fired fired(ScheduleParams params, long createdOn, RunState decision, long now) {
        final Long next = switch (params.cadence.kind) {
            case ONCE -> null;
            case CRON, INTERVAL -> ScheduleCadenceUtils.next(params.cadence, createdOn, params.endOn, now);
            case AFTER_END -> decision == RunState.CLAIMED ? null : ScheduleCadenceUtils.nextAfterEnd(params.cadence, params.endOn, now);
        };
        final boolean waitsForTheEnd = params.cadence.kind == ScheduleEnums.CadenceKind.AFTER_END && decision == RunState.CLAIMED;
        return new Fired(next == null && !waitsForTheEnd ? State.COMPLETED : State.ENABLED, next);
    }

    /**
     * The ExecContexts which hold the places of a SourceCode, in the order of {@code rows}. A child ExecContext doesn't
     * hold a place.
     *
     * @param rows ExecContextRepository.findAllListItemsWithSourceCodeIdByExecStates()
     * @param all SourceCodeRepository.findAllAsListItems(), archived versions included
     */
    public static List<Long> activeExecContextIds(
            List<Object[]> rows, Collection<SourceCodeData.SourceCodeListItem> all, String uid, UidMatch match) {

        final Set<Long> sourceCodeIds = all.stream()
                .filter(sc -> isMatched(sc.uid(), uid, match))
                .map(SourceCodeData.SourceCodeListItem::id)
                .collect(Collectors.toSet());
        return rows.stream()
                .filter(row -> row[0] != null && sourceCodeIds.contains(((Number) row[0]).longValue()) && row[6] == null)
                .map(row -> ((Number) row[1]).longValue())
                .toList();
    }

    /** The literal which mh.meta-storage-registry tests for; every other value, null included, means a synthetic run. */
    public static boolean isProduction(Map<String, ScheduleParams.InputValue> inputs) {
        final ScheduleParams.InputValue production = inputs.get(PRODUCTION);
        return production != null && production.value != null && "true".equals(production.value.strip());
    }

    /**
     * The state of a schedule after it was saved. A save never enables an existing schedule, except that a COMPLETED one,
     * which has got a new time, goes on; what turns into a production schedule has to be enabled by an act of its own.
     *
     * @param current null - the schedule is a new one
     * @param enabled what the request asks for
     */
    public static State stateAfterSave(@Nullable State current, boolean wasProduction, boolean production, boolean enabled) {
        if (current == State.DISABLED || !enabled) {
            return State.DISABLED;
        }
        if (current == State.ENABLED) {
            return production && !wasProduction ? State.DISABLED : State.ENABLED;
        }
        // a new one or a COMPLETED one
        return production ? State.DISABLED : State.ENABLED;
    }

    /**
     * How a LAUNCHED run ended; null - its ExecContext is still going.
     *
     * @param execContextState null - the ExecContext doesn't exist any more
     * @param taskCountByState of the ExecContext and its child ExecContexts, keyed by EnumsApi.TaskExecState.value
     */
    public static @Nullable RunState outcome(@Nullable Integer execContextState, Map<Integer, Integer> taskCountByState) {
        if (execContextState == null) {
            return RunState.EXEC_CONTEXT_DELETED;
        }
        if (execContextState == EnumsApi.ExecContextState.ERROR.code) {
            return RunState.FINISHED_WITH_ERRORS;
        }
        if (execContextState == EnumsApi.ExecContextState.FINISHED.code) {
            return errorTasks(taskCountByState) > 0 ? RunState.FINISHED_WITH_ERRORS : RunState.FINISHED;
        }
        return null;
    }

    public static int errorTasks(Map<Integer, Integer> taskCountByState) {
        return taskCountByState.getOrDefault(EnumsApi.TaskExecState.ERROR.value, 0);
    }

    /**
     * What a schedule looks like after one of its runs was closed.
     *
     * @param disabledReason why the schedule disabled itself
     */
    public record Closing(State state, @Nullable Long nextFireOn, int failuresInRow, @Nullable String disabledReason) {}

    /**
     * What closing a run changes in its schedule: the failures in a row, the disabling after too many of them, and the next
     * time of an AFTER_END schedule which has none.
     *
     * <p>Only timed runs count, and only the ones which were launched or could not be: a skipped run and one whose ExecContext
     * was deleted say nothing about the SourceCode.
     *
     * @param end when the run ended
     * @param othersAreGoing the schedule has other timed runs which are still going
     */
    public static Closing closing(
            State state, @Nullable Long nextFireOn, ScheduleParams params, Long runId, RunKind kind, RunState outcome, long end, boolean othersAreGoing) {

        final boolean failed = kind == RunKind.TIMER && (outcome == RunState.FINISHED_WITH_ERRORS || outcome == RunState.LAUNCH_FAILED);
        final boolean succeeded = kind == RunKind.TIMER && outcome == RunState.FINISHED;
        final int failuresInRow = failed ? params.failuresInRow + 1 : succeeded ? 0 : params.failuresInRow;

        if (state != State.ENABLED) {
            return new Closing(state, nextFireOn, failuresInRow, params.disabledReason);
        }
        if (failed && params.disableAfterFailures > 0 && failuresInRow >= params.disableAfterFailures) {
            return new Closing(State.DISABLED, nextFireOn, failuresInRow,
                    "failures in a row: " + failuresInRow + ", the last one is run #" + runId + ", " + outcome);
        }
        if (params.cadence.kind != ScheduleEnums.CadenceKind.AFTER_END || nextFireOn != null || othersAreGoing) {
            return new Closing(state, nextFireOn, failuresInRow, params.disabledReason);
        }
        final Long next = ScheduleCadenceUtils.nextAfterEnd(params.cadence, params.endOn, end);
        return new Closing(next == null ? State.COMPLETED : state, next, failuresInRow, params.disabledReason);
    }

    /**
     * When a launch is tried again after {@code failedAttempts} attempts; null - it isn't. A whole minute, because the clock
     * ticks once a minute: a time shortly after a tick would wait for the next one.
     */
    public static @Nullable Long nextAttemptOn(int failedAttempts, long now) {
        return failedAttempts < 1 || failedAttempts > ATTEMPT_DELAYS_MINUTES.length
                ? null : (Math.floorDiv(now + MINUTE / 2, MINUTE) + ATTEMPT_DELAYS_MINUTES[failedAttempts - 1]) * MINUTE;
    }

    /** Either the SourceCode or the error. */
    public record Resolved(@Nullable Long sourceCodeId, @Nullable String uid, @Nullable String error) {}

    /** @param available the SourceCodes of the company, neither archived nor invalid */
    public static Resolved resolve(Collection<SourceCodeData.SourceCodeUid> available, String uid, UidMatch match) {
        final List<SourceCodeData.SourceCodeUid> matched = available.stream().filter(sc -> isMatched(sc.uid, uid, match)).toList();
        if (matched.isEmpty()) {
            return new Resolved(null, null, match == UidMatch.EXACT
                    ? "01.873.020 SourceCode '" + uid + "' wasn't found, or it's archived or invalid"
                    : "01.873.040 no SourceCode has a uid starting with '" + uid + "', archived and invalid ones aren't considered");
        }
        if (matched.size() > 1) {
            return new Resolved(null, null, "01.873.060 more than one SourceCode has a uid starting with '" + uid + "': " +
                    matched.stream().map(sc -> sc.uid).sorted().collect(Collectors.joining(", ")) + ". Archive the ones which aren't used any more");
        }
        return new Resolved(matched.getFirst().id, matched.getFirst().uid, null);
    }

    /** The values for the input Variables of the SourceCode at the launch of a run. */
    public static Map<String, ExecContextData.VariableValue> inputs(
            Map<String, ScheduleParams.InputValue> inputs, long scheduledOn, long firedOn, long runId) {

        final Map<String, ExecContextData.VariableValue> values = new LinkedHashMap<>();
        inputs.forEach((name, input) -> values.put(name, new ExecContextData.VariableValue(
                input.fireValue == null
                        ? input.value
                        : switch (input.fireValue) {
                            case SCHEDULED_ON -> asInstant(scheduledOn);
                            case FIRED_ON -> asInstant(firedOn);
                            case RUN_ID -> Long.toString(runId);
                        })));
        return values;
    }

    /** UTC, without fractions of a second: 2026-12-22T17:00:00Z. */
    public static String asInstant(long mills) {
        return Instant.ofEpochMilli(mills).truncatedTo(ChronoUnit.SECONDS).toString();
    }

    private static boolean isMatched(String actual, String uid, UidMatch match) {
        return switch (match) {
            case EXACT -> actual.equals(uid);
            case PREFIX -> actual.startsWith(uid);
        };
    }
}
