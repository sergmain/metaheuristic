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
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.ScheduleRun;
import ai.metaheuristic.ai.dispatcher.beans.SourceCodeImpl;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.event.events.LaunchScheduleRunEvent;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeSyncService;
import ai.metaheuristic.ai.dispatcher.test.tx.TxSupportForTestingService;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.CommonConsts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.RunState.*;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/** A CLAIMED run becomes an ExecContext, or doesn't. */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ScheduleLaunchServiceTest extends ScheduleTestBase {

    // a whole minute in the past: nothing of the clock works here, only the moments passed to launch()
    private static final long TIME = System.currentTimeMillis() / MINUTE * MINUTE - 10 * MINUTE;

    @Autowired private TxSupportForTestingService txSupportForTestingServiceLocal;
    @Autowired private VariableTxService variableTxServiceLocal;

    @Test
    public void test_launch() {
        final Request request = new Request();
        final Long scheduleId = saveAndGetId(request);
        final Long runId = timerRun(scheduleId, TIME);

        scheduleLaunchService.launch(runId, TIME + 1_500L);

        final ScheduleRun run = run(runId);
        assertEquals(LAUNCHED.name(), run.state);
        assertEquals(1, run.getScheduleRunParams().attempts);
        assertEquals(TIME + 1_500L, run.getScheduleRunParams().firedOn);
        assertEquals(uid, run.getScheduleRunParams().sourceCodeUid);
        assertEquals(getSourceCode().id, run.getScheduleRunParams().sourceCodeId);
        assertNull(run.finishedOn);

        final Long execContextId = Objects.requireNonNull(run.execContextId);
        final ExecContextImpl ec = Objects.requireNonNull(execContextCacheLocal.findById(execContextId, true));
        assertEquals(EnumsApi.ExecContextState.STARTED.code, ec.state);
        assertEquals(getSourceCode().id, ec.sourceCodeId);
        assertEquals("schedule '" + request.name + "' #" + scheduleId + ", run #" + runId + ", scheduled " + ScheduleUtils.asInstant(TIME),
                ec.getExecContextParamsYaml().desc);

        assertEquals("alpha-value", contentOf("alpha", execContextId));
        assertTrue(variable("nothing", execContextId).nullified);
        assertTrue(variable("production", execContextId).nullified);
        assertEquals(ScheduleUtils.asInstant(TIME), contentOf("scheduledOn", execContextId));
        assertEquals(ScheduleUtils.asInstant(TIME + 1_500L), contentOf("firedOn", execContextId));
        assertEquals(runId.toString(), contentOf("runId", execContextId));

        scheduleLaunchService.launch(runId, TIME + 2_000L);
        assertEquals(List.of(execContextId), execContextIds(getSourceCode()), "the same event again creates nothing");
        assertEquals(1, run(runId).getScheduleRunParams().attempts);
    }

    @Test
    public void test_runNow_goesThroughTheQueue() {
        final Long scheduleId = saveAndGetId(new Request());
        final var queue = scheduleLaunchService.getLaunchQueue();

        final Long runId = runNow(scheduleId);
        await().atMost(Duration.ofSeconds(10)).until(() -> queue.size(scheduleId) == 1);
        assertEquals(CLAIMED, runStateOf(runId));

        queue.putToQueue(new LaunchScheduleRunEvent(scheduleId, runId));
        assertEquals(1, queue.size(scheduleId), "an event which waits already isn't added twice");

        queue.deRegisterProcessSuspender();
        queue.processPoolOfExecutors(scheduleId);
        await().atMost(Duration.ofSeconds(30)).until(() -> runStateOf(runId) == LAUNCHED);
        assertEquals(1, execContextIds(getSourceCode()).size());
    }

    /** The launch has read the run as CLAIMED and waits for the lock of the SourceCode when the schedule is disabled. */
    @Test
    public void test_cancelledDuringTheLaunch_leavesNoExecContext() {
        final Long scheduleId = saveAndGetId(new Request());
        final Long runId = timerRun(scheduleId, TIME);

        final List<Thread> launches = SourceCodeSyncService.getWithSyncForCreation(getSourceCode().id, () -> {
            final List<Thread> threads = launchUpToTheLock(runId);
            assertFalse(scheduleService.targetState(scheduleId, ScheduleEnums.State.DISABLED, context()).isErrorMessages());
            return threads;
        });
        join(launches);

        final ScheduleRun run = run(runId);
        assertEquals(CANCELLED.name(), run.state);
        assertNull(run.execContextId);
        assertEquals(List.of(), execContextIds(getSourceCode()), "the ExecContext was rolled back");
        assertEquals(0, schedule(scheduleId).getScheduleParams().failuresInRow);
    }

    /** Both have counted the ExecContexts and found none when the first of them gets the lock of the SourceCode. */
    @Test
    public void test_twoSchedulesOfOneSourceCode_getOneExecContext() {
        final Long first = saveAndGetId(new Request());
        final Long second = saveAndGetId(new Request());
        final Long firstRun = timerRun(first, TIME);
        final Long secondRun = timerRun(second, TIME);

        join(SourceCodeSyncService.getWithSyncForCreation(getSourceCode().id, () -> launchUpToTheLock(firstRun, secondRun)));

        final List<Long> execContextIds = execContextIds(getSourceCode());
        assertEquals(1, execContextIds.size());
        assertEquals(List.of(LAUNCHED, SKIPPED), Stream.of(firstRun, secondRun).map(this::runStateOf).sorted().toList());

        final ScheduleRun skipped = Stream.of(firstRun, secondRun).map(this::run).filter(r -> SKIPPED.name().equals(r.state)).findFirst().orElseThrow();
        assertEquals(execContextIds, skipped.getScheduleRunParams().activeExecContextIds);
        assertNull(skipped.getScheduleRunParams().firedOn);
        assertNotNull(skipped.finishedOn);
    }

    @Test
    public void test_theOnlyPlaceIsTakenByHand() {
        final SourceCodeImpl one = deploy(uid + "-one", 1);
        final ExecContextImpl byHand = startByHand(one, null);
        final Request request = new Request();
        request.sourceCodeUid = one.uid;
        final Long scheduleId = saveAndGetId(request);
        final Long runId = timerRun(scheduleId, TIME);

        scheduleLaunchService.launch(runId, TIME);

        assertEquals(SKIPPED, runStateOf(runId));
        assertEquals(List.of(byHand.id), run(runId).getScheduleRunParams().activeExecContextIds);
        assertEquals(List.of(byHand.id), execContextIds(one));
        assertEquals(0, schedule(scheduleId).getScheduleParams().failuresInRow, "it isn't a failure");
    }

    @Test
    public void test_prefix_anOlderVersionHoldsAPlace() {
        final SourceCodeImpl older = deploy(uid + "-a", 0);
        final ExecContextImpl ofOlder = startByHand(older, null);
        assertFalse(sourceCodeTxServiceLocal.archiveSourceCodeById(older.id, context()).isErrorMessages());
        final SourceCodeImpl newer = deploy(uid + "-b", 0);

        final Request request = new Request();
        request.sourceCodeUid = uid + "-";
        request.uidMatch = ScheduleEnums.UidMatch.PREFIX;
        final Long scheduleId = saveAndGetId(request);

        final Long skipped = timerRun(scheduleId, TIME);
        scheduleLaunchService.launch(skipped, TIME);
        assertEquals(SKIPPED, runStateOf(skipped));
        assertEquals(List.of(), execContextIds(newer));

        toFinished(ofOlder.id);
        final Long launched = timerRun(scheduleId, TIME + MINUTE);
        scheduleLaunchService.launch(launched, TIME + MINUTE);
        assertEquals(LAUNCHED, runStateOf(launched));
        assertEquals(newer.uid, run(launched).getScheduleRunParams().sourceCodeUid, "the one which isn't archived");
        assertEquals(1, execContextIds(newer).size());
    }

    @Test
    public void test_archivedSourceCode_fourAttempts() {
        final SourceCodeImpl sourceCode = deploy(uid + "-archived", 0);
        final Request request = new Request();
        request.sourceCodeUid = sourceCode.uid;
        final Long scheduleId = saveAndGetId(request);
        final Long runId = timerRun(scheduleId, TIME);
        assertFalse(sourceCodeTxServiceLocal.archiveSourceCodeById(sourceCode.id, context()).isErrorMessages());

        assertAttempt(runId, TIME, 1, TIME + MINUTE);
        scheduleLaunchService.launch(runId, TIME + MINUTE - 1);
        assertEquals(1, run(runId).getScheduleRunParams().attempts, "the next attempt isn't due");

        assertAttempt(runId, TIME + MINUTE, 2, TIME + 6 * MINUTE);
        assertAttempt(runId, TIME + 6 * MINUTE, 3, TIME + 21 * MINUTE);
        assertEquals(0, schedule(scheduleId).getScheduleParams().failuresInRow);

        scheduleLaunchService.launch(runId, TIME + 21 * MINUTE);
        final ScheduleRun run = run(runId);
        assertEquals(LAUNCH_FAILED.name(), run.state);
        assertEquals(4, run.getScheduleRunParams().attempts);
        assertNull(run.nextAttemptOn);
        assertEquals(TIME + 21 * MINUTE, run.finishedOn);
        assertEquals(1, schedule(scheduleId).getScheduleParams().failuresInRow, "four attempts are one failure");
        assertEquals(ScheduleEnums.State.ENABLED, stateOf(scheduleId));
    }

    private void assertAttempt(Long runId, long now, int attempts, long nextAttemptOn) {
        scheduleLaunchService.launch(runId, now);
        final ScheduleRun run = run(runId);
        assertEquals(CLAIMED.name(), run.state);
        assertEquals(attempts, run.getScheduleRunParams().attempts);
        assertEquals(nextAttemptOn, run.nextAttemptOn);
        assertError("01.873.020", run.getScheduleRunParams().errors);
        assertNull(run.getScheduleRunParams().firedOn);
    }

    /** The error comes from the creation path itself: a required input has no value, as after a change of the .mhsc. */
    @Test
    public void test_errorOfTheCreationPath_thenSuccess() {
        final Request request = new Request();
        final Long scheduleId = saveAndGetId(request);
        change(scheduleId, s -> {
            final var params = s.getScheduleParams();
            params.inputs.remove("alpha");
            s.updateParams(params);
        });
        final Long runId = timerRun(scheduleId, TIME);

        scheduleLaunchService.launch(runId, TIME);
        assertEquals(CLAIMED, runStateOf(runId));
        final List<String> errors = run(runId).getScheduleRunParams().errors;
        assertError("563.110", errors);
        assertTrue(errors.getFirst().contains("01.562.120"), errors.getFirst());
        assertEquals(List.of(), execContextIds(getSourceCode()));

        save(request);
        scheduleLaunchService.launch(runId, TIME + MINUTE);
        assertEquals(LAUNCHED, runStateOf(runId));
        assertEquals(2, run(runId).getScheduleRunParams().attempts);
        assertEquals(List.of(), run(runId).getScheduleRunParams().errors, "the errors are those of the last attempt");
        assertNull(run(runId).nextAttemptOn);
    }

    @Test
    public void test_underTheHold_theRunStaysClaimed() {
        final Long scheduleId = saveAndGetId(new Request());
        final Long runId = timerRun(scheduleId, TIME);

        scheduleService.setOnHold(true);
        scheduleLaunchService.launch(runId, TIME);
        assertEquals(CLAIMED, runStateOf(runId));
        assertEquals(0, run(runId).getScheduleRunParams().attempts);

        scheduleService.setOnHold(false);
        scheduleLaunchService.launch(runId, TIME);
        assertEquals(LAUNCHED, runStateOf(runId));
    }

    @Test
    public void test_skippedRunOfAfterEnd_givesTheNextTime() {
        final Request request = new Request();
        request.cadence = every(ScheduleEnums.CadenceKind.AFTER_END, 10, null);
        final Long scheduleId = saveAndGetId(request);
        change(scheduleId, s -> s.nextFireOn = null);
        final Long runId = timerRun(scheduleId, TIME);
        startByHand(getSourceCode(), null);

        scheduleLaunchService.launch(runId, TIME + 1L);

        assertEquals(SKIPPED, runStateOf(runId));
        assertEquals(TIME + 11 * MINUTE, schedule(scheduleId).nextFireOn, "counted from the moment it was skipped");
    }

    // --- helpers

    /** Launches the runs, each on a thread of its own, and returns when every one of them waits for the lock which the caller holds. */
    private List<Thread> launchUpToTheLock(Long... runIds) {
        final List<Thread> threads = Arrays.stream(runIds)
                .map(runId -> Thread.ofPlatform().start(() -> scheduleLaunchService.launch(runId, TIME)))
                .toList();
        await().atMost(Duration.ofSeconds(30)).until(() -> threads.stream().allMatch(ScheduleLaunchServiceTest::isWaitingForTheSourceCode));
        return threads;
    }

    private static boolean isWaitingForTheSourceCode(Thread thread) {
        return thread.getState() == Thread.State.WAITING &&
                Arrays.stream(thread.getStackTrace()).anyMatch(e -> "getWithSyncForCreation".equals(e.getMethodName()));
    }

    private static void join(List<Thread> threads) {
        await().atMost(Duration.ofSeconds(30)).until(() -> threads.stream().noneMatch(Thread::isAlive));
    }

    private Variable variable(String name, Long execContextId) {
        final Variable v = txSupportForTestingServiceLocal.findVariableInAllInternalContexts(name, CommonConsts.TOP_LEVEL_CONTEXT_ID, execContextId);
        assertNotNull(v, "Variable '" + name + "'");
        return v;
    }

    private String contentOf(String name, Long execContextId) {
        return variableTxServiceLocal.getVariableDataAsString(variable(name, execContextId).id);
    }
}
