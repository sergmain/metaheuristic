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

import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.ScheduleRun;
import ai.metaheuristic.ai.dispatcher.data.ScheduleData;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextLatchTxService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.yaml.schedule.ScheduleRunParams;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.RunState.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ScheduleRetentionServiceTest extends ScheduleTestBase {

    private static final long TIME = System.currentTimeMillis() / MINUTE * MINUTE - 60 * MINUTE;
    private static final long DAY = 24 * 60 * MINUTE;

    @Autowired private Globals globals;
    @Autowired private ScheduleRetentionService scheduleRetentionService;
    @Autowired private ScheduleTickService scheduleTickService;
    @Autowired private ExecContextLatchTxService execContextLatchTxService;

    private Long saveWithKeepRuns(int keepRuns) {
        final Request request = new Request();
        request.keepRuns = keepRuns;
        request.instances = 10;
        return saveAndGetId(request);
    }

    private ScheduleRun launched(Long scheduleId, int i) {
        final Long runId = timerRun(scheduleId, TIME + i * MINUTE);
        scheduleLaunchService.launch(runId, TIME + i * MINUTE);
        assertEquals(LAUNCHED, runStateOf(runId), "FIXTURE");
        return run(runId);
    }

    private ScheduleRun finished(Long scheduleId, int i) {
        final ScheduleRun run = launched(scheduleId, i);
        toFinished(run.execContextId);
        scheduleTickService.closeRun(run.id, TIME + i * MINUTE);
        assertEquals(FINISHED, runStateOf(run.id), "FIXTURE");
        return run(run.id);
    }

    private void clean(Long scheduleId) {
        scheduleRetentionService.clean(schedule(scheduleId), System.currentTimeMillis(), () -> false);
    }

    private boolean exists(ScheduleRun run) {
        return !execContextRepositoryLocal.findIdAndSourceCodeId(List.of(Objects.requireNonNull(run.execContextId))).isEmpty();
    }

    @Test
    public void test_theNewestRunsKeepTheirExecContexts() {
        final Long id = saveWithKeepRuns(2);
        final List<ScheduleRun> runs = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            runs.add(finished(id, i));
        }

        clean(id);

        assertEquals(List.of(false, false, true, true), runs.stream().map(this::exists).toList());
        final List<ScheduleData.RunItem> items = scheduleService.getRuns(id, PageRequest.of(0, 10), context()).runs.getContent();
        assertEquals(4, items.size(), "the records stay");
        assertEquals(List.of(false, false, true, true), items.stream().map(ScheduleData.RunItem::execContextDeleted).toList(), "and say so, newest first");
        assertTrue(items.stream().allMatch(r -> r.state() == FINISHED));

        clean(id);
        assertEquals(List.of(false, false, true, true), runs.stream().map(this::exists).toList());
    }

    @Test
    public void test_byDefaultNothingIsDeleted() {
        final Long id = saveWithKeepRuns(0);
        final ScheduleRun first = finished(id, 0);
        final ScheduleRun second = finished(id, 1);

        clean(id);

        assertTrue(exists(first));
        assertTrue(exists(second));
    }

    @Test
    public void test_whatIsGoingOrHasALatchStays() {
        final Long id = saveWithKeepRuns(1);

        final ScheduleRun going = launched(id, 0);

        // its ExecContext was started again after the run had been closed
        final ScheduleRun startedAgain = launched(id, 1);
        assertTrue(scheduleService.closeRun(startedAgain, FINISHED, startedAgain.getScheduleRunParams(), TIME));

        final ScheduleRun latched = finished(id, 2);
        ExecContextSyncService.getWithSyncVoid(latched.execContextId,
                () -> execContextLatchTxService.increaseLatch(latched.execContextId, "schedule-test"));

        final ScheduleRun old = finished(id, 3);
        final ScheduleRun newest = finished(id, 4);

        clean(id);

        assertTrue(exists(going));
        assertTrue(exists(startedAgain));
        assertTrue(exists(latched));
        assertFalse(exists(old));
        assertTrue(exists(newest));

        ExecContextSyncService.getWithSyncVoid(latched.execContextId,
                () -> execContextLatchTxService.decreaseLatch(latched.execContextId, "schedule-test"));
        clean(id);
        assertFalse(exists(latched));
    }

    @Test
    public void test_oldRecordsAreDeleted() {
        final Long id = saveWithKeepRuns(0);
        final long now = System.currentTimeMillis();
        final long keepDays = globals.dispatcher.getKeepEventsInDb().getDays();
        final ScheduleRun withExecContext = finished(id, 0);
        withExecContext.finishedOn = now - (keepDays + 100) * DAY;
        scheduleRunRepository.save(withExecContext);
        final Long waiting = timerRun(id, TIME + MINUTE);

        final Long old = closed(id, 1_000L, now - (keepDays + 1) * DAY);
        final Long recent = closed(id, 2_000L, now - (keepDays - 1) * DAY);
        final List<Long> newest = new ArrayList<>();
        for (int i = 0; i < ScheduleRetentionService.MIN_RUNS; i++) {
            newest.add(closed(id, 10_000L + i, now - (keepDays + 100) * DAY));
        }

        clean(id);

        assertNull(scheduleRunRepository.findByIdNullable(old));
        assertNotNull(scheduleRunRepository.findByIdNullable(recent), "within keepEventsInDb");
        assertNotNull(scheduleRunRepository.findByIdNullable(withExecContext.id), "its ExecContext still exists");
        assertNotNull(scheduleRunRepository.findByIdNullable(waiting), "it isn't closed");
        assertTrue(newest.stream().allMatch(r -> scheduleRunRepository.findByIdNullable(r) != null), "the newest ones are kept however old they are");
    }

    private Long closed(Long scheduleId, long scheduledOn, long finishedOn) {
        final ScheduleRun r = new ScheduleRun();
        r.scheduleId = scheduleId;
        r.kind = ScheduleEnums.RunKind.TIMER.name();
        r.scheduledOn = scheduledOn;
        r.state = SKIPPED.name();
        r.createdOn = finishedOn;
        r.finishedOn = finishedOn;
        r.updateParams(new ScheduleRunParams());
        return scheduleRunRepository.save(r).id;
    }

    @Test
    public void test_cleanOfEverySchedule_stopsWhenAsked() {
        final Long id = saveWithKeepRuns(1);
        final ScheduleRun old = finished(id, 0);
        finished(id, 1);

        scheduleRetentionService.clean(System.currentTimeMillis(), () -> true);
        assertTrue(exists(old));

        scheduleRetentionService.clean(System.currentTimeMillis(), () -> false);
        assertFalse(exists(old));
    }
}
