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
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCloneService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTaskResettingService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextJoinRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskResetService;
import ai.metaheuristic.ai.dispatcher.variable.VariableSyncService;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeInitService;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentParams;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.commons.CommonConsts;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN Phase 12: in a copy by reference ({@link ExecContextCloneService#cloneByReference}),
 * a reference Task becomes real when MH writes it ({@link ExecContextMaterializeTxService}) - and is never written in
 * place.
 *
 * <p>Every test checks that the source ExecContext's Task, Variable, segment and join records are byte-identical before
 * and after. The reset test resets from the top-level anchor {@code entry}: every Task it re-runs reads only the copy's
 * own Variables (its ExecContext-level input {@code items} and what the re-run produces), so it needs no reader of a
 * referenced Variable - those go through the entries in Phase 13.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecContextMaterializeTest extends PreparingSourceCode {

    /** One output-producing Task and one that reads it. */
    private static final SegmentFixtureShapes.Shape OUTPUT = new SegmentFixtureShapes.Shape("materialize-output", """
            source "materialize-output-1.0" {
                variables {
                    inline mst {
                        val = "first"
                    }
                }
                produce := internal mh.string-as-variable {
                    meta mapping = "mapping: [{key: mst, name: val, output: produced}]"
                    -> produced: ext=".txt"
                    timeout 60
                }
                consume := internal mh.nop {
                    <- produced
                    timeout 60
                }
            }
            """, null);

    /**
     * A Task in a subprocess whose Function fails on demand ({@link FailOnDemandInternalFunctionForTest}) - it passes in the
     * source, fails in a copy listed in {@link FailOnDemandInternalFunctionForTest#FAIL_IN}.
     */
    static final SegmentFixtureShapes.Shape FAIL_IN_SUBPROCESS = new SegmentFixtureShapes.Shape("reset-failed-in-copy", """
            source "reset-failed-in-copy-1.0" {
                start := internal mh.nop { }
                wrapper := internal mh.nop {
                    sequential {
                        first := internal mh.test.fail-on-demand { }
                        second := internal mh.nop { }
                    }
                }
                post := internal mh.nop {
                    tag terminal
                }
            }
            """, null);

    @Autowired private PreparingSourceCodeInitService preparingSourceCodeInitService;
    @Autowired private ExecContextBaselineSupport support;
    @Autowired private ExecContextCloneService cloneService;
    @Autowired private ExecContextAnchorService anchorService;
    @Autowired private ExecContextSegmentReadService segmentReadService;
    @Autowired private ExecContextSegmentRepository segmentRepository;
    // 076 Phases 4 - 6: a segment's lines, entries and STRUCTURE_HASH are read from its part records
    @Autowired private ExecContextSegmentPartTxService partTxService;
    @Autowired private ExecContextJoinRepository joinRepository;
    @Autowired private TaskRepository taskRepository;
    @Autowired private VariableRepository variableRepository;
    @Autowired private TaskResetService taskResetService;
    @Autowired private ExecContextTaskResettingService execContextTaskResettingService;
    @Autowired private VariableTxService variableTxService;
    @Autowired private ai.metaheuristic.ai.dispatcher.task.TaskTxService taskTxService;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://clone-by-reference-s6-anchored", EnumsApi.SourceCodeLang.mhsc,
                ExecContextCloneByReferenceTest.S6_ANCHORED.mhsc());
    }

    private Long runToFinished(SegmentFixtureShapes.Shape shape) {
        final PreparingData.PreparingSourceCodeData data =
                preparingSourceCodeInitService.beforePreparingSourceCode(shape.mhsc(), EnumsApi.SourceCodeLang.mhsc);
        final ExecContextBaselineSupport.StepRun run = support.runStepByStep(() -> {
            final ExecContextImpl ec = support.createAndStart(data, shape.items());
            setExecContextForTest(ec);
            return ec.id;
        }, 100);
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(run.execContextId()), "FIXTURE: the source must reach FINISHED");
        return run.execContextId();
    }

    /** Every record of the ExecContext as text: segments, join records, Variables, Tasks - for byte-identity. */
    private List<String> records(Long ecId) {
        final List<String> out = new ArrayList<>();
        final List<ExecContextSegment> segs = new ArrayList<>();
        segmentRepository.findAllById(segmentRepository.findIdsByExecContextId(ecId)).forEach(segs::add);
        segs.sort(Comparator.comparing(s -> s.id));
        // 076 Phases 4 - 6: and the segment's part records
        segs.forEach(s -> {
            final ExecContextSegmentPartTxService.Parts p = partTxService.parts(s.id);
            out.add("segment " + s.id + " " + s.lineCtxId + " fork=" + s.forkTaskId + " hash=" + p.graph().structureHash + " " + s.getParams()
                    + " graph=" + p.graph().getParams() + " taskState=" + p.taskState().getParams() + " variableState=" + p.variableState().getParams());
        });
        for (Long id : joinRepository.findIdsByExecContextId(ecId)) {
            final ExecContextJoin j = joinRepository.findById(id).orElseThrow();
            out.add("join " + j.id + " " + j.joinTaskId + " " + j.linesRegistered + "/" + j.linesFinished + "/" + j.linesDead + " " + j.closed);
        }
        variables(ecId).forEach(v -> out.add("variable " + v.id + " " + v.name + "@" + v.taskContextId + " blob=" + v.variableBlobId
                + " inited=" + v.inited + " nullified=" + v.nullified + " " + v.getParams()));
        taskRepository.findByExecContextIdReadOnly(ecId).stream().sorted(Comparator.comparing(t -> t.id))
                .forEach(t -> out.add("task " + t.id + " state=" + t.execState + " completed=" + t.completed + " " + t.getParams()));
        return out;
    }

    private List<Variable> variables(Long ecId) {
        final List<Variable> out = new ArrayList<>();
        variableRepository.findAllById(variableRepository.findAllByExecContextId(PageRequest.of(0, 10_000), ecId)).forEach(out::add);
        out.sort(Comparator.comparing(v -> v.id));
        return out;
    }

    private Long taskOf(Long ecId, String processCode) {
        return support.rows(ecId).stream().filter(r -> processCode.equals(r.processCode())).map(ExecContextBaselineSupport.TaskRow::id)
                .findFirst().orElseThrow(() -> new AssertionError("no Task of " + processCode + " in ExecContext #" + ecId));
    }

    /** processCode@ctx of every Task of {@code ecId}, by id. */
    private Map<Long, String> keys(Long ecId) {
        final Map<Long, String> m = new HashMap<>();
        support.rows(ecId).forEach(r -> m.put(r.id(), r.key()));
        return m;
    }

    private Map<Long, ExecContextSegmentGraphParams.Vertex> vertices(Long ecId) {
        final Map<Long, ExecContextSegmentGraphParams.Vertex> m = new HashMap<>();
        for (Long id : segmentRepository.findIdsByExecContextId(ecId)) {
            partTxService.graph(id).getExecContextSegmentGraphParams().lines
                    .forEach(line -> line.tasks.forEach(v -> m.put(v.taskId, v)));
        }
        return m;
    }

    private ExecContextApiData.@Nullable VariableState entryOf(Long ecId, Long taskId) {
        for (Long id : segmentRepository.findIdsByExecContextId(ecId)) {
            for (ExecContextApiData.VariableState e : partTxService.variableState(id).getExecContextSegmentVariableStateParams().variableStates) {
                if (taskId.equals(e.taskId)) {
                    return e;
                }
            }
        }
        return null;
    }

    /** The {@code reset} anchors of {@code ecId}'s lines, sorted by line ctx. */
    private List<ExecContextAnchor> resetAnchors(Long ecId) {
        final List<ExecContextAnchor> out = new ArrayList<>();
        for (Long id : segmentRepository.findIdsByExecContextId(ecId)) {
            for (ExecContextSegmentGraphParams.Line line : partTxService.graph(id).getExecContextSegmentGraphParams().lines) {
                line.tasks.stream().filter(v -> "reset".equals(v.anchor)).forEach(v -> out.add(new ExecContextAnchor(line.ctx, "reset")));
            }
        }
        out.sort(Comparator.comparing(ExecContextAnchor::lineCtxId));
        return out;
    }

    private static String messages(@Nullable Throwable th) {
        final StringBuilder sb = new StringBuilder();
        for (Throwable t = th; t != null; t = t.getCause()) {
            sb.append(t.getClass().getSimpleName()).append(": ").append(t.getMessage()).append(" | ");
        }
        return sb.toString();
    }

    @Test
    public void test_resetFromAnchorInACopy_makesRealTheResetTaskAndItsDescendants_runsToFinished() {
        final Long sourceId = runToFinished(ExecContextCloneByReferenceTest.S6_ANCHORED);
        final List<String> sourceBefore = records(sourceId);
        final Map<Long, String> sourceKeys = keys(sourceId);

        final Long copyId = cloneService.cloneByReference(sourceId).clonedExecContextId();
        final ExecContextAnchor entry = new ExecContextAnchor(CommonConsts.TOP_LEVEL_CONTEXT_ID, "entry");
        final Long startRef = anchorService.resolveTaskId(copyId, entry);
        assertNotNull(startRef);
        final Set<Long> resetSet = new TreeSet<>();
        resetSet.add(startRef);
        segmentReadService.descendants(copyId, startRef).forEach(v -> resetSet.add(v.taskId));
        final List<String> expectedKeys = resetSet.stream().map(sourceKeys::get).sorted().toList();

        final AtomicReference<List<String>> keysAfterReset = new AtomicReference<>();
        final AtomicReference<Map<Long, ExecContextSegmentGraphParams.Vertex>> verticesAfterReset = new AtomicReference<>();
        final ExecContextBaselineSupport.StepRun run = support.runStepByStep(() -> {
            taskResetService.resetFromAnchor(copyId, entry);
            keysAfterReset.set(support.rows(copyId).stream().map(ExecContextBaselineSupport.TaskRow::key).sorted().toList());
            verticesAfterReset.set(vertices(copyId));
            return copyId;
        }, 100);

        // exactly the reset Task and its descendants became real
        assertEquals(expectedKeys, keysAfterReset.get(),
                "right after the reset the copy's own Task records are the reset Task and its descendants");
        assertTrue(verticesAfterReset.get().keySet().stream().noneMatch(resetSet::contains),
                "no entry of the copy names a Task of the reset set any more");
        assertTrue(verticesAfterReset.get().values().stream().filter(v -> v.ref).map(v -> v.taskId).noneMatch(resetSet::contains),
                "none of them is still a reference");
        final Long startReal = anchorService.resolveTaskId(copyId, entry);
        assertNotNull(startReal);
        assertNotEquals(startRef, startReal, "the anchor resolves to the real start now - the same anchor, a new id");
        assertEquals(copyId, Objects.requireNonNull(taskRepository.findByIdReadOnly(startReal)).execContextId);

        // the copy runs to FINISHED
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(copyId),
                "the copy runs to FINISHED, steps:\n" + ExecContextBaselineSupport.describeSteps(run.steps()));
        assertEquals(1, run.steps().stream().flatMap(List::stream).filter("start@1"::equals).count(), "start ran in the copy");
        assertEquals(1, run.steps().stream().flatMap(List::stream).filter("post@1"::equals).count(), "post ran in the copy");

        // the source is untouched
        assertEquals(sourceBefore, records(sourceId), "the source's Task, Variable, segment and join records are byte-identical");
    }

    /**
     * 072 Phase 13 - a reset in a copy that leaves references in place: the reset from a level-1 line's {@code reset}
     * anchor makes real that line's head and what is below it; start, split1 and the other line stay references. The
     * line head keeps its input ids (179.046: an existing input is not re-collected), so it reads the source's {@code v1}
     * by id. What reads the ExecContext's own records is reconciliation: every vertex must have a Task record of THIS
     * ExecContext (307.300 / 305.180 "Found non-created task" - the ExecContext set to ERROR).
     */
    @Test
    public void test_resetFromALineAnchorInACopy_readsTheReferencedVariable() {
        final Long sourceId = runToFinished(ExecContextCloneByReferenceTest.S6_ANCHORED);
        final List<String> sourceBefore = records(sourceId);
        final Long copyId = cloneService.cloneByReference(sourceId).clonedExecContextId();
        final List<ExecContextAnchor> resets = resetAnchors(copyId);
        assertEquals(2, resets.size(), "FIXTURE: one 'reset' anchor per level-1 line: " + resets);
        final ExecContextAnchor reset = resets.getFirst();

        Throwable failure = null;
        ExecContextBaselineSupport.StepRun run = null;
        try {
            run = support.runStepByStep(() -> {
                taskResetService.resetFromAnchor(copyId, reset);
                return copyId;
            }, 100);
        }
        catch (Throwable th) {
            failure = th;
        }
        final EnumsApi.ExecContextState state = support.state(copyId);
        final String rows = ExecContextBaselineSupport.describeRows(support.rows(copyId));
        System.out.println("=== reset from " + reset + " in copy #" + copyId + ": state " + state + ", failure " + messages(failure)
                + "\n" + rows);

        // CT Green-1: reconciliation finds the references with no Task record of the copy and sets the copy to ERROR
        // (observed in the first Green-1 run 20261203-231251-8d417b: 307.300 / 305.180, state ERROR, no failure)
        final Throwable f = failure;
        // assertEquals(EnumsApi.ExecContextState.ERROR, state,
        //         () -> "CT Green-1: reconciliation sets the copy to ERROR, failure: " + messages(f) + "\n" + rows);
        // 072 Phase 13: reconciliation skips the references - they have no Task record of the copy by design
        assertNull(f, () -> "the run must not fail: " + messages(f));
        assertEquals(EnumsApi.ExecContextState.FINISHED, state, () -> "the copy finishes:\n" + rows);
        assertNotNull(run);
        final List<String> handedOut = run.steps().stream().flatMap(List::stream).toList();
        assertEquals(1, handedOut.stream().filter(("l1Head@" + reset.lineCtxId())::equals).count(), "the reset line head ran again");
        assertEquals(0, handedOut.stream().filter(("l1Head@" + resets.get(1).lineCtxId())::equals).count(),
                "the other line's head did not run - it stays a reference");

        assertEquals(sourceBefore, records(sourceId), "the source's records are byte-identical");
    }

    private static EnumsApi.TaskExecState stateOf(List<ExecContextBaselineSupport.TaskRow> rows, String processCode) {
        return rows.stream().filter(r -> processCode.equals(r.processCode())).map(ExecContextBaselineSupport.TaskRow::state)
                .findFirst().orElseThrow(() -> new AssertionError("no Task of " + processCode + ":\n" + ExecContextBaselineSupport.describeRows(rows)));
    }

    /** Every id in {@code ids} is still named by an entry of {@code ecId} as a reference. */
    private void assertStillReferences(Long ecId, Set<Long> ids, String when) {
        final Map<Long, ExecContextSegmentGraphParams.Vertex> vs = vertices(ecId);
        for (Long id : ids) {
            final ExecContextSegmentGraphParams.Vertex v = vs.get(id);
            assertNotNull(v, when + ": an entry of the copy still names the source's record #" + id);
            assertTrue(v.ref, when + ": #" + id + " is still a reference");
        }
    }

    /**
     * The reset by Task id - {@link TaskResetService#resetTaskAndExecContext}, what MH's MCP tool {@code mh_reset_task}
     * calls - in a copy by reference, on a Task of a subprocess. The copy has no Task record; {@code first} (in
     * {@code wrapper}'s subprocess) is reset by the id of its reference: it and its descendants become real, it runs and
     * fails, while {@code start} and {@code wrapper} above it stay references. Then the failed {@code first} - real now - is
     * reset by its own id: nothing new becomes real and the copy runs to FINISHED. The source's records are byte-identical.
     */
    @Test
    public void test_resetByTaskIdInACopy_aSubprocessTaskFailsAndIsResetAgain_runsToFinished_ancestorsStayReferences() {
        final Long sourceId = runToFinished(FAIL_IN_SUBPROCESS);
        final List<String> sourceBefore = records(sourceId);
        final Map<Long, String> sourceKeys = keys(sourceId);

        final Long copyId = cloneService.cloneByReference(sourceId).clonedExecContextId();
        assertTrue(support.rows(copyId).isEmpty(), "FIXTURE: a copy by reference has no Task record of its own");
        final Long firstRef = taskOf(sourceId, "first");
        final ExecContextSegmentGraphParams.Vertex firstVertex = vertices(copyId).get(firstRef);
        assertNotNull(firstVertex, "FIXTURE: the copy's entry of 'first' names the source's record");
        assertTrue(firstVertex.ref, "FIXTURE: 'first' is a reference in the copy");

        final Set<Long> resetSet = new TreeSet<>();
        resetSet.add(firstRef);
        segmentReadService.descendants(copyId, firstRef).forEach(v -> resetSet.add(v.taskId));
        final List<String> expectedKeys = resetSet.stream().map(sourceKeys::get).sorted().toList();
        final Set<Long> notReset = new TreeSet<>(vertices(copyId).keySet());
        notReset.removeAll(resetSet);
        final Set<String> notResetCodes = new TreeSet<>();
        notReset.forEach(id -> {
            final String k = Objects.requireNonNull(sourceKeys.get(id), "FIXTURE: entry #" + id + " names a Task of the source");
            notResetCodes.add(k.substring(0, k.indexOf('@')));
        });
        assertEquals(new TreeSet<>(List.of("start", "wrapper")), notResetCodes, "FIXTURE: above 'first' are 'start' and 'wrapper'");

        // 1. the reference is reset by its id: it and its descendants become real; it runs and fails
        FailOnDemandInternalFunctionForTest.FAIL_IN.add(copyId);
        final ExecContextBaselineSupport.StepRun failedRun;
        try {
            failedRun = support.runStepByStep(() -> {
                taskResetService.resetTaskAndExecContext(copyId, firstRef);
                return copyId;
            }, 100);
        }
        finally {
            FailOnDemandInternalFunctionForTest.FAIL_IN.remove(copyId);
        }
        final List<ExecContextBaselineSupport.TaskRow> rowsAfterFail = support.rows(copyId);
        final String afterFail = "state " + support.state(copyId) + ", steps:\n" + ExecContextBaselineSupport.describeSteps(failedRun.steps())
                + "\nrows:\n" + ExecContextBaselineSupport.describeRows(rowsAfterFail);
        System.out.println("=== copy #" + copyId + " after 'first' failed: " + afterFail);
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(copyId), () -> "the copy finishes with 'first' failed: " + afterFail);
        assertEquals(expectedKeys, rowsAfterFail.stream().map(ExecContextBaselineSupport.TaskRow::key).sorted().toList(),
                () -> "the copy's own Task records are 'first' and its descendants: " + afterFail);
        assertEquals(EnumsApi.TaskExecState.ERROR, stateOf(rowsAfterFail, "first"), () -> "'first' failed: " + afterFail);
        assertNotEquals(EnumsApi.TaskExecState.OK, stateOf(rowsAfterFail, "second"), () -> "'second' did not run: " + afterFail);
        final List<String> handedOutFail = failedRun.steps().stream().flatMap(List::stream).toList();
        assertEquals(1, handedOutFail.stream().filter(k -> k.startsWith("first@")).count(), () -> "'first' ran once: " + afterFail);
        assertEquals(0, handedOutFail.stream().filter(k -> k.startsWith("second@")).count(), () -> "'second' did not run: " + afterFail);
        assertStillReferences(copyId, notReset, "after 'first' failed");

        // 2. the failed 'first' - real now - is reset by its own id: nothing new becomes real, the copy runs to FINISHED
        final Long firstReal = taskOf(copyId, "first");
        assertNotEquals(firstRef, firstReal, "'first' is a record of the copy now");
        final ExecContextBaselineSupport.StepRun rerun = support.runStepByStep(() -> {
            taskResetService.resetTaskAndExecContext(copyId, firstReal);
            return copyId;
        }, 100);
        final List<ExecContextBaselineSupport.TaskRow> rowsAfterRerun = support.rows(copyId);
        final String afterRerun = "state " + support.state(copyId) + ", steps:\n" + ExecContextBaselineSupport.describeSteps(rerun.steps())
                + "\nrows:\n" + ExecContextBaselineSupport.describeRows(rowsAfterRerun);
        System.out.println("=== copy #" + copyId + " after 'first' was reset by its id: " + afterRerun);
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(copyId), () -> "the copy runs to FINISHED: " + afterRerun);
        assertEquals(expectedKeys, rowsAfterRerun.stream().map(ExecContextBaselineSupport.TaskRow::key).sorted().toList(),
                () -> "nothing new became real: " + afterRerun);
        assertEquals(firstReal, taskOf(copyId, "first"), "the same record of 'first'");
        rowsAfterRerun.forEach(r -> assertEquals(EnumsApi.TaskExecState.OK, r.state(), () -> r.key() + " ended OK: " + afterRerun));
        final List<String> handedOutRerun = rerun.steps().stream().flatMap(List::stream).toList();
        assertEquals(1, handedOutRerun.stream().filter(k -> k.startsWith("first@")).count(), () -> "'first' ran again: " + afterRerun);
        assertEquals(1, handedOutRerun.stream().filter(k -> k.startsWith("second@")).count(), () -> "'second' ran: " + afterRerun);
        assertEquals(0, handedOutRerun.stream().filter(k -> k.startsWith("start@") || k.startsWith("wrapper@")).count(),
                () -> "'start' and 'wrapper' did not run: " + afterRerun);
        assertStillReferences(copyId, notReset, "after the reset by id");

        assertEquals(sourceBefore, records(sourceId), "the source's Task, Variable, segment and join records are byte-identical");
    }

    /**
     * 072 Phase 13 - the lookup of a Variable by name (VariableTxService) in a copy: a level-1 line's {@code v1} is a
     * Variable of the source, named only by the copy's entries. Graft input binding and internal functions find their
     * inputs this way.
     */
    @Test
    public void test_aReferencedVariable_isFoundByNameInTheCopy() {
        final Long sourceId = runToFinished(ExecContextCloneByReferenceTest.S6_ANCHORED);
        final Long copyId = cloneService.cloneByReference(sourceId).clonedExecContextId();
        final String line = resetAnchors(copyId).get(1).lineCtxId();
        final Variable owners = variables(sourceId).stream().filter(v -> "v1".equals(v.name) && line.equals(v.taskContextId))
                .findFirst().orElseThrow(() -> new AssertionError("FIXTURE: the source has 'v1' at " + line));

        final Variable found = variableTxService.findVariableInAllInternalContexts("v1", line, copyId);
        final Variable exact = variableTxService.findVariableByExactTaskContextId("v1", line, copyId);

        // CT Green-1: the copy has no row of 'v1' - a lookup by the copy's ExecContext id finds nothing
        // assertNull(found, "CT Green-1: the walk finds nothing");
        // assertNull(exact, "CT Green-1: the exact-ctx lookup finds nothing");
        assertNotNull(owners);
        // 072 Phase 13: the copy's entries name the source's record - the lookups find it
        assertNotNull(found, "the walk finds the referenced 'v1'");
        assertEquals(owners.id, found.id, "the source's record");
        assertNotNull(exact, "the exact-ctx lookup finds it");
        assertEquals(owners.id, exact.id);
    }

    /**
     * 072 Phase 14 (found by RG's acceptance, RgManualRequirementTwoModesTest: 179.120) - a Task of a copy that became real
     * and was reset re-initializes its inputs by name over its contexts ({@code TaskVariableInitTxService} ->
     * {@code findVariableInAllInternalContexts(contexts, name, ec)}); a referenced Variable is found there too.
     */
    @Test
    public void test_aReferencedVariable_isFoundOverContextsInTheCopy() {
        final Long sourceId = runToFinished(ExecContextCloneByReferenceTest.S6_ANCHORED);
        final Long copyId = cloneService.cloneByReference(sourceId).clonedExecContextId();
        final String line = resetAnchors(copyId).get(1).lineCtxId();
        final Variable owners = variables(sourceId).stream().filter(v -> "v1".equals(v.name) && line.equals(v.taskContextId))
                .findFirst().orElseThrow(() -> new AssertionError("FIXTURE: the source has 'v1' at " + line));

        final Object[] found = variableTxService.findVariableInAllInternalContexts(List.of(line), "v1", copyId);

        assertNotNull(owners);
        // CT Green-1: the copy has no row of 'v1' - the per-context lookup by the copy's ExecContext id finds nothing
        // assertNull(found, "CT Green-1: nothing found over the contexts");
        // 072 Phase 14: the copy's entries name the source's record - found, as (id, filename) like an own row
        assertNotNull(found, "the referenced 'v1' is found over the contexts");
        assertEquals(owners.id, found[0], "the source's record");
        assertEquals(owners.filename, found[1], "its filename");
    }

    /** The Variable ids named {@code name} by the variable-state entries of {@code ecId}'s segments, outputs and inputs. */
    private Set<Long> namedByEntries(Long ecId, String name) {
        final Set<Long> out = new TreeSet<>();
        for (Long id : segmentRepository.findIdsByExecContextId(ecId)) {
            for (ExecContextApiData.VariableState e : partTxService.variableState(id).getExecContextSegmentVariableStateParams().variableStates) {
                for (List<ExecContextApiData.VariableInfo> infos : Arrays.asList(e.outputs, e.inputs)) {
                    if (infos != null) {
                        infos.stream().filter(vi -> vi.id != null && name.equals(vi.name)).forEach(vi -> out.add(vi.id));
                    }
                }
            }
        }
        return out;
    }

    /**
     * 072 Phase 13 - the batch result processor packs the Variables it finds by name over the whole ExecContext. A copy by
     * reference reads what its source reads: the source's records, named only by the copy's entries.
     */
    @Test
    public void test_variablesByName_inACopy_areTheSourcesRecords() {
        final Long sourceId = runToFinished(ExecContextCloneByReferenceTest.S6_ANCHORED);
        final Long copyId = cloneService.cloneByReference(sourceId).clonedExecContextId();
        final Set<Long> sources = new TreeSet<>(variableTxService.findByExecContextIdAndNamesThroughEntries(sourceId, List.of("v1"))
                .stream().map(v -> v.id).toList());
        final Set<Long> named = namedByEntries(copyId, "v1");

        final Set<Long> found = new TreeSet<>(variableTxService.findByExecContextIdAndNamesThroughEntries(copyId, List.of("v1"))
                .stream().map(v -> v.id).toList());

        System.out.println("072 Phase 13 FIXTURE: source 'v1' " + sources + ", named by the copy's entries " + named);
        assertFalse(sources.isEmpty(), "FIXTURE: the source has 'v1' records");
        // CT Green-1: the copy has no row of 'v1' - a lookup by the copy's ExecContext id finds nothing
        // assertEquals(Set.of(), found, "CT Green-1: the copy finds no 'v1'");
        // 072 Phase 13: the copy reads the source's records its entries name (Green-1 printed source [32, 33, 34, 35],
        // named [33, 35]: the splitter's second write of a dynamic Variable is named by no entry, so a copy does not read it)
        assertFalse(named.isEmpty(), "FIXTURE: the copy's entries name 'v1'");
        assertEquals(named, found, "the 'v1' records the copy's entries name");
        assertTrue(sources.containsAll(found), "the source's records");
    }

    /**
     * 072 Phase 13 - the state view of an ExecContext (the UI's and MCP's) lists every Task of its graph. In a copy by
     * reference those are references: their state is the source's record's.
     */
    @Test
    public void test_theStateOfACopy_showsEveryTaskOfItsGraph() {
        final Long sourceId = runToFinished(ExecContextCloneByReferenceTest.S6_ANCHORED);
        final Long copyId = cloneService.cloneByReference(sourceId).clonedExecContextId();
        final Set<Long> graph = new TreeSet<>(vertices(copyId).keySet());

        final Map<Long, ai.metaheuristic.api.data.task.TaskApiData.TaskState> states = taskTxService.getExecStateOfTasksThroughEntries(copyId);

        assertFalse(graph.isEmpty(), "FIXTURE: the copy has a graph");
        // CT Green-1: a copy by reference has no Task record - its state shows none of its Tasks
        // assertEquals(Set.of(), states.keySet(), "CT Green-1: no state");
        // 072 Phase 13: every Task of the copy's graph, each with its source record's state
        assertEquals(graph, new TreeSet<>(states.keySet()), "a state per Task of the graph");
        for (Long id : graph) {
            // fixture fix after Red (that line was never reached in Red): findById needs a transaction - the read-only read does not
            final TaskImpl record = taskRepository.findByIdReadOnly(id);
            assertNotNull(record, "FIXTURE: Task #" + id + " has a record");
            assertEquals(sourceId, record.execContextId, "FIXTURE: Task #" + id + " is the source's record");
            assertEquals(record.execState, states.get(id).execState(), "Task #" + id + ": the source record's state");
        }
    }

    @Test
    public void test_writingAReferenceTaskDirectly_isRefused() {
        final Long sourceId = runToFinished(ExecContextCloneByReferenceTest.S6_ANCHORED);
        final List<String> sourceBefore = records(sourceId);
        final Long copyId = cloneService.cloneByReference(sourceId).clonedExecContextId();
        final Long postRef = taskOf(sourceId, "post");
        assertTrue(vertices(copyId).get(postRef).ref, "FIXTURE: post is a reference in the copy");

        final Throwable th = assertThrows(Throwable.class, () -> ExecContextSyncService.getWithSyncVoid(copyId,
                () -> execContextTaskResettingService.resetTaskWithTx(copyId, postRef)));
        assertTrue(messages(th).contains("01.965.010"), "refused by the guard of 2.2.10, got: " + messages(th));

        assertTrue(taskRepository.findByExecContextIdReadOnly(copyId).isEmpty(), "nothing became real");
        assertEquals(sourceBefore, records(sourceId), "the owner's records are byte-identical");
    }

    @Test
    public void test_overwritingAReferenceTasksOutput_makesTheTaskReal_stateUnchanged() {
        final Long sourceId = runToFinished(OUTPUT);
        final List<String> sourceBefore = records(sourceId);
        final Variable produced = variables(sourceId).stream().filter(v -> "produced".equals(v.name)).findFirst().orElseThrow();
        assertTrue(produced.inited, "FIXTURE: produce ran");
        final Long produceRef = taskOf(sourceId, "produce");
        final Long consumeRef = taskOf(sourceId, "consume");
        final TaskImpl produceOwner = Objects.requireNonNull(taskRepository.findByIdReadOnly(produceRef));

        final Long copyId = cloneService.cloneByReference(sourceId).clonedExecContextId();
        assertTrue(variables(copyId).isEmpty(), "FIXTURE: 'produced' is a Task's output - the copy owns no Variable");

        // what RG does to a Variable of its STAGE (RgObjectiveApplyService.overwriteVariableInClone): reset it, then store
        final byte[] bytes = "second".getBytes(StandardCharsets.UTF_8);
        // 076 Phase 7: a write that makes a Task real writes the part records of its segments - each transaction under
        // the locks of every part record of the copy
        ExecContextSyncService.getWithSyncVoid(copyId, () -> SegmentLocks.withLocksVoid(segmentReadService.partRecordIdsOfExecContext(copyId, SegmentLocks.PARTS_ALL),
                () -> VariableSyncService.getWithSyncVoid(produced.id,
                () -> variableTxService.resetVariableTx(copyId, produced.id))));
        ExecContextSyncService.getWithSyncVoid(copyId, () -> SegmentLocks.withLocksVoid(segmentReadService.partRecordIdsOfExecContext(copyId, SegmentLocks.PARTS_ALL),
                () -> VariableSyncService.getWithSyncVoid(produced.id,
                () -> variableTxService.storeVariable(new ByteArrayInputStream(bytes), bytes.length, copyId, produceRef, produced.id))));

        // produce became real, with its state
        final List<TaskImpl> own = taskRepository.findByExecContextIdReadOnly(copyId);
        assertEquals(1, own.size(), "only produce became real");
        final TaskImpl produceReal = own.getFirst();
        assertEquals("produce", produceReal.getTaskParamsYaml().task.processCode);
        assertEquals(produceOwner.execState, produceReal.execState, "its state is unchanged");
        final Map<Long, ExecContextSegmentGraphParams.Vertex> v = vertices(copyId);
        assertFalse(v.get(produceReal.id).ref);
        assertFalse(v.containsKey(produceRef), "the entry was renamed");
        assertTrue(v.get(consumeRef).ref, "consume stays a reference");

        // the write went to the copy's Variable; the owner's is untouched
        final List<Variable> copyVars = variables(copyId);
        assertEquals(1, copyVars.size(), "the copy owns the copy of 'produced'");
        final Variable mine = copyVars.getFirst();
        assertEquals("produced", mine.name);
        assertTrue(mine.inited, "stored");
        assertNotEquals(produced.variableBlobId, mine.variableBlobId, "a new blob - the shared one is not written");
        assertEquals(mine.id, produceReal.getTaskParamsYaml().task.outputs.getFirst().id, "the real Task's output is the copy");
        final ExecContextApiData.VariableState produceEntry = Objects.requireNonNull(entryOf(copyId, produceReal.id));
        assertEquals(copyId, produceEntry.execContextId);
        assertEquals(mine.id, Objects.requireNonNull(produceEntry.outputs).getFirst().id);
        final ExecContextApiData.VariableState consumeEntry = Objects.requireNonNull(entryOf(copyId, consumeRef));
        assertEquals(mine.id, Objects.requireNonNull(consumeEntry.inputs).getFirst().id, "consume, a reference, now reads the copy");

        assertEquals(sourceBefore, records(sourceId), "the owner's records are byte-identical");
    }
}
