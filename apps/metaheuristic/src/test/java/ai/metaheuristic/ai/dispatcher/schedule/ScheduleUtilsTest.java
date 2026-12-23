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

import ai.metaheuristic.ai.dispatcher.data.ExecContextData.VariableValue;
import ai.metaheuristic.ai.dispatcher.data.SourceCodeData.SourceCodeListItem;
import ai.metaheuristic.ai.dispatcher.data.SourceCodeData.SourceCodeUid;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams.InputValue;
import ai.metaheuristic.api.EnumsApi;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.FireValue.*;
import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.Missed.*;
import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.RunKind.*;
import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.RunState.*;
import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.State.*;
import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.UidMatch.*;
import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleUtils.*;
import static org.junit.jupiter.api.Assertions.*;

@Execution(ExecutionMode.CONCURRENT)
public class ScheduleUtilsTest {

    private static final long TIME = Instant.parse("2026-12-22T17:00:00Z").toEpochMilli();

    private static final int EC_STARTED = EnumsApi.ExecContextState.STARTED.code;
    private static final int EC_STOPPED = EnumsApi.ExecContextState.STOPPED.code;

    private static ScheduleParams params(int instances, ScheduleEnums.Missed missed) {
        final ScheduleParams p = new ScheduleParams();
        p.instances = instances;
        p.missed = missed;
        p.missedGraceSeconds = 120;
        return p;
    }

    // --- decide

    @Test
    public void test_decide_places() {
        assertEquals(CLAIMED, decide(params(1, FIRE_ONCE), TIME, TIME, 0));
        assertEquals(SKIPPED, decide(params(1, FIRE_ONCE), TIME, TIME, 1));
        assertEquals(SKIPPED, decide(params(1, FIRE_ONCE), TIME, TIME, 2));

        assertEquals(CLAIMED, decide(params(3, FIRE_ONCE), TIME, TIME, 2));
        assertEquals(SKIPPED, decide(params(3, FIRE_ONCE), TIME, TIME, 3));
        assertEquals(SKIPPED, decide(params(3, FIRE_ONCE), TIME, TIME, 4));
    }

    @Test
    public void test_decide_late() {
        final long late = TIME + 3_600_000L;
        assertEquals(CLAIMED, decide(params(1, FIRE_ONCE), TIME, late, 0), "FIRE_ONCE launches however late it is");
        assertEquals(SKIPPED, decide(params(1, FIRE_ONCE), TIME, late, 1));

        assertEquals(CLAIMED, decide(params(1, DROP), TIME, TIME + 120_000L, 0), "within the grace");
        assertEquals(SKIPPED, decide(params(1, DROP), TIME, TIME + 120_000L, 1), "within the grace, no place");
        assertEquals(MISSED, decide(params(1, DROP), TIME, TIME + 120_001L, 0), "later than the grace");
        assertEquals(MISSED, decide(params(1, DROP), TIME, late, 1), "missed goes before skipped");
    }

    // --- fired

    private static ScheduleParams cadence(ScheduleEnums.CadenceKind kind, @Nullable Long endOn) {
        final ScheduleParams p = params(1, FIRE_ONCE);
        p.cadence.kind = kind;
        p.cadence.timeZone = "UTC";
        p.cadence.everyMinutes = 10;
        p.cadence.cron = "*/10 * * * *";
        p.cadence.startOn = TIME;
        p.endOn = endOn;
        return p;
    }

    @Test
    public void test_fired() {
        final long next = TIME + 10 * 60_000L;
        for (ScheduleEnums.RunState decision : List.of(CLAIMED, SKIPPED, MISSED)) {
            assertEquals(new Fired(COMPLETED, null), fired(cadence(ScheduleEnums.CadenceKind.ONCE, null), TIME, decision, TIME), decision.name());
            for (ScheduleEnums.CadenceKind kind : List.of(ScheduleEnums.CadenceKind.INTERVAL, ScheduleEnums.CadenceKind.CRON)) {
                assertEquals(new Fired(ENABLED, next), fired(cadence(kind, null), TIME, decision, TIME + 1), kind + ", " + decision);
                assertEquals(new Fired(COMPLETED, null), fired(cadence(kind, next - 1), TIME, decision, TIME + 1), "the end date, " + kind);
            }
        }

        final ScheduleParams afterEnd = cadence(ScheduleEnums.CadenceKind.AFTER_END, null);
        assertEquals(new Fired(ENABLED, null), fired(afterEnd, TIME, CLAIMED, TIME), "the next time is known when the run ends");
        assertEquals(new Fired(ENABLED, next), fired(afterEnd, TIME, SKIPPED, TIME));
        assertEquals(new Fired(ENABLED, next), fired(afterEnd, TIME, MISSED, TIME));
        assertEquals(new Fired(COMPLETED, null), fired(cadence(ScheduleEnums.CadenceKind.AFTER_END, next - 1), TIME, SKIPPED, TIME));
    }

