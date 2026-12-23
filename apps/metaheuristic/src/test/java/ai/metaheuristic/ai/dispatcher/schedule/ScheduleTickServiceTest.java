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

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.Schedulers;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.ScheduleRun;
import ai.metaheuristic.ai.dispatcher.beans.SourceCodeImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.data.ScheduleData;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTopLevelService;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepositoryForTest;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import ai.metaheuristic.ai.yaml.schedule.ScheduleRunParams;
import ai.metaheuristic.api.EnumsApi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.CadenceKind.*;
import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.RunState.*;
import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.State.*;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Time goes by the parameter {@code now}: every {@code @Test} starts at the first occurrence of its schedule and moves on.
 * What was handed over to the launch is launched by the {@code @Test}, at the same {@code now}.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ScheduleTickServiceTest extends ScheduleTestBase {

    private static final long PERIOD = 5 * MINUTE;

    @Autowired private ScheduleTickService scheduleTickService;
    @Autowired private Schedulers.ScheduleTickSchedulingConfig tickSchedulingConfig;
    @Autowired private ExecContextTopLevelService execContextTopLevelServiceForDelete;
    @Autowired private TaskRepositoryForTest taskRepositoryForTestLocal;

    // --- every occurrence is launched

    @Test
    public void test_threeOccurrences_threeExecContexts() {
        final Long id = saveAndGetId(new Request());
        final long start = first(id);

        for (int i = 0; i < 3; i++) {
            final long now = start + i * PERIOD;
            final ScheduleRun run = fireAndLaunch(id, now);
            assertEquals(LAUNCHED.name(), run.state);
            assertEquals(now, run.scheduledOn);
            assertEquals(1, run.getScheduleRunParams().count);
            assertEquals(now + PERIOD, schedule(id).nextFireOn);

            finish(run, now + MINUTE);
            assertEquals(FINISHED, runStateOf(run.id));
        }
        assertEquals(3, runs(id).size());
        assertEquals(3, execContextIds(getSourceCode()).size());
        assertEquals(3, runs(id).stream().map(r -> r.execContextId).distinct().count());
    }

    @Test
    public void test_notDueYet_andTheSameTimeTwice() {
        final Long id = saveAndGetId(new Request());
        final long start = first(id);

        scheduleTickService.fireSchedule(id, start - 1);
        assertEquals(List.of(), runs(id));

        scheduleTickService.fireSchedule(id, start);
        scheduleTickService.fireSchedule(id, start);
        scheduleTickService.fireSchedule(id, start + PERIOD - 1);
        assertEquals(1, runs(id).size());
    }

    // --- missed occurrences

    @Test
    public void test_gap_fireOnce() {
        final Long id = saveAndGetId(new Request());
        final long latest = first(id) + 4 * PERIOD;

        final ScheduleRun run = fireAndLaunch(id, latest + 3 * MINUTE);

        assertEquals(LAUNCHED.name(), run.state);
        assertEquals(latest, run.scheduledOn);
        assertEquals(5, run.getScheduleRunParams().count);
        assertEquals(1, runs(id).size());
        assertEquals(latest + PERIOD, schedule(id).nextFireOn);
    }

    @Test
    public void test_gap_drop() {
        final Request request = new Request();
        request.missed = ScheduleEnums.Missed.DROP;
        final Long id = saveAndGetId(request);
        final long latest = first(id) + 4 * PERIOD;

        final ScheduleRun run = fireAndLaunch(id, latest + 3 * MINUTE);

        assertEquals(MISSED.name(), run.state);
        assertEquals(5, run.getScheduleRunParams().count);
        assertEquals(1, runs(id).size());
        assertEquals(List.of(), execContextIds(getSourceCode()));
        assertEquals(latest + PERIOD, schedule(id).nextFireOn);

        // within the grace of 120 s
        assertEquals(LAUNCHED.name(), fireAndLaunch(id, latest + PERIOD + 2 * MINUTE).state);
    }

    // --- the previous ExecContext is active

    @Test
    public void test_previousIsStarted_skipped() {
        assertSkippedWhileActive(ec -> {});
    }

    @Test
    public void test_previousIsStopped_skipped() {
        assertSkippedWhileActive(ec -> toState(ec, EnumsApi.ExecContextState.STOPPED));
    }

    private void assertSkippedWhileActive(Consumer<Long> change) {
        final Long id = saveAndGetId(new Request());
        final long start = first(id);
        final ScheduleRun launched = fireAndLaunch(id, start);
        change.accept(launched.execContextId);

        // still going
        scheduleTickService.closeRun(launched.id, start + MINUTE);
        assertEquals(LAUNCHED, runStateOf(launched.id));

        scheduleTickService.fireSchedule(id, start + PERIOD);
        scheduleTickService.fireSchedule(id, start + 2 * PERIOD);

        assertEquals(2, runs(id).size(), "two skipped occurrences are one record");
        final ScheduleRun skipped = runs(id).getFirst();
        assertEquals(SKIPPED.name(), skipped.state);
        assertEquals(start + PERIOD, skipped.scheduledOn);
        assertEquals(start + 2 * PERIOD, skipped.finishedOn);
        assertEquals(2, skipped.getScheduleRunParams().count);
        assertEquals(start + 2 * PERIOD, skipped.getScheduleRunParams().lastScheduledOn);
        assertEquals(List.of(launched.execContextId), skipped.getScheduleRunParams().activeExecContextIds);

        finish(launched, start + 2 * PERIOD + MINUTE);
        final ScheduleRun next = fireAndLaunch(id, start + 3 * PERIOD);
        assertEquals(LAUNCHED.name(), next.state, "the first occurrence after the end");
        assertEquals(1, next.getScheduleRunParams().count, "a skipped occurrence isn't launched later");
        assertEquals(2, execContextIds(getSourceCode()).size());
    }

    @Test
    public void test_previousWaitsForItsNextAttempt_skipped() {
        final SourceCodeImpl sourceCode = deploy(uid + "-archived", 0);
        final Request request = new Request();
        request.sourceCodeUid = sourceCode.uid;
        final Long id = saveAndGetId(request);
        final long start = first(id);
        assertFalse(sourceCodeTxServiceLocal.archiveSourceCodeById(sourceCode.id, context()).isErrorMessages());

        assertEquals(CLAIMED.name(), fireAndLaunch(id, start).state);

        final ScheduleRun second = fireAndLaunch(id, start + PERIOD);
        assertEquals(SKIPPED.name(), second.state);
        assertEquals(List.of(), second.getScheduleRunParams().activeExecContextIds, "it has no ExecContext yet");
    }

    @Test
    public void test_startedByHand_skipped_aChildIsNot() {
        final SourceCodeImpl other = deploy(uid + "-root", 0);
        final ExecContextImpl root = startByHand(other, null);
        final ExecContextImpl child = startByHand(getSourceCode(), root.id);
        final Long id = saveAndGetId(new Request());
        final long start = first(id);

        final ScheduleRun launched = fireAndLaunch(id, start);
        assertEquals(LAUNCHED.name(), launched.state, "the child ExecContext #" + child.id + " holds no place");
        finish(launched, start + MINUTE);

        final ExecContextImpl byHand = startByHand(getSourceCode(), null);
        final ScheduleRun skipped = fireAndLaunch(id, start + PERIOD);
        assertEquals(SKIPPED.name(), skipped.state);
        assertEquals(List.of(byHand.id), skipped.getScheduleRunParams().activeExecContextIds);

        // what a page needs for its links
        final List<ScheduleData.RunItem> items = scheduleService.getRuns(id, PageRequest.of(0, 10), context()).runs.getContent();
        assertEquals(Map.of(byHand.id, getSourceCode().id), items.get(0).sourceCodeIds());
        assertEquals(Map.of(launched.execContextId, getSourceCode().id), items.get(1).sourceCodeIds());
    }

    @Test
    public void test_twoInstances() {
        final Request request = new Request();
        request.instances = 2;
        final Long id = saveAndGetId(request);
        final long start = first(id);

        final ScheduleRun first = fireAndLaunch(id, start);
        final ScheduleRun second = fireAndLaunch(id, start + PERIOD);
        assertEquals(LAUNCHED.name(), first.state);
        assertEquals(LAUNCHED.name(), second.state);

        final ScheduleRun third = fireAndLaunch(id, start + 2 * PERIOD);
        assertEquals(SKIPPED.name(), third.state);
        assertEquals(List.of(second.execContextId, first.execContextId), third.getScheduleRunParams().activeExecContextIds);
    }

    // --- the state of the schedule

    @Test
    public void test_disabled_firesNothing() {
        final Request request = new Request();
        request.enabled = false;
        final Long id = saveAndGetId(request);
        final long start = first(id);

        scheduleTickService.fireSchedule(id, start);
        scheduleTickService.tick(start);
        assertEquals(List.of(), runs(id));
        assertEquals(start, schedule(id).nextFireOn);
    }

    @Test
    public void test_endDate_completes() {
        final Request request = new Request();
        final LocalDateTime startAt = localNow().plusMinutes(2);
        request.cadence = new ScheduleData.CadenceRequest(INTERVAL, LA, null, 5, startAt, startAt.plusMinutes(8));
        final Long id = saveAndGetId(request);
        final long start = first(id);

        finish(fireAndLaunch(id, start), start + MINUTE);
        assertEquals(ENABLED, stateOf(id));

        // the 2nd occurrence is the last one before the end date, and the tick comes long after it
        final ScheduleRun last = fireAndLaunch(id, start + 10 * PERIOD);
        assertEquals(LAUNCHED.name(), last.state);
        assertEquals(start + PERIOD, last.scheduledOn);
        assertEquals(1, last.getScheduleRunParams().count, "there was nothing after the end date");
        assertEquals(COMPLETED, stateOf(id));
        assertNull(schedule(id).nextFireOn);
    }

    // --- AFTER_END

    @Test
    public void test_afterEnd() {
        final Request request = new Request();
        request.cadence = every(AFTER_END, 10, null);
        final Long id = saveAndGetId(request);
        final long start = first(id);

        final ScheduleRun run = fireAndLaunch(id, start);
        assertEquals(LAUNCHED.name(), run.state);
        assertNull(schedule(id).nextFireOn, "the next time isn't known while the run is going");
        assertEquals(ENABLED, stateOf(id));

        // an hour later the tick finds the end: the time is counted from the end, not from the tick
        finish(run, start + 60 * MINUTE);
        final long end = Objects.requireNonNull(run(run.id).finishedOn);
        assertEquals(Objects.requireNonNull(execContextCacheLocal.findById(Objects.requireNonNull(run.execContextId), true)).completedOn, end);
        final long next = Objects.requireNonNull(schedule(id).nextFireOn);
        assertEquals(0, next % MINUTE);
        assertTrue(next >= end + 10 * MINUTE && next < end + 11 * MINUTE, "next: " + next + ", end: " + end);

        // skipped because of somebody else's ExecContext: counted from now
        startByHand(getSourceCode(), null);
        final ScheduleRun skipped = fireAndLaunch(id, next + 30_000L);
        assertEquals(SKIPPED.name(), skipped.state);
        assertEquals(next + 11 * MINUTE, schedule(id).nextFireOn);
    }

    // --- how a run ends

    @Test
    public void test_taskInError_finishedWithErrors() {
        final Long id = saveAndGetId(new Request());
        final long start = first(id);
        final ScheduleRun run = fireAndLaunch(id, start);

        final TaskImpl task = taskRepositoryForTestLocal.findByExecContextIdAsList(Objects.requireNonNull(run.execContextId)).getFirst();
        task.execState = EnumsApi.TaskExecState.ERROR.value;
        taskRepositoryForTestLocal.save(task);

        finish(run, start + MINUTE);
        assertEquals(FINISHED_WITH_ERRORS, runStateOf(run.id));
        assertEquals(1, run(run.id).getScheduleRunParams().errorTasks);
        assertEquals(1, schedule(id).getScheduleParams().failuresInRow);
        assertEquals(ENABLED, stateOf(id));
    }

    @Test
    public void test_fiveFailuresInRow_disable() {
        final Request request = new Request();
        request.instances = 2;
        final Long id = saveAndGetId(request);
        final long start = first(id);

        for (int i = 0; i < 4; i++) {
            fail(fireAndLaunch(id, start + i * PERIOD), start + i * PERIOD + MINUTE);
            assertEquals(i + 1, schedule(id).getScheduleParams().failuresInRow);
        }
        // one which succeeds sets the count back
        finish(fireAndLaunch(id, start + 4 * PERIOD), start + 4 * PERIOD + MINUTE);
        assertEquals(0, schedule(id).getScheduleParams().failuresInRow);

        for (int i = 5; i < 9; i++) {
            fail(fireAndLaunch(id, start + i * PERIOD), start + i * PERIOD + MINUTE);
        }
        assertEquals(ENABLED, stateOf(id));

        final ScheduleRun fifth = fireAndLaunch(id, start + 9 * PERIOD);
        scheduleTickService.fireSchedule(id, start + 10 * PERIOD);
        final Long claimed = runs(id).getFirst().id;
        assertEquals(CLAIMED, runStateOf(claimed));

        fail(fifth, start + 10 * PERIOD);
        assertEquals(DISABLED, stateOf(id));
        final ScheduleParams params = schedule(id).getScheduleParams();
        assertEquals(5, params.failuresInRow);
        assertEquals("failures in a row: 5, the last one is run #" + fifth.id + ", FINISHED_WITH_ERRORS", params.disabledReason);
        assertEquals(CANCELLED, runStateOf(claimed), "what is CLAIMED isn't launched any more");

        final int count = runs(id).size();
        scheduleTickService.fireSchedule(id, start + 20 * PERIOD);
        assertEquals(count, runs(id).size());
    }

    @Test
    public void test_execContextWasDeleted() {
        final Long id = saveAndGetId(new Request());
        final long start = first(id);
        final ScheduleRun run = fireAndLaunch(id, start);
        toState(run.execContextId, EnumsApi.ExecContextState.STOPPED);
        assertFalse(execContextTopLevelServiceForDelete.deleteExecContextById(run.execContextId, context()).isErrorMessages());

        scheduleTickService.tick(start + MINUTE);

        assertEquals(EXEC_CONTEXT_DELETED, runStateOf(run.id));
        assertEquals(start + MINUTE, run(run.id).finishedOn);
        assertEquals(0, schedule(id).getScheduleParams().failuresInRow);
        assertEquals(LAUNCHED.name(), fireAndLaunch(id, start + PERIOD).state);
    }

    // --- ONCE

    private Long saveOnce(Consumer<Request> change) {
        final Request request = new Request();
        request.cadence = once(localNow().plusMinutes(2));
        change.accept(request);
        return saveAndGetId(request);
    }

    @Test
    public void test_once_tenTicks_oneRun() {
        final Long id = saveOnce(r -> {});
        final long time = first(id);

        for (int i = 0; i < 10; i++) {
            scheduleTickService.tick(time + i * MINUTE);
        }
        assertEquals(COMPLETED, stateOf(id));
        assertNull(schedule(id).nextFireOn);
        assertEquals(1, runs(id).size());

        // COMPLETED already, and the run is launched
        final ScheduleRun run = launch(runs(id).getFirst().id, time);
        assertEquals(LAUNCHED.name(), run.state);

        finish(run, time + 20 * MINUTE);
        assertEquals(FINISHED, runStateOf(run.id));
        assertEquals(COMPLETED, stateOf(id));
        scheduleTickService.tick(time + 24 * 60 * MINUTE);
        assertEquals(1, runs(id).size());
        assertEquals(1, execContextIds(getSourceCode()).size());
    }

    @Test
    public void test_once_isCompletedWhateverBecomesOfTheRun() {
        // LAUNCH_FAILED
        final SourceCodeImpl archived = deploy(uid + "-archived", 0);
        final Long failed = saveOnce(r -> r.sourceCodeUid = archived.uid);
        assertFalse(sourceCodeTxServiceLocal.archiveSourceCodeById(archived.id, context()).isErrorMessages());
        final long time = first(failed);
        ScheduleRun run = fireAndLaunch(failed, time);
        for (int i = 0; i < 3; i++) {
            run = launch(run.id, Objects.requireNonNull(run.nextAttemptOn));
        }
        assertEquals(LAUNCH_FAILED.name(), run.state);
        assertEquals(COMPLETED, stateOf(failed));

        // FINISHED_WITH_ERRORS
        final Long withErrors = saveOnce(r -> {});
        fail(fireAndLaunch(withErrors, first(withErrors)), time + MINUTE);
        assertEquals(COMPLETED, stateOf(withErrors));

        // SKIPPED
        startByHand(getSourceCode(), null);
        final Long skipped = saveOnce(r -> {});
        assertEquals(SKIPPED.name(), fireAndLaunch(skipped, first(skipped)).state);
        assertEquals(COMPLETED, stateOf(skipped));
    }

    @Test
    public void test_once_missedByAnHour() {
        final Long fireOnce = saveOnce(r -> {});
        final long time = first(fireOnce);
        final ScheduleRun late = fireAndLaunch(fireOnce, time + 60 * MINUTE);
        assertEquals(LAUNCHED.name(), late.state);
        assertEquals(time, late.scheduledOn);
        assertEquals(COMPLETED, stateOf(fireOnce));

        final Long drop = saveOnce(r -> r.missed = ScheduleEnums.Missed.DROP);
        assertEquals(MISSED.name(), fireAndLaunch(drop, first(drop) + 60 * MINUTE).state);
        assertEquals(1, runs(drop).size());
        assertEquals(COMPLETED, stateOf(drop));
    }

    // --- the whole tick

    /** As after a restart of the Dispatcher: the record says CLAIMED, and there is no event. */
    @Test
    public void test_tick_launchesWhatIsClaimed() {
        final Long id = saveOnce(r -> {});
        final long time = first(id);
        change(id, s -> {
            s.state = COMPLETED.name();
            s.nextFireOn = null;
        });
        final Long runId = timerRun(id, time);
        final var queue = scheduleLaunchService.getLaunchQueue();
        assertEquals(0, queue.size(id));

        scheduleTickService.tick(time);
        scheduleTickService.tick(time + MINUTE);
        assertEquals(1, queue.size(id), "it's handed over once");

        queue.deRegisterProcessSuspender();
        queue.processPoolOfExecutors(id);
        await().atMost(Duration.ofSeconds(30)).until(() -> runStateOf(runId) == LAUNCHED);
        assertEquals(1, execContextIds(getSourceCode()).size());
        assertEquals(time + MINUTE, scheduleTickService.lastTickOn());
    }

    @Test
    public void test_tick_theNextAttemptIsHandedOverWhenItIsDue() {
        final Long id = saveAndGetId(new Request());
        final long start = first(id);
        final Long runId = timerRun(id, start - 10 * PERIOD);
        assertTrue(scheduleTxService.postponeLaunch(runId, start - MINUTE, new ScheduleRunParams()));

        scheduleTickService.tick(start - 2 * MINUTE);
        assertEquals(0, scheduleLaunchService.getLaunchQueue().size(id));

        scheduleTickService.tick(start - MINUTE);
        assertEquals(1, scheduleLaunchService.getLaunchQueue().size(id));
    }

    @Test
    public void test_tick_underTheHold_onlyCloses() {
        final Long id = saveAndGetId(new Request());
        final long start = first(id);
        final ScheduleRun run = fireAndLaunch(id, start);
        toFinished(run.execContextId);
        final Long waiting = saveAndGetId(new Request());
        timerRun(waiting, start);

        scheduleService.setOnHold(true);
        scheduleTickService.tick(start + PERIOD);
        assertEquals(FINISHED, runStateOf(run.id));
        assertEquals(1, runs(id).size());
        assertEquals(0, scheduleLaunchService.getLaunchQueue().size(waiting));

        // on release every due schedule is handled as one which has missed its times
        scheduleService.setOnHold(false);
        scheduleTickService.tick(start + 3 * PERIOD);
        assertEquals(2, runs(id).size());
        assertEquals(3, runs(id).getFirst().getScheduleRunParams().count);
        assertEquals(1, scheduleLaunchService.getLaunchQueue().size(waiting));
    }

    @Test
    public void test_tick_anErrorInOneScheduleDoesNotStopTheOthers() {
        final Long broken = saveAndGetId(new Request());
        final Long healthy = saveAndGetId(new Request());
        final long start = Math.max(first(broken), first(healthy));
        change(broken, s -> {
            final ScheduleParams params = s.getScheduleParams();
            params.cadence.everyMinutes = null;
            s.updateParams(params);
            s.nextFireOn = start - MINUTE;
        });

        scheduleTickService.tick(start);

        assertEquals(List.of(), runs(broken));
        assertEquals(1, runs(healthy).size());
        assertEquals(start, scheduleTickService.lastTickOn());
    }

    /** The clock of the application stands still in tests: they would see schedules fire by themselves. */
    @Test
    public void test_theClockDoesNothingInTests() {
        final Long before = scheduleTickService.lastTickOn();
        tickSchedulingConfig.tick();
        assertEquals(before, scheduleTickService.lastTickOn());
    }

    // --- helpers

    private long first(Long scheduleId) {
        return Objects.requireNonNull(schedule(scheduleId).nextFireOn);
    }

    /** Fires the schedule and launches its newest run, when it is CLAIMED. */
    private ScheduleRun fireAndLaunch(Long scheduleId, long now) {
        scheduleTickService.fireSchedule(scheduleId, now);
        return launch(runs(scheduleId).getFirst().id, now);
    }

    private ScheduleRun launch(Long runId, long now) {
        scheduleLaunchService.launch(runId, now);
        return run(runId);
    }

    private void finish(ScheduleRun run, long now) {
        toFinished(run.execContextId);
        scheduleTickService.closeRun(run.id, now);
    }

    private void fail(ScheduleRun run, long now) {
        toState(run.execContextId, EnumsApi.ExecContextState.ERROR);
        scheduleTickService.closeRun(run.id, now);
        assertEquals(FINISHED_WITH_ERRORS, runStateOf(run.id));
    }
}
