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

package ai.metaheuristic.ai.dispatcher.exec_context_segment;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextJoin;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegment;
import ai.metaheuristic.ai.dispatcher.data.TaskData;
import ai.metaheuristic.ai.dispatcher.event.events.VariableUploadedEvent;
import ai.metaheuristic.ai.dispatcher.exec_context_graph.ExecContextGraftService;
import ai.metaheuristic.ai.dispatcher.exec_context_graph.ExecContextGraftTxService;
import ai.metaheuristic.ai.dispatcher.exec_context_variable_state.ExecContextVariableStateTopLevelService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextJoinRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeInitService;
import ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 7 of 076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN: a lock per part record. On one ExecContext with two live lines A and B
 * grafted under the splitter of S1 (segments A and B, both registered with the derived join {@code post} of the root
 * segment):
 * <ul>
 *   <li>a lock of one part record holds back no writer of another record - of another segment, or of another part of the
 *       same segment;</li>
 *   <li>a state change whose closure reaches the join's segment writes under both task-state locks: while the lock of the
 *       join's segment is held elsewhere it waits, its first attempt rolled back, and it completes once that lock is
 *       released;</li>
 *   <li>state changes and output registrations of the Tasks of A and B at once all persist, with no
 *       {@link ObjectOptimisticLockingFailureException}.</li>
 * </ul>
 * A state change is made with the lock set and the transaction of
 * {@code ExecContextTaskStateService#updateTaskExecStatesExecContext} ({@link #changeState}); an output registration
 * through {@link ExecContextVariableStateTopLevelService#registerVariableStateInternal}, the flush of an upload.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class SegmentPartsConcurrencyTest extends PreparingSourceCode {

    /** How long a writer may take, and how long a lock holder waits to be released. */
    private static final long BOUND_SECONDS = 20;
    /** How long a writer that waits for a lock is watched before the lock is released. */
    private static final long WAITING_SECONDS = 3;
    private static final String ROOT_CTX = "1";

    @Autowired private PreparingSourceCodeInitService preparingSourceCodeInitService;
    @Autowired private ExecContextBaselineSupport support;
    @Autowired private SegmentInvariantAsserts invariants;
    @Autowired private ExecContextSegmentPartTxService partTxService;
    @Autowired private ExecContextSegmentReadService segmentReadService;
    @Autowired private ExecContextGraftService execContextGraftService;
    @Autowired private ExecContextGraftTxService graftTxService;
    @Autowired private ExecContextSegmentLineCtxService lineCtxService;
    @Autowired private ExecContextSegmentStateTxService segmentStateTxService;
    @Autowired private ExecContextSegmentVariableStateTxService segmentVariableStateTxService;
    @Autowired private ExecContextVariableStateTopLevelService variableStateTopLevelService;
    @Autowired private ExecContextSegmentRepository segmentRepository;
    @Autowired private ExecContextJoinRepository joinRepository;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://segment-baseline-s1", EnumsApi.SourceCodeLang.mhsc, SegmentFixtureShapes.S1.mhsc());
    }

    /** A live line of group {@code line} under the splitter, registered with its derived join. */
    private record LiveLine(String ctx, Long head, Long tail) {}

    /** A produced, started, not run S1 ExecContext with the live lines A and B, both registered with post. */
    private record Fixture(Long ecId, Long postId, LiveLine a, LiveLine b) {}

    private Fixture twoLines() {
        final PreparingData.PreparingSourceCodeData data =
                preparingSourceCodeInitService.beforePreparingSourceCode(SegmentFixtureShapes.S1.mhsc(), EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl ec = support.createAndStart(data, SegmentFixtureShapes.S1.items());
        setExecContextForTest(ec);
        final Long splitterId = taskId(ec.id, "splitter", ROOT_CTX);
        final LiveLine a = liveLine(ec.id, splitterId);
        final LiveLine b = liveLine(ec.id, splitterId);
        quiesce(ec.id);
        final Long postId = taskId(ec.id, "post", ROOT_CTX);
        assertEquals(2, joinOf(ec.id, postId).linesRegistered, "FIXTURE: both lines are registered with post");
        assertNotEquals(a.ctx(), b.ctx(), "FIXTURE: two segments");
        return new Fixture(ec.id, postId, a, b);
    }

    private Long taskId(Long ecId, String processCode, String ctx) {
        return support.rows(ecId).stream().filter(r -> r.processCode().equals(processCode) && r.ctx().equals(ctx))
                .findFirst().orElseThrow(() -> new AssertionError("no Task " + processCode + "@" + ctx)).id();
    }

    private LiveLine liveLine(Long ecId, Long splitterId) {
        final ExecContextGraftService.GraftSetup gs = execContextGraftService.graftSetup(ecId, splitterId, new ExecContextGraftService.GroupRef("line"));
        final ExecContextSegmentLineCtxService.AllocatedLine line = lineCtxService.allocateOutOfBand(ecId, gs.lineBaseCtxId());
        final List<Long> created = new ArrayList<>();
        locked(ecId, () -> graftTxService.createGroupTasksTx(gs.sec(), gs.ecd(), splitterId, line.lineCtxId(), gs.rootProcessCode(), List.of(),
                new ArrayList<>(), created, ExecContextSegmentTxService.SegmentStart.own(line.segmentId()), true));
        assertEquals(2, created.size(), "FIXTURE: the line is lineHead -> lineTail");
        return new LiveLine(line.lineCtxId(), created.get(0), created.get(1));
    }

    /** One transaction of the fixture under every part record of the ExecContext's segments. */
    private void locked(Long ecId, Runnable tx) {
        SegmentLocks.withLocksVoid(segmentReadService.partRecordIdsOfExecContext(ecId, SegmentLocks.PARTS_ALL), tx);
    }

    /** Waits until the ExecContext's segments and their part records stop moving (the queued variable-state flush). */
    private void quiesce(Long ecId) {
        final AtomicReference<String> last = new AtomicReference<>();
        final AtomicInteger stableReads = new AtomicInteger();
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(300))
                .until(() -> {
                    final String now = segmentReadService.changeVersion(ecId);
                    if (now.equals(last.getAndSet(now))) {
                        return stableReads.incrementAndGet() >= 2;
                    }
                    stableReads.set(0);
                    return false;
                });
    }

    /** The lock set of one part record: the record of {@code part} of the segment owning {@code ctx}. */
    private Map<Part, Set<Long>> recordOf(Long ecId, String ctx, Part part) {
        final Map<Part, Set<Long>> m = segmentReadService.partRecordIdsOfCtx(ecId, ctx, Set.of(part));
        assertEquals(1, m.getOrDefault(part, Set.of()).size(), "FIXTURE: one " + part + " record of the segment of " + ctx);
        return m;
    }

    /**
     * A state change as {@code ExecContextTaskStateService#updateTaskExecStatesExecContext} makes it: the task-state record
     * of the Task's segment, the records of the closure and of the joins through the retry, around the segment
     * transaction.
     */
    private void changeState(Long ecId, Long taskId, String ctx, EnumsApi.TaskExecState state) {
        SegmentLocks.withLocks(segmentReadService.partRecordIdsOfTasks(ecId, List.of(taskId), SegmentLocks.PARTS_TASK_STATE),
                () -> segmentStateTxService.updateTaskExecStates(ecId, List.of(new TaskData.TaskWithStateAndTaskContextId(taskId, state, ctx))));
    }

    /** The flush of an upload of the output {@code variableId} of {@code taskId}. */
    private void registerOutput(Long ecId, Long taskId, long variableId) {
        variableStateTopLevelService.registerVariableStateInternal(ecId, List.of(new VariableUploadedEvent(ecId, taskId, variableId, true)), ecId);
    }

    /** The variable-state entry of a created Task with one output, not inited. */
    private void registerCreatedTask(Long ecId, LiveLine line, Long taskId, long outputId) {
        final ExecContextApiData.VariableState entry = new ExecContextApiData.VariableState();
        entry.taskId = taskId;
        entry.execContextId = ecId;
        entry.taskContextId = line.ctx();
        entry.process = taskId.equals(line.head()) ? "lineHead" : "lineTail";
        entry.inputs = new ArrayList<>();
        final ExecContextApiData.VariableInfo vi = new ExecContextApiData.VariableInfo();
        vi.id = outputId;
        vi.name = "out-" + outputId;
        vi.context = EnumsApi.VariableContext.local;
        vi.inited = false;
        vi.nullified = false;
        entry.outputs = new ArrayList<>(List.of(vi));
        locked(ecId, () -> segmentVariableStateTxService.registerCreatedTasks(ecId, List.of(entry)));
    }

    private ExecContextSegment segmentOf(Long ecId, String ctx) {
        return Objects.requireNonNull(segmentRepository.findByExecContextIdAndLineCtxId(ecId, ctx), "segment of " + ctx);
    }

    private EnumsApi.TaskExecState stateIn(Long ecId, String ctx, Long taskId) {
        return partTxService.parts(segmentOf(ecId, ctx).id).taskState().getExecContextSegmentTaskStateParams()
                .states.getOrDefault(taskId, EnumsApi.TaskExecState.NONE);
    }

    private Integer taskStateVersion(Long ecId, String ctx) {
        return partTxService.parts(segmentOf(ecId, ctx).id).taskState().version;
    }

    private boolean outputInited(Long ecId, String ctx, Long taskId, long outputId) {
        return partTxService.parts(segmentOf(ecId, ctx).id).variableState().getExecContextSegmentVariableStateParams().variableStates.stream()
                .filter(e -> taskId.equals(e.taskId)).findFirst()
                .orElseThrow(() -> new AssertionError("no variable-state entry of Task #" + taskId + " in the record of " + ctx))
                .outputs.stream().filter(o -> Objects.equals(o.id, outputId)).findFirst()
                .orElseThrow(() -> new AssertionError("no output #" + outputId + " in the entry of Task #" + taskId))
                .inited;
    }

    private ExecContextJoin joinOf(Long ecId, Long joinTaskId) {
        return Objects.requireNonNull(joinRepository.findByExecContextIdAndJoinTaskId(ecId, joinTaskId), "join record of #" + joinTaskId);
    }

    private static void awaitRelease(CountDownLatch release) {
        try {
            if (!release.await(BOUND_SECONDS * 3, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the lock holder was never released");
            }
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * A first thread takes the locks of {@code held} and keeps them; {@code writer} runs on a second thread and must
     * complete within the bound while the first thread still holds them.
     */
    private static void completesWhileHeld(Map<Part, ? extends Collection<Long>> held, Runnable writer, String what) throws Exception {
        final CountDownLatch locked = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            final Future<?> holder = pool.submit(() -> SegmentLocks.withLocksVoid(held, () -> {
                locked.countDown();
                awaitRelease(release);
            }));
            assertTrue(locked.await(BOUND_SECONDS, TimeUnit.SECONDS), "the first thread takes the locks of " + held);
            pool.submit(writer).get(BOUND_SECONDS, TimeUnit.SECONDS);
            assertFalse(holder.isDone(), what + ": completed while the first thread still holds the locks of " + held);
            release.countDown();
            holder.get(BOUND_SECONDS, TimeUnit.SECONDS);
        }
        finally {
            release.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(BOUND_SECONDS, TimeUnit.SECONDS), "the threads of the test end");
        }
    }

    @Test
    public void test_theTaskStateLockOfA_holdsBackNoStateChangeOfB() throws Exception {
        final Fixture f = twoLines();

        completesWhileHeld(recordOf(f.ecId(), f.a().ctx(), Part.TASK_STATE),
                () -> changeState(f.ecId(), f.b().head(), f.b().ctx(), EnumsApi.TaskExecState.OK),
                "a state change of a Task of B");

        assertEquals(EnumsApi.TaskExecState.OK, stateIn(f.ecId(), f.b().ctx(), f.b().head()));
        invariants.assertAll(f.ecId());
    }

    @Test
    public void test_theVariableStateLockOfA_holdsBackNoStateChangeOfA() throws Exception {
        final Fixture f = twoLines();

        completesWhileHeld(recordOf(f.ecId(), f.a().ctx(), Part.VARIABLE_STATE),
                () -> changeState(f.ecId(), f.a().head(), f.a().ctx(), EnumsApi.TaskExecState.OK),
                "a state change of a Task of A");

        assertEquals(EnumsApi.TaskExecState.OK, stateIn(f.ecId(), f.a().ctx(), f.a().head()));
        invariants.assertAll(f.ecId());
    }

    @Test
    public void test_theTaskStateLockOfA_holdsBackNoOutputRegistrationOfA() throws Exception {
        final Fixture f = twoLines();
        final long outputId = 900_201L;
        registerCreatedTask(f.ecId(), f.a(), f.a().head(), outputId);
        assertFalse(outputInited(f.ecId(), f.a().ctx(), f.a().head(), outputId), "FIXTURE: the output is not inited");

        completesWhileHeld(recordOf(f.ecId(), f.a().ctx(), Part.TASK_STATE),
                () -> registerOutput(f.ecId(), f.a().head(), outputId),
                "an output registration of a Task of A");

        assertTrue(outputInited(f.ecId(), f.a().ctx(), f.a().head(), outputId), "the output is inited");
        invariants.assertAll(f.ecId());
    }

    @Test
    public void test_aClosureFromAIntoTheJoinsSegment_writesUnderBothTaskStateLocks() throws Exception {
        final Fixture f = twoLines();
        final Map<Part, Set<Long>> rootTaskState = recordOf(f.ecId(), ROOT_CTX, Part.TASK_STATE);
        final Integer aVersionBefore = taskStateVersion(f.ecId(), f.a().ctx());

        final CountDownLatch locked = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            final Future<?> holder = pool.submit(() -> SegmentLocks.withLocksVoid(rootTaskState, () -> {
                locked.countDown();
                awaitRelease(release);
            }));
            assertTrue(locked.await(BOUND_SECONDS, TimeUnit.SECONDS), "the first thread takes the task-state lock of post's segment");

            // the head of A fails: the tail of A is killed, and post's join record counts A dead - a record guarded by
            // the task-state lock of post's segment (decision 2.1.11)
            final Future<?> change = pool.submit(() -> changeState(f.ecId(), f.a().head(), f.a().ctx(), EnumsApi.TaskExecState.ERROR));
            assertThrows(TimeoutException.class, () -> change.get(WAITING_SECONDS, TimeUnit.SECONDS),
                    "the state change waits for the task-state lock of post's segment");
            assertEquals(aVersionBefore, taskStateVersion(f.ecId(), f.a().ctx()),
                    "the attempt without that lock rolled back: A's task-state record is not written");
            assertNotEquals(EnumsApi.TaskExecState.SKIPPED, stateIn(f.ecId(), f.a().ctx(), f.a().tail()));
            assertEquals(0, joinOf(f.ecId(), f.postId()).linesDead, "the join record is not written while the lock is held");

            release.countDown();
            change.get(BOUND_SECONDS, TimeUnit.SECONDS);
            holder.get(BOUND_SECONDS, TimeUnit.SECONDS);
        }
        finally {
            release.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(BOUND_SECONDS, TimeUnit.SECONDS), "the threads of the test end");
        }

        assertEquals(EnumsApi.TaskExecState.ERROR, stateIn(f.ecId(), f.a().ctx(), f.a().head()));
        assertEquals(EnumsApi.TaskExecState.SKIPPED, stateIn(f.ecId(), f.a().ctx(), f.a().tail()), "the rest of A is killed");
        final ExecContextJoin post = joinOf(f.ecId(), f.postId());
        assertEquals(1, post.linesDead, "post's join counts A dead");
        assertEquals(0, post.linesFinished);
        invariants.assertAll(f.ecId());
    }

    @Test
    public void test_stateChangesAndOutputRegistrationsOfAAndB_atOnce_allPersist() throws Exception {
        final Fixture f = twoLines();
        final List<LiveLine> lines = List.of(f.a(), f.b());
        final Map<Long, Long> outputOfTask = new LinkedHashMap<>();
        final Map<Long, LiveLine> lineOfTask = new LinkedHashMap<>();
        long nextOutputId = 900_301L;
        for (LiveLine line : lines) {
            for (Long taskId : List.of(line.head(), line.tail())) {
                registerCreatedTask(f.ecId(), line, taskId, nextOutputId);
                outputOfTask.put(taskId, nextOutputId);
                lineOfTask.put(taskId, line);
                nextOutputId++;
            }
        }

        final CountDownLatch start = new CountDownLatch(1);
        final Queue<Throwable> failures = new ConcurrentLinkedQueue<>();
        final List<Runnable> writers = new ArrayList<>();
        // per line one thread: its head OK, then its tail OK - the tail raises post's join record in the root segment
        for (LiveLine line : lines) {
            writers.add(() -> {
                changeState(f.ecId(), line.head(), line.ctx(), EnumsApi.TaskExecState.OK);
                changeState(f.ecId(), line.tail(), line.ctx(), EnumsApi.TaskExecState.OK);
            });
        }
        // per Task one thread: its output uploaded
        outputOfTask.forEach((taskId, outputId) -> writers.add(() -> registerOutput(f.ecId(), taskId, outputId)));

        final ExecutorService pool = Executors.newFixedThreadPool(writers.size());
        try {
            final List<Future<?>> futures = new ArrayList<>();
            for (Runnable writer : writers) {
                futures.add(pool.submit(() -> {
                    try {
                        assertTrue(start.await(BOUND_SECONDS, TimeUnit.SECONDS));
                        writer.run();
                    }
                    catch (Throwable th) {
                        failures.add(th);
                    }
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(BOUND_SECONDS * 3, TimeUnit.SECONDS);
            }
        }
        finally {
            start.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(BOUND_SECONDS, TimeUnit.SECONDS), "the threads of the test end");
        }

        assertEquals(List.of(), failures.stream().map(Throwable::toString).toList(),
                "no writer failed - no " + ObjectOptimisticLockingFailureException.class.getSimpleName());
        outputOfTask.forEach((taskId, outputId) -> {
            final LiveLine line = lineOfTask.get(taskId);
            assertEquals(EnumsApi.TaskExecState.OK, stateIn(f.ecId(), line.ctx(), taskId), "the state of Task #" + taskId);
            assertTrue(outputInited(f.ecId(), line.ctx(), taskId, outputId), "the output of Task #" + taskId + " is inited");
        });
        final ExecContextJoin post = joinOf(f.ecId(), f.postId());
        assertEquals(2, post.linesFinished, "post's join counts both lines finished");
        assertEquals(0, post.linesDead);
        invariants.assertAll(f.ecId());
    }
}
