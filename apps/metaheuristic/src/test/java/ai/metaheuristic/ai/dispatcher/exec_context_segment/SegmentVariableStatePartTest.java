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
import ai.metaheuristic.ai.dispatcher.event.events.InputVariablesInitedEvent;
import ai.metaheuristic.ai.dispatcher.event.events.VariableUploadedEvent;
import ai.metaheuristic.ai.dispatcher.exec_context_graph.ExecContextGraftService;
import ai.metaheuristic.ai.dispatcher.exec_context_graph.ExecContextGraftTxService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeInitService;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import org.jspecify.annotations.Nullable;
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
 * Phase 6 of 076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN: a segment's variable-state entries live in its variable-state record
 * ({@code MH_EXEC_CONTEXT_SEGMENT_VARIABLE_STATE}).
 *
 * <p>A created Task's entry, an output registration and an input initialization write only variable-state records: the
 * graph and task-state records of every segment keep their {@code VERSION}. {@code variableStates(ecId)} is the list
 * built from the same Tasks before the phase ({@link #VARIABLE_STATES_BEFORE_THE_PHASE}, taken on the code of Phase 3).
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class SegmentVariableStatePartTest extends PreparingSourceCode {

    private static final int GRAPH = 0;
    private static final int TASK_STATE = 1;
    private static final int VARIABLE_STATE = 2;

    /** {@link #variableStatesText} of a run of S1 over three items - taken on the code of Phase 3, from the segment params. */
    private static final String VARIABLE_STATES_BEFORE_THE_PHASE = """
            branchA@1,3#0 process=branchA ctx=1,3#0 in=null out=null
            branchB@1,4#1 process=branchB ctx=1,4#1 in=null out=null
            fanout@1 process=fanout ctx=1 in=null out=null
            lineHead@1,2#1 process=lineHead ctx=1,2#1 in=null out=null
            lineHead@1,2#2 process=lineHead ctx=1,2#2 in=null out=null
            lineHead@1,2#3 process=lineHead ctx=1,2#3 in=null out=null
            lineTail@1,2#1 process=lineTail ctx=1,2#1 in=null out=null
            lineTail@1,2#2 process=lineTail ctx=1,2#2 in=null out=null
            lineTail@1,2#3 process=lineTail ctx=1,2#3 in=null out=null
            mh.finish@1 process=mh.finish ctx=1 in=null out=null
            post@1 process=post ctx=1 in=null out=null
            prepare@1 process=prepare ctx=1 in=null out=null
            splitter@1 process=splitter ctx=1 in=[items:local:inited=true:nullified=false] out=null""";

    @Autowired private PreparingSourceCodeInitService preparingSourceCodeInitService;
    @Autowired private ExecContextBaselineSupport support;
    @Autowired private SegmentInvariantAsserts invariants;
    @Autowired private ExecContextSegmentPartTxService partTxService;
    @Autowired private ExecContextSegmentReadService segmentReadService;
    @Autowired private ExecContextGraftService execContextGraftService;
    @Autowired private ExecContextGraftTxService graftTxService;
    @Autowired private ExecContextSegmentLineCtxService lineCtxService;
    @Autowired private ExecContextSegmentVariableStateTxService segmentVariableStateTxService;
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

    private void assertOnlyVariableStateWritten(String phase, Map<String, List<Integer>> before, Map<String, List<Integer>> after, Set<String> expected) {
        assertEquals(expected, moved(before, after, VARIABLE_STATE), phase + ": the variable-state records written");
        assertEquals(Set.of(), moved(before, after, GRAPH), phase + ": no graph record is written");
        assertEquals(Set.of(), moved(before, after, TASK_STATE), phase + ": no task-state record is written");
    }

    private ExecContextApiData.VariableState entryOf(Long ecId, LiveLine line) {
        final ExecContextSegment s = Objects.requireNonNull(segmentRepository.findByExecContextIdAndLineCtxId(ecId, line.ctx()), "segment of " + line.ctx());
        return partTxService.parts(s.id).variableState().getExecContextSegmentVariableStateParams().variableStates.stream()
                .filter(v -> line.head().equals(v.taskId)).findFirst()
                .orElseThrow(() -> new AssertionError("no variable-state entry of Task #" + line.head() + " in the record of " + line.ctx()));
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
    public void test_createdTasksEntry_outputRegistration_inputInitialization_writeOnlyVariableStateRecords() {
        final ExecContextImpl ec = producedS1();
        final LiveLine line = liveLine(ec.id, taskId(ec.id, "splitter", "1"));
        final long inputId = 900_001L;
        final long outputId = 900_002L;
        quiesce(ec.id);

        // a created Task's entry
        final ExecContextApiData.VariableState entry = new ExecContextApiData.VariableState();
        entry.taskId = line.head();
        entry.execContextId = ec.id;
        entry.taskContextId = line.ctx();
        entry.process = "lineHead";
        entry.inputs = new ArrayList<>(List.of(info(inputId, "in")));
        entry.outputs = new ArrayList<>(List.of(info(outputId, "out")));
        Map<String, List<Integer>> before = partVersions(ec.id);
        locked(ec.id, () -> segmentVariableStateTxService.registerCreatedTasks(ec.id, List.of(entry)));
        Map<String, List<Integer>> after = partVersions(ec.id);
        assertOnlyVariableStateWritten("CREATED TASK", before, after, Set.of(line.ctx()));
        assertEquals(List.of(outputId), entryOf(ec.id, line).outputs.stream().map(v -> v.id).toList());

        // an output registration: the Task's output uploaded
        before = after;
        locked(ec.id, () -> segmentVariableStateTxService.registerVariableStates(ec.id, List.of(new VariableUploadedEvent(ec.id, line.head(), outputId, true))));
        after = partVersions(ec.id);
        assertOnlyVariableStateWritten("OUTPUT REGISTRATION", before, after, Set.of(line.ctx()));
        assertTrue(entryOf(ec.id, line).outputs.getFirst().inited, "the output is inited");

        // an input initialization
        before = after;
        locked(ec.id, () -> segmentVariableStateTxService.updateInputVariableStates(ec.id,
                List.of(new InputVariablesInitedEvent(ec.id, line.head(), List.of(new InputVariablesInitedEvent.InputVariableState(inputId, false))))));
        after = partVersions(ec.id);
        assertOnlyVariableStateWritten("INPUT INITIALIZATION", before, after, Set.of(line.ctx()));
        assertTrue(entryOf(ec.id, line).inputs.getFirst().inited, "the input is inited");

        invariants.assertAll(ec.id);
    }

    private static String infos(@Nullable List<ExecContextApiData.VariableInfo> infos) {
        if (infos == null) {
            return "null";
        }
        return infos.stream().map(vi -> vi.name + ":" + vi.context + ":inited=" + vi.inited + ":nullified=" + vi.nullified)
                .collect(Collectors.joining(", ", "[", "]"));
    }

    /**
     * {@code variableStates(ecId)} as text, independent of ids: one entry per line as {@code processCode@ctx}, its process,
     * ctx, inputs and outputs (name, context, flags), sorted.
     */
    private String variableStatesText(Long ecId) {
        final Map<Long, String> key = new HashMap<>();
        support.rows(ecId).forEach(r -> key.put(r.id(), r.key()));
        return segmentReadService.variableStates(ecId).stream()
                .map(e -> key.getOrDefault(e.taskId, "?" + e.taskId) + " process=" + e.process + " ctx=" + e.taskContextId
                        + " in=" + infos(e.inputs) + " out=" + infos(e.outputs))
                .sorted()
                .collect(Collectors.joining("\n"));
    }

    @Test
    public void test_variableStates_ofARun_isTheListBuiltBeforeThePhase() {
        final PreparingData.PreparingSourceCodeData data = s1();
        final ExecContextBaselineSupport.StepRun run = support.runStepByStep(() -> {
            final ExecContextImpl ec = support.createAndStart(data, "L1\nL2\nL3");
            setExecContextForTest(ec);
            return ec.id;
        }, 80);
        final Long ecId = run.execContextId();
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(ecId), "FIXTURE: S1 must reach FINISHED");

        assertEquals(VARIABLE_STATES_BEFORE_THE_PHASE, variableStatesText(ecId));

        invariants.assertAll(ecId);
    }

    /**
     * 076 Phase 7: one transaction under every part record of the ExecContext's segments, as they are before it - the
     * lock set a writer takes (SegmentLocks); the test is single-threaded, so the widest set costs nothing.
     */
    private void locked(Long ecId, Runnable tx) {
        SegmentLocks.withLocksVoid(segmentReadService.partRecordIdsOfExecContext(ecId, SegmentLocks.PARTS_ALL), tx);
    }
}