    // --- activeExecContextIds

    // the columns of ExecContextRepository.findAllListItemsWithSourceCodeIdByExecStates()
    private static Object[] row(long sourceCodeId, long execContextId, int state, @Nullable Long root) {
        return new Object[]{sourceCodeId, execContextId, TIME, true, null, state, root};
    }

    private static SourceCodeListItem sc(long id, String uid) {
        return new SourceCodeListItem(id, uid, 2L, null, true);
    }

    @Test
    public void test_activeExecContextIds() {
        final List<SourceCodeListItem> all = List.of(sc(1, "tick-1.0"), sc(2, "tick-1.1"), sc(3, "other-1.0"));
        final List<Object[]> rows = List.of(
                row(2, 205, EC_STARTED, null), row(1, 104, EC_STOPPED, null), row(2, 203, EC_STOPPED, null),
                row(2, 202, EC_STARTED, 104L), row(3, 301, EC_STARTED, null));

        assertEquals(List.of(205L, 203L), activeExecContextIds(rows, all, "tick-1.1", EXACT),
                "EXACT: another version isn't counted, STOPPED is active, a child isn't counted");
        assertEquals(List.of(104L), activeExecContextIds(rows, all, "tick-1.0", EXACT));
        assertEquals(List.of(205L, 104L, 203L), activeExecContextIds(rows, all, "tick-1.", PREFIX), "PREFIX: every version is counted");
        assertEquals(List.of(), activeExecContextIds(rows, all, "tick-1.", EXACT));
        assertEquals(List.of(), activeExecContextIds(List.of(), all, "tick-1.0", EXACT));
    }

    // --- isProduction

    @Test
    public void test_isProduction() {
        assertTrue(isProduction(Map.of("production", new InputValue("true", null))));
        // mh.meta-storage-registry strips the value, so this run would be a production one
        assertTrue(isProduction(Map.of("production", new InputValue(" true ", null))));

        assertFalse(isProduction(Map.of("production", new InputValue("false", null))));
        assertFalse(isProduction(Map.of("production", new InputValue("TRUE", null))));
        assertFalse(isProduction(Map.of("production", new InputValue(null, null))));
        assertFalse(isProduction(Map.of("production", new InputValue(null, RUN_ID))));
        assertFalse(isProduction(Map.of()));
        assertFalse(isProduction(Map.of("other", new InputValue("true", null))));
    }

    // --- stateAfterSave

    @Test
    public void test_stateAfterSave() {
        assertEquals(ENABLED, stateAfterSave(null, false, false, true));
        assertEquals(DISABLED, stateAfterSave(null, false, false, false));
        assertEquals(DISABLED, stateAfterSave(null, false, true, true), "a new production schedule");

        assertEquals(ENABLED, stateAfterSave(ENABLED, false, false, true));
        assertEquals(ENABLED, stateAfterSave(ENABLED, true, true, true), "it was enabled as a production one");
        assertEquals(DISABLED, stateAfterSave(ENABLED, false, true, true), "production is turned on");
        assertEquals(ENABLED, stateAfterSave(ENABLED, true, false, true));
        assertEquals(DISABLED, stateAfterSave(ENABLED, false, false, false));

        assertEquals(DISABLED, stateAfterSave(DISABLED, false, false, true), "a save doesn't enable");
        assertEquals(DISABLED, stateAfterSave(DISABLED, false, false, false));

        assertEquals(ENABLED, stateAfterSave(COMPLETED, false, false, true));
        assertEquals(DISABLED, stateAfterSave(COMPLETED, false, false, false));
        assertEquals(DISABLED, stateAfterSave(COMPLETED, true, true, true), "a production one has to be enabled again");
    }

    // --- outcome

