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
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskResetService;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeInitService;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentParams;
import ai.metaheuristic.api.EnumsApi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN Phase 12, decision 2.1.11: a reset of a Task in the middle of a line of one
 * splitter, while another splitter of the same context lies downstream and has not run yet.
 *
 * <p>The shape is {@link SegmentFixtureShapes#TWO_SPLITTERS} (NRVV's RECOVERY flow in miniature). The run is stopped -
 * under the suspended internal-task queue - at the first point where a {@code cMid} has finished; there {@code split} has
 * not run and its lines do not exist, and the rest of that {@code cMid}'s line ({@code cTail}) is still to run. That
 * {@code cMid} is reset, and the run goes on to a finished state.
 *
 * <p>The known {@code 994.300} defect - a second splitter that already ran - is out of this case.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class TaskResetInsideFanOutLineTest extends PreparingSourceCode {

    @Autowired private PreparingSourceCodeInitService preparingSourceCodeInitService;
    @Autowired private ExecContextBaselineSupport support;
    @Autowired private TaskResetService taskResetService;
    @Autowired private ExecContextSegmentRepository segmentRepository;
    // 076 Phase 4: a segment's lines are read from its graph record
    @Autowired private ExecContextSegmentPartTxService partTxService;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://segment-two-splitters", EnumsApi.SourceCodeLang.mhsc, SegmentFixtureShapes.TWO_SPLITTERS.mhsc());
    }

    /** The Task ids of the line {@code ctx}, in chain order, from the segments. */
    private List<Long> lineTaskIds(Long ecId, String ctx) {
        for (Long id : segmentRepository.findIdsByExecContextId(ecId)) {
            final ExecContextSegment s = segmentRepository.findById(id).orElseThrow();
            for (ExecContextSegmentGraphParams.Line line : partTxService.graph(s.id).getExecContextSegmentGraphParams().lines) {
                if (ctx.equals(line.ctx)) {
                    return line.tasks.stream().map(v -> v.taskId).toList();
                }
            }
        }
        return List.of();
    }

    private static String messages(Throwable th) {
        final StringBuilder sb = new StringBuilder();
        for (Throwable t = th; t != null; t = t.getCause()) {
            sb.append(t.getClass().getSimpleName()).append(": ").append(t.getMessage()).append(" | ");
        }
        return sb.toString();
    }

    private static long handedOut(ExecContextBaselineSupport.StepRun run, String key) {
        return run.steps().stream().flatMap(List::stream).filter(key::equals).count();
    }

    @Test
    public void test_resetOfAMidLineTask_ofAnEarlierSplittersLine_beforeTheLaterSplitterRan() {
        final PreparingData.PreparingSourceCodeData data =
                preparingSourceCodeInitService.beforePreparingSourceCode(SegmentFixtureShapes.TWO_SPLITTERS.mhsc(), EnumsApi.SourceCodeLang.mhsc);
        final AtomicReference<Long> resetTaskId = new AtomicReference<>();
        final AtomicReference<String> resetCtx = new AtomicReference<>();
        final AtomicReference<List<Long>> lineBefore = new AtomicReference<>();
        final AtomicReference<Throwable> refused = new AtomicReference<>();

        final ExecContextBaselineSupport.StepRun run = support.runStepByStep(() -> {
                    final ExecContextImpl ec = support.createAndStart(data, SegmentFixtureShapes.TWO_SPLITTERS.items());
                    setExecContextForTest(ec);
                    return ec.id;
                },
                ecId -> support.rows(ecId).stream().anyMatch(r -> "cMid".equals(r.processCode()) && r.state() == EnumsApi.TaskExecState.OK),
                ecId -> {
                    final List<ExecContextBaselineSupport.TaskRow> rows = support.rows(ecId);
                    final String described = ExecContextBaselineSupport.describeRows(rows);
                    assertTrue(rows.stream().filter(r -> "split".equals(r.processCode())).noneMatch(ExecContextBaselineSupport.TaskRow::isFinished),
                            "PHASE #1: split has not run yet:\n" + described);
                    assertTrue(rows.stream().noneMatch(r -> "rHead".equals(r.processCode())), "PHASE #1: split's lines do not exist yet:\n" + described);
                    final ExecContextBaselineSupport.TaskRow cMid = rows.stream()
                            .filter(r -> "cMid".equals(r.processCode()) && r.state() == EnumsApi.TaskExecState.OK).findFirst().orElseThrow();
                    assertTrue(rows.stream().filter(r -> "cTail".equals(r.processCode()) && r.ctx().equals(cMid.ctx()))
                                    .noneMatch(ExecContextBaselineSupport.TaskRow::isFinished),
                            "PHASE #1: the rest of cMid's line is still to run:\n" + described);
                    resetTaskId.set(cMid.id());
                    resetCtx.set(cMid.ctx());
                    lineBefore.set(lineTaskIds(ecId, cMid.ctx()));
                    try {
                        taskResetService.resetTaskAndExecContext(ecId, cMid.id());
                    }
                    catch (Throwable th) {
                        refused.set(th);
                    }
                }, 100);

        assertNotNull(resetTaskId.get(), "PHASE #1: the run must reach a finished cMid with split still to run");
        assertEquals(3, lineBefore.get().size(), "PHASE #1: cMid's line is cHead, cMid, cTail: " + lineBefore.get());

        // CT Green-1: the reset is refused - the rest of cMid's own line is a child of split's context, so it is selected
        // for removal with split's (future) lines, and removeLines refuses to remove a line in part
        // assertNotNull(refused.get(), "CT Green-1: the reset is refused");
        // assertTrue(messages(refused.get()).contains("01.913.150"), "CT Green-1: refused with 01.913.150, got: " + messages(refused.get()));
        // 072 Phase 12 (decision 2.1.11): only what lies below split is its lines' - the rest of cMid's line is above split
        assertNull(refused.get(), () -> "the reset must succeed, got: " + messages(refused.get()));

        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(run.execContextId()),
                "the ExecContext runs to FINISHED, steps:\n" + ExecContextBaselineSupport.describeSteps(run.steps()));

        // the line stays whole, and the reset Task and the rest of its line ran again
        final String ctx = resetCtx.get();
        assertEquals(lineBefore.get(), lineTaskIds(run.execContextId(), ctx), "the line " + ctx + " stays whole - the same Tasks");
        final String steps = ExecContextBaselineSupport.describeSteps(run.steps());
        assertEquals(1, handedOut(run, "cHead@" + ctx), "cHead ran once - it is above the reset Task:\n" + steps);
        assertEquals(2, handedOut(run, "cMid@" + ctx), "cMid ran again after its reset:\n" + steps);
        assertEquals(1, handedOut(run, "cTail@" + ctx), "cTail ran once - after the reset, the line whole:\n" + steps);
        final List<ExecContextBaselineSupport.TaskRow> lineRows = new ArrayList<>(support.rows(run.execContextId()).stream()
                .filter(r -> ctx.equals(r.ctx())).toList());
        assertTrue(lineRows.stream().allMatch(r -> r.state() == EnumsApi.TaskExecState.OK),
                "every Task of the line ended OK:\n" + ExecContextBaselineSupport.describeRows(lineRows));
        assertTrue(support.rows(run.execContextId()).stream().anyMatch(r -> "rTail".equals(r.processCode()) && r.state() == EnumsApi.TaskExecState.OK),
                "split ran after the reset and its lines finished");
    }
}
