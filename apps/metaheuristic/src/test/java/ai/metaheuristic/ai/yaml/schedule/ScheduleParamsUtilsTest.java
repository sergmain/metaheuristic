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

package ai.metaheuristic.ai.yaml.schedule;

import ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Execution(ExecutionMode.CONCURRENT)
public class ScheduleParamsUtilsTest {

    @Test
    public void test_scheduleParams_everyFieldSet() {
        final ScheduleParams p = new ScheduleParams();
        p.sourceCodeUid = "some-source-code-1.0";
        p.uidMatch = ScheduleEnums.UidMatch.PREFIX;
        p.cadence = new ScheduleParams.Cadence(ScheduleEnums.CadenceKind.INTERVAL, "America/Los_Angeles", "0 9 * * *", 15, 1_797_958_800_000L);
        p.inputs.put("text", new ScheduleParams.InputValue("value", null));
        p.inputs.put("nothing", new ScheduleParams.InputValue(null, null));
        p.inputs.put("firedOn", new ScheduleParams.InputValue(null, ScheduleEnums.FireValue.FIRED_ON));
        p.instances = 3;
        p.missed = ScheduleEnums.Missed.DROP;
        p.missedGraceSeconds = 30;
        p.disableAfterFailures = 7;
        p.keepRuns = 11;
        p.endOn = 1_798_045_200_000L;
        p.desc = "описание";
        p.failuresInRow = 2;
        p.disabledReason = "5 failures in a row";

        final ScheduleParams r = ScheduleParamsUtils.BASE_UTILS.to(ScheduleParamsUtils.BASE_UTILS.toString(p));

        assertEquals(p, r);
        assertEquals(List.of("text", "nothing", "firedOn"), List.copyOf(r.inputs.keySet()), "the order of the inputs is kept");
        assertEquals("value", r.inputs.get("text").value);
        assertNull(r.inputs.get("nothing").value);
        assertNull(r.inputs.get("nothing").fireValue);
        assertEquals(ScheduleEnums.FireValue.FIRED_ON, r.inputs.get("firedOn").fireValue);
        assertEquals("описание", r.desc);
        assertEquals("5 failures in a row", r.disabledReason);
    }

    @Test
    public void test_scheduleParams_everyNullableFieldIsNull() {
        final ScheduleParams p = new ScheduleParams();
        p.sourceCodeUid = "some-source-code-1.0";
        p.cadence = new ScheduleParams.Cadence(ScheduleEnums.CadenceKind.AFTER_END, "UTC", null, null, null);

        final ScheduleParams r = ScheduleParamsUtils.BASE_UTILS.to(ScheduleParamsUtils.BASE_UTILS.toString(p));

        assertEquals(p, r);
        assertNull(r.cadence.cron);
        assertNull(r.cadence.everyMinutes);
        assertNull(r.cadence.startOn);
        assertNull(r.endOn);
        assertNull(r.desc);
        assertNull(r.disabledReason);
        assertEquals(Map.of(), r.inputs);
        assertEquals(ScheduleEnums.UidMatch.EXACT, r.uidMatch);
        assertEquals(1, r.instances);
        assertEquals(ScheduleEnums.Missed.FIRE_ONCE, r.missed);
        assertEquals(120, r.missedGraceSeconds);
        assertEquals(5, r.disableAfterFailures);
        assertEquals(0, r.keepRuns);
        assertEquals(0, r.failuresInRow);
    }

    @Test
    public void test_scheduleRunParams_everyFieldSet() {
        final ScheduleRunParams p = new ScheduleRunParams();
        p.attempts = 4;
        p.errors.addAll(List.of("first", "second"));
        p.count = 5;
        p.lastScheduledOn = 1_797_958_800_000L;
        p.sourceCodeId = 17L;
        p.sourceCodeUid = "some-source-code-1.1";
        p.firedOn = 1_797_958_801_234L;
        p.errorTasks = 2;
        p.activeExecContextIds.addAll(List.of(100L, 200L));

        final ScheduleRunParams r = ScheduleRunParamsUtils.BASE_UTILS.to(ScheduleRunParamsUtils.BASE_UTILS.toString(p));

        assertEquals(p, r);
        assertEquals(List.of("first", "second"), r.errors);
        assertEquals(List.of(100L, 200L), r.activeExecContextIds);
        assertEquals(1_797_958_801_234L, r.firedOn);
    }

    @Test
    public void test_scheduleRunParams_everyNullableFieldIsNull() {
        final ScheduleRunParams p = new ScheduleRunParams();

        final ScheduleRunParams r = ScheduleRunParamsUtils.BASE_UTILS.to(ScheduleRunParamsUtils.BASE_UTILS.toString(p));

        assertEquals(p, r);
        assertEquals(0, r.attempts);
        assertEquals(List.of(), r.errors);
        assertEquals(1, r.count);
        assertNull(r.lastScheduledOn);
        assertNull(r.sourceCodeId);
        assertNull(r.sourceCodeUid);
        assertNull(r.firedOn);
        assertEquals(0, r.errorTasks);
        assertEquals(List.of(), r.activeExecContextIds);
    }
}