    @Test
    public void test_outcome() {
        final Map<Integer, Integer> ok = Map.of(EnumsApi.TaskExecState.OK.value, 5, EnumsApi.TaskExecState.SKIPPED.value, 1);
        final Map<Integer, Integer> errors = Map.of(EnumsApi.TaskExecState.OK.value, 5, EnumsApi.TaskExecState.ERROR.value, 2);

        assertNull(outcome(EC_STARTED, errors), "still going");
        assertNull(outcome(EC_STOPPED, errors), "a STOPPED ExecContext is still going");
        assertNull(outcome(EnumsApi.ExecContextState.NONE.code, Map.of()));

        assertEquals(FINISHED, outcome(EnumsApi.ExecContextState.FINISHED.code, ok));
        assertEquals(FINISHED_WITH_ERRORS, outcome(EnumsApi.ExecContextState.FINISHED.code, errors));
        assertEquals(FINISHED_WITH_ERRORS, outcome(EnumsApi.ExecContextState.ERROR.code, ok));
        assertEquals(EXEC_CONTEXT_DELETED, outcome(null, Map.of()));

        assertEquals(0, errorTasks(ok));
        assertEquals(2, errorTasks(errors));
    }

    @Test
    public void test_isOpen() {
        for (ScheduleEnums.RunState state : ScheduleEnums.RunState.values()) {
            assertEquals(state == CLAIMED || state == LAUNCHED, state.isOpen(), state.name());
        }
    }

    // --- closing

    private static ScheduleParams failing(int failuresInRow, int disableAfterFailures) {
        final ScheduleParams p = params(1, FIRE_ONCE);
        p.cadence.kind = ScheduleEnums.CadenceKind.INTERVAL;
        p.failuresInRow = failuresInRow;
        p.disableAfterFailures = disableAfterFailures;
        return p;
    }

    private static Closing closed(ScheduleEnums.State state, ScheduleParams p, ScheduleEnums.RunKind kind, ScheduleEnums.RunState outcome) {
        return closing(state, TIME, p, 17L, kind, outcome, TIME, false);
    }

    @Test
    public void test_closing_failures() {
        assertEquals(new Closing(ENABLED, TIME, 4, null), closed(ENABLED, failing(3, 5), TIMER, FINISHED_WITH_ERRORS));
        assertEquals(new Closing(ENABLED, TIME, 4, null), closed(ENABLED, failing(3, 5), TIMER, LAUNCH_FAILED));
        assertEquals(new Closing(ENABLED, TIME, 0, null), closed(ENABLED, failing(3, 5), TIMER, FINISHED));

        for (ScheduleEnums.RunState outcome : List.of(SKIPPED, EXEC_CONTEXT_DELETED)) {
            assertEquals(new Closing(ENABLED, TIME, 3, null), closed(ENABLED, failing(3, 5), TIMER, outcome), outcome.name());
        }
        for (ScheduleEnums.RunState outcome : List.of(FINISHED, FINISHED_WITH_ERRORS, LAUNCH_FAILED)) {
            assertEquals(new Closing(ENABLED, TIME, 4, null), closed(ENABLED, failing(4, 5), MANUAL, outcome), "a manual run doesn't count, " + outcome);
        }
    }

    @Test
    public void test_closing_disablesAfterFailuresInRow() {
        assertEquals(new Closing(DISABLED, TIME, 5, "failures in a row: 5, the last one is run #17, LAUNCH_FAILED"),
                closed(ENABLED, failing(4, 5), TIMER, LAUNCH_FAILED));
        assertEquals(new Closing(ENABLED, TIME, 100, null), closed(ENABLED, failing(99, 0), TIMER, LAUNCH_FAILED), "0 - never");
        assertEquals(new Closing(COMPLETED, TIME, 5, null), closed(COMPLETED, failing(4, 5), TIMER, LAUNCH_FAILED), "it doesn't fire any more");
        assertEquals(new Closing(DISABLED, TIME, 5, null), closed(DISABLED, failing(4, 5), TIMER, LAUNCH_FAILED), "a person disabled it");
    }

