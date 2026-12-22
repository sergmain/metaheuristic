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
import ai.metaheuristic.ai.dispatcher.data.TaskData;
import ai.metaheuristic.ai.dispatcher.exec_context_graph.ExecContextGraftService;
import ai.metaheuristic.ai.dispatcher.exec_context_graph.ExecContextGraftTxService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskResetService;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeInitService;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentTaskStateParams;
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
import java.util.stream.Collectors;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 5 of 076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN: a segment's Task states, and its lines' registrations (decision 2.3.3),
 * live in its task-state record ({@code MH_EXEC_CONTEXT_SEGMENT_TASK_STATE}).
 *
 * <p>An exec-state change, a revival and a SKIPPED closure across segments write only task-state records: the graph and
 * variable-state records of every segment keep their {@code VERSION}. The {@code snapshot} of an ExecContext - its lines
 * and states - is the one built from the same Tasks before the phase ({@link #SNAPSHOT_BEFORE_THE_PHASE}, taken on the
 * code of Phase 3).
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class SegmentTaskStatePartTest extends PreparingSourceCode {

    private static final int GRAPH = 0;
    private static final int TASK_STATE = 1;
    private static final int VARIABLE_STATE = 2;

    /**
     * {@link #snapshotText} of a run of S1 over three items, then of the same ExecContext after the reset of its first
     * {@code lineTail} - taken on the code of Phase 3, where {@code snapshot} read the segment params.
     */
    private static final String SNAPSHOT_BEFORE_THE_PHASE = """
            line 1 fork=- [prepare@1, fanout@1, splitter@1, post@1#terminal, mh.finish@1]
            line 1,2#1 fork=splitter@1 [lineHead@1,2#1, lineTail@1,2#1]
            line 1,2#2 fork=splitter@1 [lineHead@1,2#2, lineTail@1,2#2]
            line 1,2#3 fork=splitter@1 [lineHead@1,2#3, lineTail@1,2#3]
            line 1,3#0 fork=fanout@1 [branchA@1,3#0]
            line 1,4#1 fork=fanout@1 [branchB@1,4#1]
            state branchA@1,3#0=OK
            state branchB@1,4#1=OK
            state fanout@1=OK
            state lineHead@1,2#1=OK
            state lineHead@1,2#2=OK
            state lineHead@1,2#3=OK
            state lineTail@1,2#1=OK
            state lineTail@1,2#2=OK
            state lineTail@1,2#3=OK
            state mh.finish@1=OK
            state post@1=OK
            state prepare@1=OK
            state splitter@1=OK
            == after the reset of lineTail@1,2#1
            line 1 fork=- [prepare@1, fanout@1, splitter@1, post@1#terminal, mh.finish@1]
            line 1,2#1 fork=splitter@1 [lineHead@1,2#1, lineTail@1,2#1]
            line 1,2#2 fork=splitter@1 [lineHead@1,2#2, lineTail@1,2#2]
            line 1,2#3 fork=splitter@1 [lineHead@1,2#3, lineTail@1,2#3]
            line 1,3#0 fork=fanout@1 [branchA@1,3#0]
            line 1,4#1 fork=fanout@1 [branchB@1,4#1]
            state branchA@1,3#0=OK
            state branchB@1,4#1=OK
            state fanout@1=OK
            state lineHead@1,2#1=OK
            state lineHead@1,2#2=OK
            state lineHead@1,2#3=OK
            state lineTail@1,2#1=INIT
            state lineTail@1,2#2=OK
            state lineTail@1,2#3=OK
            state mh.finish@1=NONE
            state post@1=NONE
            state prepare@1=OK
            state splitter@1=OK""";

    @Autowired private PreparingSourceCodeInitService preparingSourceCodeInitService;
    @Autowired private ExecContextBaselineSupport support;
    @Autowired private SegmentInvariantAsserts invariants;
    @Autowired private ExecContextSegmentPartTxService partTxService;
    @Autowired private ExecContextSegmentReadService segmentReadService;
    @Autowired private ExecContextGraftService execContextGraftService;
    @Autowired private ExecContextGraftTxService graftTxService;
    @Autowired private ExecContextSegmentLineCtxService lineCtxService;
    @Autowired private ExecContextSegmentStateTxService segmentStateTxService;
    @Autowired private TaskResetService taskResetService;
    @Autowired private ExecContextSegmentRepository segmentRepository;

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

    /** A live line of group {@code line} under the splitter, registered with its derived join. */
    private record LiveLine(String ctx, Long head, Long tail) {}

    private LiveLine liveLine(Long ecId, Long splitterId) {
        final ExecContextGraftService.GraftSetup gs = execContextGraftService.graftSetup(ecId, splitterId, new ExecContextGraftService.GroupRef("line"));
        final ExecContextSegmentLineCtxService.AllocatedLine line = lineCtxService.allocateOutOfBand(ecId, gs.lineBaseCtxId());
        final List<Long> created = new ArrayList<>();
        // 076 Phase 7: each transaction of the test under the segment locks (locked)
        locked(ecId, () -> graftTxService.createGroupTasksTx(gs.sec(), gs.ecd(), splitterId, line.lineCtxId(), gs.rootProcessCode(), List.of(),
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

    private ExecContextSegment segmentOf(Long ecId, String ctx) {
        return Objects.requireNonNull(segmentRepository.findByExecContextIdAndLineCtxId(ecId, ctx), "segment of " + ctx);
    }

    /** Per segment, by its line ctx: the VERSIONs of its graph, task-state and variable-state records. */
    private Map<String, List<Integer>> partVersions(Long ecId) {
        final Map<String, List<Integer>> m = new TreeMap<>();
        for (Long id : segmentRepository.findIdsByExecContextId(ecId)) {
            final ExecContextSegment s = segmentRepository.findById(id).orElseThrow();
            final ExecContextSegmentPartTxService.Parts p = partTxService.parts(id);
            m.put(s.lineCtxId, List.of(p.graph().version, p.taskState().version, p.variableState().version));
        }
        return m;
    }

    /** The ctxs of the segments whose part {@code part} moved its VERSION between two reads. */
    private static Set<String> moved(Map<String, List<Integer>> before, Map<String, List<Integer>> after, int part) {
        return after.keySet().stream().filter(ctx -> before.containsKey(ctx) && !Objects.equals(before.get(ctx).get(part), after.get(ctx).get(part)))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private void assertOnlyTaskStateWritten(String phase, Map<String, List<Integer>> before, Map<String, List<Integer>> after, Set<String> expected) {
        assertEquals(expected, moved(before, after, TASK_STATE), phase + ": the task-state records written");
        assertEquals(Set.of(), moved(before, after, GRAPH), phase + ": no graph record is written");
        assertEquals(Set.of(), moved(before, after, VARIABLE_STATE), phase + ": no variable-state record is written");
    }

    private ExecContextSegmentTaskStateParams taskStateOf(Long ecId, String ctx) {
        return partTxService.parts(segmentOf(ecId, ctx).id).taskState().getExecContextSegmentTaskStateParams();
    }

    private EnumsApi.TaskExecState stateIn(Long ecId, String ctx, Long taskId) {
        return taskStateOf(ecId, ctx).states.getOrDefault(taskId, EnumsApi.TaskExecState.NONE);
    }

    private void change(Long ecId, List<TaskData.TaskWithStateAndTaskContextId> changes) {
        locked(ecId, () -> segmentStateTxService.updateTaskExecStates(ecId, changes));
    }

    /**
     * 076 Phase 7: one transaction under every part record of the ExecContext's segments, as they are before it - the
     * lock set a writer takes (SegmentLocks); the test is single-threaded, so the widest set costs nothing.
     */
    private void locked(Long ecId, Runnable tx) {
        SegmentLocks.withLocksVoid(segmentReadService.partRecordIdsOfExecContext(ecId, SegmentLocks.PARTS_ALL), tx);
    }

    @Test
    public void test_stateChange_revival_skippedClosureAcrossSegments_writeOnlyTaskStateRecords() {
        final ExecContextImpl ec = producedS1();
        final Long splitterId = taskId(ec.id, "splitter", "1");
        final LiveLine live = liveLine(ec.id, splitterId);
        final ExecContextGraftService.GraftResult placed = execContextGraftService.attachGroup(ec.id, splitterId,
                new ExecContextGraftService.GroupRef("line"), List.of(), List.of(), ExecContextGraftService.Driver.PLACE_NOW, "mh.nop");
        final Long placedHead = placed.headTaskId();
        final Long placedTail = taskId(ec.id, "lineTail", placed.lineCtxId());
        quiesce(ec.id);

        // an exec-state change of the live line's head
        Map<String, List<Integer>> before = partVersions(ec.id);
        change(ec.id, List.of(new TaskData.TaskWithStateAndTaskContextId(live.head(), EnumsApi.TaskExecState.OK, live.ctx())));
        Map<String, List<Integer>> after = partVersions(ec.id);
        assertOnlyTaskStateWritten("STATE CHANGE", before, after, Set.of(live.ctx()));
        assertEquals(EnumsApi.TaskExecState.OK, stateIn(ec.id, live.ctx(), live.head()));

        // a revival of the PLACE_NOW line, born SKIPPED and never registered: its head INIT, its tail NONE
        assertFalse(taskStateOf(ec.id, placed.lineCtxId()).registeredLines.contains(placed.lineCtxId()), "FIXTURE: a PLACE_NOW line is not registered");
        before = after;
        change(ec.id, List.of(new TaskData.TaskWithStateAndTaskContextId(placedHead, EnumsApi.TaskExecState.INIT, placed.lineCtxId()),
                new TaskData.TaskWithStateAndTaskContextId(placedTail, EnumsApi.TaskExecState.NONE, placed.lineCtxId())));
        after = partVersions(ec.id);
        assertOnlyTaskStateWritten("REVIVAL", before, after, Set.of(placed.lineCtxId()));
        assertTrue(taskStateOf(ec.id, placed.lineCtxId()).registeredLines.contains(placed.lineCtxId()),
                "REVIVAL: the revived line is registered in its segment's task-state record");
        assertEquals(EnumsApi.TaskExecState.INIT, stateIn(ec.id, placed.lineCtxId(), placedHead));

        // a SKIPPED closure across two segments: the splitter dies in the root segment, and the revived line forked from
        // it dies in its own segment. The live line is not reached: its head is OK - a finished Task is left as it is - so
        // its tail keeps a live chain predecessor (SegmentStateChange.Overlay#allParentsDead)
        final EnumsApi.TaskExecState liveTailBefore = stateIn(ec.id, live.ctx(), live.tail());
        before = after;
        change(ec.id, List.of(new TaskData.TaskWithStateAndTaskContextId(splitterId, EnumsApi.TaskExecState.ERROR, "1")));
        after = partVersions(ec.id);
        assertOnlyTaskStateWritten("SKIPPED CLOSURE", before, after, Set.of("1", placed.lineCtxId()));
        assertEquals(EnumsApi.TaskExecState.ERROR, stateIn(ec.id, "1", splitterId));
        assertEquals(EnumsApi.TaskExecState.SKIPPED, stateIn(ec.id, placed.lineCtxId(), placedHead));
        assertEquals(EnumsApi.TaskExecState.SKIPPED, stateIn(ec.id, placed.lineCtxId(), placedTail));
        assertEquals(EnumsApi.TaskExecState.OK, stateIn(ec.id, live.ctx(), live.head()), "SKIPPED CLOSURE: a finished Task is left as it is");
        assertEquals(liveTailBefore, stateIn(ec.id, live.ctx(), live.tail()), "SKIPPED CLOSURE: the tail of an OK head keeps its state");

        invariants.assertAll(ec.id);
    }

    /**
     * The snapshot as text, independent of ids: every line (sorted by ctx) with its fork and its Tasks as
     * {@code processCode@ctx}, tag after '#', then every state as {@code processCode@ctx=STATE}, sorted.
     */
    private String snapshotText(Long ecId) {
        final Map<Long, String> key = new HashMap<>();
        support.rows(ecId).forEach(r -> key.put(r.id(), r.key()));
        final ExecContextSegmentReadService.Snapshot snapshot = segmentReadService.snapshot(ecId);
        final List<String> out = new ArrayList<>();
        snapshot.lines().stream().sorted(Comparator.comparing(SegmentData.Line::ctx)).forEach(l -> out.add("line " + l.ctx()
                + " fork=" + (l.forkTaskId() == null ? "-" : key.getOrDefault(l.forkTaskId(), "?" + l.forkTaskId()))
                + " " + l.tasks().stream().map(v -> key.getOrDefault(v.taskId(), "?" + v.taskId()) + (v.tag() == null ? "" : "#" + v.tag()))
                .collect(Collectors.joining(", ", "[", "]"))));
        final TreeMap<String, String> states = new TreeMap<>();
        snapshot.states().forEach((id, state) -> states.merge(key.getOrDefault(id, "?" + id), state.toString(), (a, b) -> a + "|" + b));
        states.forEach((k, state) -> out.add("state " + k + "=" + state));
        return String.join("\n", out);
    }

    @Test
    public void test_snapshot_ofARunAndOfAReset_isTheOneBuiltBeforeThePhase() {
        final PreparingData.PreparingSourceCodeData data = s1();
        final ExecContextBaselineSupport.StepRun run = support.runStepByStep(() -> {
            final ExecContextImpl ec = support.createAndStart(data, "L1\nL2\nL3");
            setExecContextForTest(ec);
            return ec.id;
        }, 80);
        final Long ecId = run.execContextId();
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(ecId), "FIXTURE: S1 must reach FINISHED");
        final String ofTheRun = snapshotText(ecId);

        final ExecContextBaselineSupport.TaskRow firstTail = support.rows(ecId).stream()
                .filter(r -> "lineTail".equals(r.processCode())).findFirst().orElseThrow();
        taskResetService.resetTaskAndExecContext(ecId, firstTail.id());
        final String ofTheReset = snapshotText(ecId);

        assertEquals(SNAPSHOT_BEFORE_THE_PHASE, ofTheRun + "\n== after the reset of " + firstTail.key() + "\n" + ofTheReset);

        invariants.assertAll(ecId);
    }
}
