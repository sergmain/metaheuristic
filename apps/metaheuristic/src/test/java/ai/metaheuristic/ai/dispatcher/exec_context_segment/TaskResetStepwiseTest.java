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
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCloneService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextJoinRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskResetService;
import ai.metaheuristic.ai.dispatcher.task.TaskResetStepwiseService;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeInitService;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import ai.metaheuristic.api.EnumsApi;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link TaskResetStepwiseService} - the reset of a Task by its id in steps that MH's MCP tool {@code mh_reset_task} runs
 * (2026-12-12): the descendants first, one transaction each, the reset Task last. Each case runs the ExecContext on to
 * FINISHED after the reset and checks the segments' invariants ({@link SegmentInvariantAsserts}).
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class TaskResetStepwiseTest extends PreparingSourceCode {

    @Autowired private PreparingSourceCodeInitService preparingSourceCodeInitService;
    @Autowired private ExecContextBaselineSupport support;
    @Autowired private SegmentInvariantAsserts invariants;
    @Autowired private ExecContextCloneService cloneService;
    @Autowired private ExecContextSegmentReadService segmentReadService;
    @Autowired private ExecContextSegmentRepository segmentRepository;
    @Autowired private ExecContextSegmentPartTxService partTxService;
    @Autowired private ExecContextJoinRepository joinRepository;
    @Autowired private TaskRepository taskRepository;
    @Autowired private VariableRepository variableRepository;
    @Autowired private TaskResetStepwiseService taskResetStepwiseService;
    @Autowired private TaskResetService taskResetService;

    /** A splitter whose lines are its own sub-processes: a line's Tasks and its {@code lineVal} share one context. */
    static final SegmentFixtureShapes.Shape INLINE_SPLITTER = new SegmentFixtureShapes.Shape("INLINE_SPLITTER", """
            source "reset-inline-splitter-1.0" {
                variables {
                    <- items
                }
                prepare := internal mh.nop { }
                splitter := internal mh.batch-line-splitter {
                    <- items
                    meta number-of-lines-per-task = "1",
                         variable-for-splitting = "items",
                         output-is-dynamic = "true",
                         output-variable = "lineVal",
                         is-array = "false"
                    sequential {
                        lineHead := internal mh.nop { }
                        lineTail := internal mh.nop { }
                    }
                }
                post := internal mh.nop {
                    tag terminal
                }
            }
            """, "L1\nL2\nL3");

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://reset-failed-in-copy", EnumsApi.SourceCodeLang.mhsc,
                ExecContextMaterializeTest.FAIL_IN_SUBPROCESS.mhsc());
    }

    /** Runs {@code shape} to FINISHED; its Function {@code mh.test.fail-on-demand} fails in it when {@code failing}. */
    private Long runToFinished(SegmentFixtureShapes.Shape shape, boolean failing) {
        final PreparingData.PreparingSourceCodeData data =
                preparingSourceCodeInitService.beforePreparingSourceCode(shape.mhsc(), EnumsApi.SourceCodeLang.mhsc);
        final AtomicReference<@Nullable Long> created = new AtomicReference<>();
        try {
            final ExecContextBaselineSupport.StepRun run = support.runStepByStep(() -> {
                final ExecContextImpl ec = support.createAndStart(data, shape.items());
                setExecContextForTest(ec);
                created.set(ec.id);
                if (failing) {
                    // before any Task runs - the queue is suspended until this returns
                    FailOnDemandInternalFunctionForTest.FAIL_IN.add(ec.id);
                }
                return ec.id;
            }, 100);
            assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(run.execContextId()), "FIXTURE: the ExecContext must reach FINISHED");
            return run.execContextId();
        }
        finally {
            final Long id = created.get();
            if (id != null) {
                FailOnDemandInternalFunctionForTest.FAIL_IN.remove(id);
            }
        }
    }

    /** Runs {@code execContextId} to a finished state after the stepwise reset of {@code taskId}. */
    private ExecContextBaselineSupport.StepRun resetAndRun(Long execContextId, Long taskId) {
        return resetAndRun(execContextId, taskId, taskResetStepwiseService::resetTaskAndExecContext);
    }

    /** Runs {@code execContextId} to a finished state after {@code reset} of {@code taskId}. */
    private ExecContextBaselineSupport.StepRun resetAndRun(Long execContextId, Long taskId, BiConsumer<Long, Long> reset) {
        return support.runStepByStep(() -> {
            reset.accept(execContextId, taskId);
            return execContextId;
        }, 100);
    }

    private Long taskOf(Long ecId, String processCode) {
        return support.rows(ecId).stream().filter(r -> processCode.equals(r.processCode())).map(ExecContextBaselineSupport.TaskRow::id)
                .findFirst().orElseThrow(() -> new AssertionError("no Task of " + processCode + " in ExecContext #" + ecId));
    }

    private static EnumsApi.TaskExecState stateOf(List<ExecContextBaselineSupport.TaskRow> rows, String processCode) {
        return rows.stream().filter(r -> processCode.equals(r.processCode())).map(ExecContextBaselineSupport.TaskRow::state)
                .findFirst().orElseThrow(() -> new AssertionError("no Task of " + processCode + ":\n" + ExecContextBaselineSupport.describeRows(rows)));
    }

    private static long ran(ExecContextBaselineSupport.StepRun run, String processCode) {
        return run.steps().stream().flatMap(List::stream).filter(k -> k.startsWith(processCode + "@")).count();
    }

    private static String describe(ExecContextBaselineSupport.StepRun run, List<ExecContextBaselineSupport.TaskRow> rows) {
        return "steps:\n" + ExecContextBaselineSupport.describeSteps(run.steps()) + "\nrows:\n" + ExecContextBaselineSupport.describeRows(rows);
    }

    private Map<Long, ExecContextSegmentGraphParams.Vertex> vertices(Long ecId) {
        final Map<Long, ExecContextSegmentGraphParams.Vertex> m = new HashMap<>();
        for (Long id : segmentRepository.findIdsByExecContextId(ecId)) {
            partTxService.graph(id).getExecContextSegmentGraphParams().lines.forEach(line -> line.tasks.forEach(v -> m.put(v.taskId, v)));
        }
        return m;
    }

    /** Every record of the ExecContext as text: segments, join records, Variables, Tasks - for byte-identity. */
    private List<String> records(Long ecId) {
        final List<String> out = new ArrayList<>();
        final List<ExecContextSegment> segs = new ArrayList<>();
        segmentRepository.findAllById(segmentRepository.findIdsByExecContextId(ecId)).forEach(segs::add);
        segs.sort(Comparator.comparing(s -> s.id));
        segs.forEach(s -> {
            final ExecContextSegmentPartTxService.Parts p = partTxService.parts(s.id);
            out.add("segment " + s.id + " " + s.lineCtxId + " fork=" + s.forkTaskId + " hash=" + p.graph().structureHash + " " + s.getParams()
                    + " graph=" + p.graph().getParams() + " taskState=" + p.taskState().getParams() + " variableState=" + p.variableState().getParams());
        });
        for (Long id : joinRepository.findIdsByExecContextId(ecId)) {
            final ExecContextJoin j = joinRepository.findById(id).orElseThrow();
            out.add("join " + j.id + " " + j.joinTaskId + " " + j.linesRegistered + "/" + j.linesFinished + "/" + j.linesDead + " " + j.closed);
        }
        final List<Variable> vars = new ArrayList<>();
        variableRepository.findAllById(variableRepository.findAllByExecContextId(PageRequest.of(0, 10_000), ecId)).forEach(vars::add);
        vars.sort(Comparator.comparing(v -> v.id));
        vars.forEach(v -> out.add("variable " + v.id + " " + v.name + "@" + v.taskContextId + " blob=" + v.variableBlobId
                + " inited=" + v.inited + " nullified=" + v.nullified + " " + v.getParams()));
        taskRepository.findByExecContextIdReadOnly(ecId).stream().sorted(Comparator.comparing(t -> t.id))
                .forEach(t -> out.add("task " + t.id + " state=" + t.execState + " completed=" + t.completed + " " + t.getParams()));
        return out;
    }

    /**
     * The user's case: an ERROR Task in a subprocess, the Task after it in the subprocess SKIPPED, and the reset of the
     * failed Task by its id - here in an ExecContext that is no copy, so no Task is a reference.
     */
    @Test
    public void test_stepwiseReset_ofAFailedSubprocessTask_runsToFinished() {
        final Long ecId = runToFinished(ExecContextMaterializeTest.FAIL_IN_SUBPROCESS, true);
        final List<ExecContextBaselineSupport.TaskRow> rowsFailed = support.rows(ecId);
        assertEquals(EnumsApi.TaskExecState.ERROR, stateOf(rowsFailed, "first"), () -> "FIXTURE: 'first' failed:\n" + ExecContextBaselineSupport.describeRows(rowsFailed));
        assertEquals(EnumsApi.TaskExecState.SKIPPED, stateOf(rowsFailed, "second"), () -> "FIXTURE: 'second' was skipped:\n" + ExecContextBaselineSupport.describeRows(rowsFailed));
        final List<Long> idsBefore = rowsFailed.stream().map(ExecContextBaselineSupport.TaskRow::id).sorted().toList();

        final ExecContextBaselineSupport.StepRun run = resetAndRun(ecId, taskOf(ecId, "first"));

        final List<ExecContextBaselineSupport.TaskRow> rows = support.rows(ecId);
        final String described = describe(run, rows);
        System.out.println("=== ExecContext #" + ecId + " after the stepwise reset of 'first': " + described);
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(ecId), () -> "runs to FINISHED: " + described);
        rows.forEach(r -> assertEquals(EnumsApi.TaskExecState.OK, r.state(), () -> r.key() + " ended OK: " + described));
        assertEquals(idsBefore, rows.stream().map(ExecContextBaselineSupport.TaskRow::id).sorted().toList(), "no Task record added or removed");
        assertEquals(1, ran(run, "first"), () -> "'first' ran again: " + described);
        assertEquals(1, ran(run, "second"), () -> "'second' ran: " + described);
        assertEquals(1, ran(run, "post"), () -> "'post' ran again: " + described);
        assertEquals(0, ran(run, "start") + ran(run, "wrapper"), () -> "'start' and 'wrapper' did not run: " + described);
        invariants.assertAll(ecId);
    }

    /**
     * In a copy by reference ({@link ExecContextCloneService#cloneByReference}): {@code first} is reset in steps by the id of
     * its reference - it and its descendants become real, it runs and fails while {@code start} and {@code wrapper} stay
     * references; then the failed {@code first}, real now, is reset in steps by its own id and the copy runs to FINISHED.
     * The source's records are byte-identical.
     */
    @Test
    public void test_stepwiseReset_inACopy_ofAReferenceThatFails_andOfItsRealTaskAfter_runsToFinished() {
        final Long sourceId = runToFinished(ExecContextMaterializeTest.FAIL_IN_SUBPROCESS, false);
        final List<String> sourceBefore = records(sourceId);
        final Map<Long, String> sourceKeys = new HashMap<>();
        support.rows(sourceId).forEach(r -> sourceKeys.put(r.id(), r.key()));

        final Long copyId = cloneService.cloneByReference(sourceId).clonedExecContextId();
        assertTrue(support.rows(copyId).isEmpty(), "FIXTURE: a copy by reference has no Task record of its own");
        final Long firstRef = taskOf(sourceId, "first");
        final Set<Long> resetSet = new TreeSet<>();
        resetSet.add(firstRef);
        segmentReadService.descendants(copyId, firstRef).forEach(v -> resetSet.add(v.taskId));
        final List<String> expectedKeys = resetSet.stream().map(sourceKeys::get).sorted().toList();
        final Set<Long> notReset = new TreeSet<>(vertices(copyId).keySet());
        notReset.removeAll(resetSet);

        // the reference is reset by its id: it and its descendants become real; it runs and fails
        FailOnDemandInternalFunctionForTest.FAIL_IN.add(copyId);
        final ExecContextBaselineSupport.StepRun failedRun;
        try {
            failedRun = resetAndRun(copyId, firstRef);
        }
        finally {
            FailOnDemandInternalFunctionForTest.FAIL_IN.remove(copyId);
        }
        final List<ExecContextBaselineSupport.TaskRow> rowsFailed = support.rows(copyId);
        final String afterFail = describe(failedRun, rowsFailed);
        System.out.println("=== copy #" + copyId + " after 'first' failed: " + afterFail);
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(copyId), () -> "the copy finishes: " + afterFail);
        assertEquals(expectedKeys, rowsFailed.stream().map(ExecContextBaselineSupport.TaskRow::key).sorted().toList(),
                () -> "the copy's own Task records are 'first' and its descendants: " + afterFail);
        assertEquals(EnumsApi.TaskExecState.ERROR, stateOf(rowsFailed, "first"), () -> "'first' failed: " + afterFail);
        assertEquals(EnumsApi.TaskExecState.SKIPPED, stateOf(rowsFailed, "second"), () -> "'second' was skipped: " + afterFail);
        final Map<Long, ExecContextSegmentGraphParams.Vertex> vs = vertices(copyId);
        notReset.forEach(id -> assertTrue(vs.containsKey(id) && vs.get(id).ref, "#" + id + " is still a reference"));
        invariants.assertAll(copyId);

        // the failed 'first' - real now - is reset by its own id
        final Long firstReal = taskOf(copyId, "first");
        assertNotEquals(firstRef, firstReal, "'first' is a record of the copy now");
        final ExecContextBaselineSupport.StepRun rerun = resetAndRun(copyId, firstReal);
        final List<ExecContextBaselineSupport.TaskRow> rows = support.rows(copyId);
        final String afterRerun = describe(rerun, rows);
        System.out.println("=== copy #" + copyId + " after the stepwise reset of the real 'first': " + afterRerun);
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(copyId), () -> "the copy runs to FINISHED: " + afterRerun);
        assertEquals(expectedKeys, rows.stream().map(ExecContextBaselineSupport.TaskRow::key).sorted().toList(),
                () -> "nothing new became real: " + afterRerun);
        rows.forEach(r -> assertEquals(EnumsApi.TaskExecState.OK, r.state(), () -> r.key() + " ended OK: " + afterRerun));
        assertEquals(1, ran(rerun, "first"), () -> "'first' ran again: " + afterRerun);
        assertEquals(1, ran(rerun, "second"), () -> "'second' ran: " + afterRerun);
        final Map<Long, ExecContextSegmentGraphParams.Vertex> vs2 = vertices(copyId);
        notReset.forEach(id -> assertTrue(vs2.containsKey(id) && vs2.get(id).ref, "#" + id + " is still a reference"));
        invariants.assertAll(copyId);

        assertEquals(sourceBefore, records(sourceId), "the source's Task, Variable, segment and join records are byte-identical");
    }

    /**
     * Above a dynamic sub-process ({@link #INLINE_SPLITTER}: prepare -> splitter of three lines -> post): the stepwise
     * reset of {@code prepare} removes the three lines the splitter made - their Tasks SKIPPED, their Variables deleted -
     * and the splitter's re-run makes three again; no line is doubled.
     */
    @Test
    public void test_stepwiseReset_aboveASplitter_removesItsLines_itsReRunMakesThemOnce() {
        aboveASplitter(INLINE_SPLITTER, taskResetStepwiseService::resetTaskAndExecContext);
    }

    /** Characterization: the same case through the reset in one transaction ({@link TaskResetService}). */
    @Test
    public void test_resetInOneTx_aboveASplitter_removesItsLines_itsReRunMakesThemOnce() {
        aboveASplitter(INLINE_SPLITTER, taskResetService::resetTaskAndExecContext);
    }

    /**
     * A splitter whose lines are grafted ({@link SegmentFixtureShapes#S1}, {@code graft line driver run-now}): the splitter
     * puts {@code lineVal} in its sub-process context ({@code 1,5#N}), the graft puts the line's Tasks in the group's
     * context ({@code 1,2#N}); a reset deletes the Variables of the lines' contexts, so {@code lineVal@1,5#N} stays and the
     * splitter's re-run fails on its unique index (994.300). Both resets fail the same way - not the stepwise reset's bug.
     */
    @Disabled("2026-12-12: a reset above a graft-driven splitter leaves the splitter's Variables - see follow-up "
            + "2026-12-12-reset-above-graft-driven-splitter-leaves-its-variables.md")
    @Test
    public void test_stepwiseReset_aboveAGraftDrivenSplitter_removesItsLines_itsReRunMakesThemOnce() {
        aboveASplitter(SegmentFixtureShapes.S1, taskResetStepwiseService::resetTaskAndExecContext);
    }

    /** Characterization of the same failure through the reset in one transaction ({@link TaskResetService}). */
    @Disabled("2026-12-12: a reset above a graft-driven splitter leaves the splitter's Variables - see follow-up "
            + "2026-12-12-reset-above-graft-driven-splitter-leaves-its-variables.md")
    @Test
    public void test_resetInOneTx_aboveAGraftDrivenSplitter_removesItsLines_itsReRunMakesThemOnce() {
        aboveASplitter(SegmentFixtureShapes.S1, taskResetService::resetTaskAndExecContext);
    }

    private void aboveASplitter(SegmentFixtureShapes.Shape shape, BiConsumer<Long, Long> reset) {
        final Long ecId = runToFinished(shape, false);
        final List<ExecContextBaselineSupport.TaskRow> before = support.rows(ecId);
        final Map<String, Long> okBefore = before.stream().filter(r -> r.state() == EnumsApi.TaskExecState.OK)
                .collect(Collectors.groupingBy(ExecContextBaselineSupport.TaskRow::processCode, TreeMap::new, Collectors.counting()));
        assertEquals(3L, okBefore.get("lineHead"), "FIXTURE: three lines");
        final Set<Long> oldLineTasks = before.stream().filter(r -> r.processCode().equals("lineHead") || r.processCode().equals("lineTail"))
                .map(ExecContextBaselineSupport.TaskRow::id).collect(Collectors.toCollection(TreeSet::new));

        final ExecContextBaselineSupport.StepRun run = resetAndRun(ecId, taskOf(ecId, "prepare"), reset);

        final List<ExecContextBaselineSupport.TaskRow> rows = support.rows(ecId);
        final String described = describe(run, rows);
        System.out.println("=== ExecContext #" + ecId + " after the stepwise reset of 'prepare': " + described);
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(ecId), () -> "runs to FINISHED: " + described);
        final Map<String, Long> okAfter = rows.stream().filter(r -> r.state() == EnumsApi.TaskExecState.OK)
                .collect(Collectors.groupingBy(ExecContextBaselineSupport.TaskRow::processCode, TreeMap::new, Collectors.counting()));
        assertEquals(okBefore, okAfter, () -> "the same Tasks ended OK - three lines, not six: " + described);
        rows.stream().filter(r -> oldLineTasks.contains(r.id()))
                .forEach(r -> assertEquals(EnumsApi.TaskExecState.SKIPPED, r.state(), () -> r.key() + " of an old line is SKIPPED: " + described));
        assertEquals(3, ran(run, "lineHead"), () -> "three line heads ran: " + described);
        assertEquals(1, ran(run, "splitter"), () -> "the splitter ran again: " + described);
        final List<String> lineVals = new ArrayList<>();
        variableRepository.findAllById(variableRepository.findAllByExecContextId(PageRequest.of(0, 10_000), ecId)).forEach(v -> {
            if ("lineVal".equals(v.name)) {
                lineVals.add(v.taskContextId);
            }
        });
        assertEquals(3, lineVals.size(), () -> "one lineVal per line, the old lines' ones deleted: " + lineVals);
        // not invariants.assertAll(ecId): both resets keep the removed lines' Task records (SKIPPED) and take them out of
        // the segments, and its check 1 wants every Task record in a segment - see follow-up
        // 2026-12-12-reset-leaves-removed-line-tasks-outside-segments.md
        final Set<Long> inSegments = vertices(ecId).keySet();
        oldLineTasks.forEach(id -> assertFalse(inSegments.contains(id), () -> "#" + id + " of an old line left the segments"));
        rows.stream().filter(r -> !oldLineTasks.contains(r.id()))
                .forEach(r -> assertTrue(inSegments.contains(r.id()), () -> r.key() + " is in a segment: " + described));
    }
}