    @Test
    public void test_closing_afterEnd() {
        final ScheduleParams p = failing(0, 5);
        p.cadence.kind = ScheduleEnums.CadenceKind.AFTER_END;
        p.cadence.timeZone = "UTC";
        p.cadence.everyMinutes = 10;
        final long next = TIME + 10 * 60_000L;

        assertEquals(new Closing(ENABLED, next, 0, null), closing(ENABLED, null, p, 17L, TIMER, FINISHED, TIME, false));
        assertEquals(new Closing(ENABLED, next, 0, null), closing(ENABLED, null, p, 17L, TIMER, SKIPPED, TIME, false));
        assertEquals(new Closing(ENABLED, null, 0, null), closing(ENABLED, null, p, 17L, TIMER, FINISHED, TIME, true), "another one is going");
        assertEquals(new Closing(ENABLED, TIME, 0, null), closing(ENABLED, TIME, p, 17L, MANUAL, FINISHED, TIME, false), "it has a next time");
        assertEquals(new Closing(DISABLED, null, 0, null), closing(DISABLED, null, p, 17L, TIMER, FINISHED, TIME, false));

        p.endOn = next - 1;
        assertEquals(new Closing(COMPLETED, null, 0, null), closing(ENABLED, null, p, 17L, TIMER, FINISHED, TIME, false), "no time is left");
    }

    // --- nextAttemptOn

    @Test
    public void test_nextAttemptOn_isAWholeMinute() {
        assertEquals(TIME + 60_000L, nextAttemptOn(1, TIME + 300L), "an attempt right after a tick is repeated by the next one");
        assertEquals(TIME + 60_000L, nextAttemptOn(1, TIME + 29_999L));
        assertEquals(TIME + 120_000L, nextAttemptOn(1, TIME + 30_000L));
    }

    @Test
    public void test_nextAttemptOn() {
        assertEquals(TIME + 60_000L, nextAttemptOn(1, TIME));
        assertEquals(TIME + 5 * 60_000L, nextAttemptOn(2, TIME));
        assertEquals(TIME + 15 * 60_000L, nextAttemptOn(3, TIME));
        assertNull(nextAttemptOn(4, TIME));
        assertNull(nextAttemptOn(5, TIME));
    }

    // --- resolve

    @Test
    public void test_resolve() {
        final List<SourceCodeUid> available = List.of(
                new SourceCodeUid(1L, "tick-1.0"), new SourceCodeUid(2L, "tick-1.1"), new SourceCodeUid(3L, "other-1.0"));

        assertEquals(new Resolved(2L, "tick-1.1", null), resolve(available, "tick-1.1", EXACT));
        assertEquals(new Resolved(3L, "other-1.0", null), resolve(available, "other-", PREFIX));

        assertError("01.873.020", resolve(available, "tick-", EXACT));
        assertError("01.873.040", resolve(available, "absent-", PREFIX));

        final Resolved two = resolve(available, "tick-", PREFIX);
        assertError("01.873.060", two);
        assertNotNull(two.error());
        assertTrue(two.error().contains("tick-1.0, tick-1.1"), two.error());
    }

    private static void assertError(String code, Resolved resolved) {
        assertNull(resolved.sourceCodeId());
        assertNull(resolved.uid());
        assertNotNull(resolved.error());
        assertTrue(resolved.error().startsWith(code), "expected " + code + ", actual: " + resolved.error());
    }

    // --- inputs

    @Test
    public void test_inputs() {
        final Map<String, InputValue> inputs = new LinkedHashMap<>();
        inputs.put("text", new InputValue("value", null));
        inputs.put("nothing", new InputValue(null, null));
        inputs.put("scheduledOn", new InputValue(null, SCHEDULED_ON));
        inputs.put("firedOn", new InputValue(null, FIRED_ON));
        inputs.put("runId", new InputValue(null, RUN_ID));

        final Map<String, VariableValue> values = inputs(inputs, TIME, TIME + 1_234L, 17L);

        assertEquals(List.of("text", "nothing", "scheduledOn", "firedOn", "runId"), List.copyOf(values.keySet()));
        assertEquals(new VariableValue("value"), values.get("text"));
        assertEquals(new VariableValue(null), values.get("nothing"), "an explicit null, not a missing value");
        assertEquals(new VariableValue("2026-12-22T17:00:00Z"), values.get("scheduledOn"));
        assertEquals(new VariableValue("2026-12-22T17:00:01Z"), values.get("firedOn"));
        assertEquals(new VariableValue("17"), values.get("runId"));
    }
}
