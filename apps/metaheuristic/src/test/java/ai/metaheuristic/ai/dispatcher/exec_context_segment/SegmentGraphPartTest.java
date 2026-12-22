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
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentGraph;
import ai.metaheuristic.ai.dispatcher.data.TaskData;
import ai.metaheuristic.ai.dispatcher.event.events.VariableUploadedEvent;
import ai.metaheuristic.ai.dispatcher.exec_context_graph.ExecContextGraftService;
import ai.metaheuristic.ai.dispatcher.exec_context_graph.ExecContextGraftTxService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentGraphRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskResetService;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeInitService;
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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 4 of 076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN: a segment's lines live in its graph record
 * ({@code MH_EXEC_CONTEXT_SEGMENT_GRAPH}), and so does its {@code STRUCTURE_HASH} (decision 2.3.2).
 *
 * <p>A Task exec-state change, a recovery reset and an output variable registration leave every graph record's
 * {@code VERSION} and {@code STRUCTURE_HASH} unchanged. A graft writes a graph record - the one of its line, holding the
 * Tasks it added and their {@code STRUCTURE_HASH} - and no other; a reset that removes lines takes their graph records,
 * and their hashes, out of the ExecContext. Either one changes the ExecContext's structure root.
 *
 * <p>An out-of-band line's segment is created inside {@code createGroupTasksTx} ({@code allocateOutOfBand} only takes
 * its id), so a graft is seen as the graph records of the ExecContext before and after it.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class SegmentGraphPartTest extends PreparingSourceCode {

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
    @Autowired private TaskResetService taskResetService;
    @Autowired private ExecContextSegmentRepository segmentRepository;
    @Autowired private ExecContextSegmentGraphRepository graphRepository;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://segment-baseline-s1", EnumsApi.SourceCodeLang.mhsc, SegmentFixtureShapes.S1.mhsc());
    }

    private PreparingData.PreparingSourceCodeData s1() {
        return preparingSourceCodeInitService.beforePreparingSourceCode(SegmentFixtureShapes.S1.mhsc(), EnumsApi.SourceCodeLang.mhsc);
    }

    /** A produced, started, not run S1 ExecContext. */
    private ExecContextImpl producedS1() {
        final ExecContextImpl ec = support.createAndStart(s1(), SegmentFixtureShapes.S1.items());
        setExecContextForTest(ec);
        return ec;
    }

    private Long taskId(Long ecId, String processCode, String ctx) {
        return support.rows(ecId).stream().filter(r -> r.processCode().equals(processCode) && r.ctx().equals(ctx))
                .findFirst().orElseThrow(() -> new AssertionError("no Task " + processCode + "@" + ctx)).id();
    }

    /**
     * Waits until the ExecContext's segments and their part records stop moving: creation leaves asynchronous work (the
     * queued variable-state flush of the created Tasks), which must not land between a 'before' and an 'after' read.
     */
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

    /** {@code VERSION:STRUCTURE_HASH} of the graph record of segment {@code segmentId}. */
    private String graphOf(Long segmentId) {
        final ExecContextSegmentGraph g = partTxService.parts(segmentId).graph();
        return g.version + ":" + g.structureHash;
    }

    /** {@code VERSION:STRUCTURE_HASH} of every graph record of the ExecContext, by the segment's line ctx. */
    private Map<String, String> graphRecords(Long ecId) {
        final Map<String, String> m = new TreeMap<>();
        for (Long id : segmentRepository.findIdsByExecContextId(ecId)) {
            final ExecContextSegment s = segmentRepository.findById(id).orElseThrow();
            m.put(s.lineCtxId, graphOf(id));
        }
        return m;
    }

    private static ExecContextApiData.VariableInfo info(long id, String name) {
        final ExecContextApiData.VariableInfo vi = new ExecContextApiData.VariableInfo();
        vi.id = id;
        vi.name = name;
        vi.context = EnumsApi.VariableContext.local;
        vi.inited = false;
        vi.nullified = false;
        return vi;
    }

    @Test
    public void test_graftWritesItsGraphRecord_stateChangeRecoveryResetAndOutputRegistrationLeaveEveryGraphRecordUnchanged() {
        final ExecContextImpl ec = producedS1();
        final Long splitterId = taskId(ec.id, "splitter", "1");
        quiesce(ec.id);
        final Map<String, String> beforeGraft = graphRecords(ec.id);
        final String rootBeforeGraft = segmentReadService.recomputedStructureHashes(ec.id).recomputedRoot();

        // a graft: a live line under the splitter, registered with its derived join
        final ExecContextGraftService.GraftSetup gs = execContextGraftService.graftSetup(ec.id, splitterId, new ExecContextGraftService.GroupRef("line"));
        final ExecContextSegmentLineCtxService.AllocatedLine line = lineCtxService.allocateOutOfBand(ec.id, gs.lineBaseCtxId());
        final List<Long> created = new ArrayList<>();
        // 076 Phase 7: each transaction of the test under the segment locks (locked)
        locked(ec.id, () -> graftTxService.createGroupTasksTx(gs.sec(), gs.ecd(), splitterId, line.lineCtxId(), gs.rootProcessCode(), List.of(),
                new ArrayList<>(), created, ExecContextSegmentTxService.SegmentStart.own(line.segmentId()), true));
        assertEquals(2, created.size(), "FIXTURE: the line is lineHead -> lineTail");
        final Long headId = created.get(0);
        final Long tailId = created.get(1);
        final Map<String, String> afterGraft = graphRecords(ec.id);
        assertEquals(beforeGraft, afterGraft.entrySet().stream().filter(e -> beforeGraft.containsKey(e.getKey()))
                        .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, TreeMap::new)),
                "GRAFT: no graph record that existed before the graft is written");
        assertEquals(Set.of(line.lineCtxId()), new TreeSet<>(afterGraft.keySet()).stream().filter(ctx -> !beforeGraft.containsKey(ctx))
                .collect(java.util.stream.Collectors.toSet()), "GRAFT: the line's segment is the one new graph record");
        final ExecContextSegmentGraph grafted = partTxService.parts(line.segmentId()).graph();
        assertEquals(List.of(headId, tailId), grafted.getExecContextSegmentGraphParams().lines.stream()
                        .filter(l -> line.lineCtxId().equals(l.ctx)).findFirst()
                        .orElseThrow(() -> new AssertionError("GRAFT: no line " + line.lineCtxId() + " in its graph record"))
                        .tasks.stream().map(v -> v.taskId).toList(),
                "GRAFT: the line's Tasks are in its graph record, in chain order");
        final ExecContextSegmentReadService.StructureHashes hashesAfterGraft = segmentReadService.recomputedStructureHashes(ec.id);
        assertEquals(List.of(), hashesAfterGraft.divergent(), "GRAFT: every stored STRUCTURE_HASH is the hash of its segment's lines");
        assertNotEquals(rootBeforeGraft, hashesAfterGraft.recomputedRoot(), "GRAFT: the ExecContext's structure changed");

        quiesce(ec.id);
        final Map<String, String> before = graphRecords(ec.id);

        // a Task exec-state change
        locked(ec.id, () -> segmentStateTxService.updateTaskExecStates(ec.id,
                List.of(new TaskData.TaskWithStateAndTaskContextId(headId, EnumsApi.TaskExecState.OK, line.lineCtxId()))));
        assertEquals(before, graphRecords(ec.id), "STATE CHANGE: no graph record is written");

        // a recovery reset: the Task failed with recovery, then goes back to NONE with its tries recorded
        locked(ec.id, () -> segmentStateTxService.updateTaskExecStates(ec.id,
                List.of(new TaskData.TaskWithStateAndTaskContextId(tailId, EnumsApi.TaskExecState.ERROR_WITH_RECOVERY, line.lineCtxId()))));
        locked(ec.id, () -> segmentStateTxService.resetForRecovery(ec.id, tailId, EnumsApi.TaskExecState.NONE, 1));
        assertEquals(before, graphRecords(ec.id), "RECOVERY RESET: no graph record is written");

        // an output variable registration: the created Task's entry, then its output uploaded
        final long outputId = 900_002L;
        final ExecContextApiData.VariableState entry = new ExecContextApiData.VariableState();
        entry.taskId = headId;
        entry.execContextId = ec.id;
        entry.taskContextId = line.lineCtxId();
        entry.process = "lineHead";
        entry.inputs = new ArrayList<>();
        entry.outputs = new ArrayList<>(List.of(info(outputId, "out")));
        locked(ec.id, () -> segmentVariableStateTxService.registerCreatedTasks(ec.id, List.of(entry)));
        locked(ec.id, () -> segmentVariableStateTxService.registerVariableStates(ec.id, List.of(new VariableUploadedEvent(ec.id, headId, outputId, true))));
        assertEquals(before, graphRecords(ec.id), "OUTPUT REGISTRATION: no graph record is written");

        invariants.assertAll(ec.id);
    }

    @Test
    public void test_resetRemovingLines_takesTheirGraphRecordsAndHashesOutOfTheExecContext() {
        final PreparingData.PreparingSourceCodeData data = s1();
        final ExecContextBaselineSupport.StepRun run = support.runStepByStep(() -> {
            final ExecContextImpl ec = support.createAndStart(data, "L1\nL2\nL3");
            setExecContextForTest(ec);
            return ec.id;
        }, 80);
        final Long ecId = run.execContextId();
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(ecId), "FIXTURE: S1 must reach FINISHED");
        final Map<String, String> before = graphRecords(ecId);
        assertEquals(4, before.size(), "FIXTURE: the root segment and one segment per grafted line");
        final ExecContextSegmentReadService.StructureHashes hashesBefore = segmentReadService.recomputedStructureHashes(ecId);
        assertEquals(List.of(), hashesBefore.divergent(), "FIXTURE: every stored STRUCTURE_HASH is the hash of its segment's lines");

        // a reset above the splitter removes the splitter's grafted lines (TaskResetTxService removes the lines of a
        // dynamic-subprocess DESCENDANT of the reset Task)
        taskResetService.resetTaskAndExecContext(ecId, taskId(ecId, "prepare", "1"));

        final Map<String, String> after = graphRecords(ecId);
        assertEquals(Set.of("1"), after.keySet(), "RESET: only the root segment is left");
        assertEquals(1L, graphRepository.countByExecContextId(ecId), "RESET: the graph records of the removed lines are deleted");
        final ExecContextSegmentReadService.StructureHashes hashesAfter = segmentReadService.recomputedStructureHashes(ecId);
        assertEquals(List.of("1"), hashesAfter.stored().stream().map(SegmentStructureHash.SegmentHash::lineCtxId).toList(),
                "RESET: the removed lines' STRUCTURE_HASHes are out of the ExecContext");
        assertNotEquals(hashesBefore.recomputedRoot(), hashesAfter.recomputedRoot(), "RESET: the ExecContext's structure changed");
        assertEquals(List.of(), hashesAfter.divergent(), "RESET: every stored STRUCTURE_HASH is the hash of its segment's lines");

        // not assertAll: the Tasks of the removed lines stay in MH_TASK, dynamically deleted, so 'every Task in a segment'
        // does not hold after a reset that removes lines (as on the code before 076)
        final List<ExecContextSegment> left = new ArrayList<>();
        segmentRepository.findAllById(segmentRepository.findIdsByExecContextId(ecId)).forEach(left::add);
        invariants.assertPartRecords(ecId, left);
    }

    /**
     * 076 Phase 7: one transaction under every part record of the ExecContext's segments, as they are before it - the
     * lock set a writer takes (SegmentLocks); the test is single-threaded, so the widest set costs nothing.
     */
    private void locked(Long ecId, Runnable tx) {
        SegmentLocks.withLocksVoid(segmentReadService.partRecordIdsOfExecContext(ecId, SegmentLocks.PARTS_ALL), tx);
    }
}
