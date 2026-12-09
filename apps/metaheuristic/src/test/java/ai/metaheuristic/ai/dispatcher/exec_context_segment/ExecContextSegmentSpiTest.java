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
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegment;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context_graph.ExecContextGraftService;
import ai.metaheuristic.ai.dispatcher.exec_context_graph.ExecContextGraftTxService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentGraphRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskResetTxService;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeInitService;
import ai.metaheuristic.ai.spi.ExecContextSegmentSpi;
import ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 8 of 076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN: {@link ExecContextSegmentSpi#writeTasks} - the one entry point through
 * which a plugin writes into an existing ExecContext. The plugin names Tasks and parts; MH resolves the part records,
 * takes their locks in its order, runs the action - one transaction - and runs it again with the larger set when an MH
 * write inside it reaches a record outside the set.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecContextSegmentSpiTest extends PreparingSourceCode {

    /** How long another thread may take to get the records once writeTasks returned. */
    private static final long BOUND_SECONDS = 10;
    private static final String ROOT_CTX = "1";

    @Autowired private ExecContextSegmentSpi spi;
    @Autowired private PreparingSourceCodeInitService preparingSourceCodeInitService;
    @Autowired private ExecContextBaselineSupport support;
    @Autowired private SegmentInvariantAsserts invariants;
    @Autowired private ExecContextSegmentPartTxService partTxService;
    @Autowired private ExecContextSegmentReadService segmentReadService;
    @Autowired private ExecContextGraftService execContextGraftService;
    @Autowired private ExecContextGraftTxService graftTxService;
    @Autowired private ExecContextSegmentLineCtxService lineCtxService;
    @Autowired private ExecContextSegmentVariableStateTxService segmentVariableStateTxService;
    @Autowired private TaskResetTxService taskResetTxService;
    @Autowired private ExecContextSegmentRepository segmentRepository;
    @Autowired private ExecContextSegmentGraphRepository graphRepository;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://segment-baseline-s1", EnumsApi.SourceCodeLang.mhsc, SegmentFixtureShapes.S1.mhsc());
    }

    private PreparingData.PreparingSourceCodeData s1() {
        return preparingSourceCodeInitService.beforePreparingSourceCode(SegmentFixtureShapes.S1.mhsc(), EnumsApi.SourceCodeLang.mhsc);
    }

    private Long taskId(Long ecId, String processCode, String ctx) {
        return support.rows(ecId).stream().filter(r -> r.processCode().equals(processCode) && r.ctx().equals(ctx))
                .findFirst().orElseThrow(() -> new AssertionError("no Task " + processCode + "@" + ctx)).id();
    }

    /** A live line of group {@code line} under the splitter, registered with its derived join. */
    private record LiveLine(String ctx, Long head, Long tail) {}

    private LiveLine liveLine(Long ecId, Long splitterId) {
        final ExecContextGraftService.GraftSetup gs = execContextGraftService.graftSetup(ecId, splitterId, new ExecContextGraftService.GroupRef("line"));
        final ExecContextSegmentLineCtxService.AllocatedLine line = lineCtxService.allocateOutOfBand(ecId, gs.lineBaseCtxId());
        final List<Long> created = new ArrayList<>();
        // the fixture's transaction under every part record of the ExecContext
        SegmentLocks.withLocksVoid(segmentReadService.partRecordIdsOfExecContext(ecId, SegmentLocks.PARTS_ALL),
                () -> graftTxService.createGroupTasksTx(gs.sec(), gs.ecd(), splitterId, line.lineCtxId(), gs.rootProcessCode(), List.of(),
                        new ArrayList<>(), created, ExecContextSegmentTxService.SegmentStart.own(line.segmentId()), true));
        assertEquals(2, created.size(), "FIXTURE: the line is lineHead -> lineTail");
        return new LiveLine(line.lineCtxId(), created.get(0), created.get(1));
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

    /**
     * No lock of {@code records} is held after writeTasks returned: not by this thread, and another thread takes them all
     * within the bound.
     */
    private static void assertNoLockHeld(Map<Part, Set<Long>> records) throws Exception {
        SegmentLocks.lockOrder(records).forEach(r -> assertFalse(SegmentLocks.isWriteLockedByCurrentThread(r.part(), r.id()),
                "the lock of " + r + " is released"));
        final ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            pool.submit(() -> SegmentLocks.withLocksVoid(records, () -> {})).get(BOUND_SECONDS, TimeUnit.SECONDS);
        }
        finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void test_aVariableStateEntryOfATaskOfA_underTheVariableStatePart_commits() throws Exception {
        final ExecContextImpl ec = support.createAndStart(s1(), SegmentFixtureShapes.S1.items());
        setExecContextForTest(ec);
        final LiveLine a = liveLine(ec.id, taskId(ec.id, "splitter", ROOT_CTX));
        quiesce(ec.id);
        final long outputId = 900_401L;

        final ExecContextApiData.VariableState entry = new ExecContextApiData.VariableState();
        entry.taskId = a.head();
        entry.execContextId = ec.id;
        entry.taskContextId = a.ctx();
        entry.process = "lineHead";
        entry.inputs = new ArrayList<>();
        final ExecContextApiData.VariableInfo vi = new ExecContextApiData.VariableInfo();
        vi.id = outputId;
        vi.name = "out";
        vi.context = EnumsApi.VariableContext.local;
        entry.outputs = new ArrayList<>(List.of(vi));

        final AtomicInteger attempts = new AtomicInteger();
        final String result = spi.writeTasks(ec.id, List.of(a.head()), EnumSet.of(Part.VARIABLE_STATE), () -> {
            attempts.incrementAndGet();
            segmentVariableStateTxService.registerCreatedTasks(ec.id, List.of(entry));
            return "written";
        });

        assertEquals("written", result, "writeTasks returns the action's result");
        assertEquals(1, attempts.get(), "the variable-state record of A is all the write needs - no retry");
        final ExecContextSegment segA = Objects.requireNonNull(segmentRepository.findByExecContextIdAndLineCtxId(ec.id, a.ctx()));
        assertEquals(List.of(outputId), partTxService.parts(segA.id).variableState().getExecContextSegmentVariableStateParams().variableStates.stream()
                .filter(e -> a.head().equals(e.taskId)).findFirst().orElseThrow(() -> new AssertionError("no entry of Task #" + a.head()))
                .outputs.stream().map(o -> o.id).toList(), "the entry is committed into A's variable-state record");
        assertNoLockHeld(segmentReadService.partRecordIdsOfTasks(ec.id, List.of(a.head()), EnumSet.of(Part.VARIABLE_STATE)));
        invariants.assertAll(ec.id);
    }

    @Test
    public void test_aResetReachingOtherSegments_runsAgainWithTheLargerSet_andCommitsOnce() throws Exception {
        final PreparingData.PreparingSourceCodeData data = s1();
        final ExecContextBaselineSupport.StepRun run = support.runStepByStep(() -> {
            final ExecContextImpl ec = support.createAndStart(data, "L1\nL2\nL3");
            setExecContextForTest(ec);
            return ec.id;
        }, 80);
        final Long ecId = run.execContextId();
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(ecId), "FIXTURE: S1 must reach FINISHED");
        assertEquals(4, segmentRepository.findIdsByExecContextId(ecId).size(), "FIXTURE: the root segment and one segment per grafted line");
        final Long prepare = taskId(ecId, "prepare", ROOT_CTX);
        final Map<Part, Set<Long>> asked = segmentReadService.partRecordIdsOfTasks(ecId, List.of(prepare), EnumSet.of(Part.TASK_STATE));

        // the reset of a Task of the root segment, under its task-state record only: it removes the splitter's lines -
        // their segments' records and the root's graph record are outside the set
        final AtomicInteger attempts = new AtomicInteger();
        ExecContextSyncService.getWithSyncVoid(ecId, () -> spi.writeTasks(ecId, List.of(prepare), EnumSet.of(Part.TASK_STATE), () -> {
            attempts.incrementAndGet();
            taskResetTxService.resetTaskAndExecContextTx(ecId, prepare);
            return null;
        }));

        assertTrue(attempts.get() >= 2, "the action ran again with the larger set, attempts: " + attempts.get());
        assertEquals(List.of(ROOT_CTX), segmentRepository.findIdsByExecContextId(ecId).stream()
                .map(id -> segmentRepository.findById(id).orElseThrow().lineCtxId).toList(), "the reset committed: only the root segment is left");
        assertEquals(1L, graphRepository.countByExecContextId(ecId), "the removed lines' graph records are deleted");
        assertEquals(EnumsApi.ExecContextState.STARTED, support.state(ecId), "the reset committed once: the ExecContext runs again");
        assertNoLockHeld(asked);
    }

    @Test
    public void test_anActionsOwnException_isNotRetried_andReachesTheCaller() throws Exception {
        final ExecContextImpl ec = support.createAndStart(s1(), SegmentFixtureShapes.S1.items());
        setExecContextForTest(ec);
        final Long splitter = taskId(ec.id, "splitter", ROOT_CTX);
        final Map<Part, Set<Long>> records = segmentReadService.partRecordIdsOfTasks(ec.id, List.of(splitter), EnumSet.allOf(Part.class));
        assertEquals(3, SegmentLocks.lockOrder(records).size(), "FIXTURE: the three part records of the root segment");

        final AtomicInteger attempts = new AtomicInteger();
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> spi.writeTasks(ec.id, List.of(splitter), EnumSet.allOf(Part.class), () -> {
                    attempts.incrementAndGet();
                    records.forEach((part, ids) -> ids.forEach(id -> assertTrue(SegmentLocks.isWriteLockedByCurrentThread(part, id),
                            "the action runs under the lock of " + part + " #" + id)));
                    throw new IllegalArgumentException("the plugin's own failure");
                }));

        assertEquals("the plugin's own failure", e.getMessage());
        assertEquals(1, attempts.get(), "an exception of the action itself is not retried");
        assertNoLockHeld(records);
    }
}
