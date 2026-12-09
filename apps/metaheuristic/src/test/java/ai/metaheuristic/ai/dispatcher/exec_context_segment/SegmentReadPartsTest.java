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
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeInitService;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 076-ANALYSIS-SEGMENT-READS: the reads that take one part of the segments give what the whole-ExecContext reads gave, on
 * shape S6 run to FINISHED (forks nested three levels, 1 + 2 + 4 + 8 segments).
 *
 * <ul>
 *   <li>{@code lines} and {@code states} are the two halves of {@code snapshot} (§ 4.1).</li>
 *   <li>The variable-init context scope of every Task ({@code parentLineCtxs}) equals what the algorithm over every line
 *       gave (041 Phase 10, computed here from the snapshot); through a view, the walk reads only the graph records of the
 *       segments holding the Task's line, its parents' lines and its ancestors' lines (§ 4.2).</li>
 *   <li>The descendants of every Task from one {@code LineGraph} equal the ones over every line (§ 4.3).</li>
 * </ul>
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class SegmentReadPartsTest extends PreparingSourceCode {

    @Autowired private PreparingSourceCodeInitService preparingSourceCodeInitService;
    @Autowired private ExecContextBaselineSupport support;
    @Autowired private ExecContextSegmentReadService segmentReadService;
    @Autowired private ExecContextSegmentTxService segmentTxService;
    @Autowired private ExecContextSegmentPartTxService partTxService;
    @Autowired private ExecContextSegmentRepository segmentRepository;
    @Autowired private TaskRepository taskRepository;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://segment-baseline-s6", EnumsApi.SourceCodeLang.mhsc, SegmentFixtureShapes.S6.mhsc());
    }

    private Long runS6ToFinished() {
        final SegmentFixtureShapes.Shape shape = SegmentFixtureShapes.S6;
        final PreparingData.PreparingSourceCodeData data =
                preparingSourceCodeInitService.beforePreparingSourceCode(shape.mhsc(), EnumsApi.SourceCodeLang.mhsc);
        final ExecContextBaselineSupport.StepRun run = support.runStepByStep(() -> {
            final ExecContextImpl ec = support.createAndStart(data, shape.items());
            setExecContextForTest(ec);
            return ec.id;
        }, 80);
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(run.execContextId()), "S6 must reach FINISHED");
        return run.execContextId();
    }

    private TaskParamsYaml paramsOf(Long taskId) {
        final TaskImpl t = taskRepository.findByIdReadOnly(taskId);
        assertNotNull(t, "Task #" + taskId);
        return t.getTaskParamsYaml();
    }

    /** The scope as TaskVariableInitTxService computed it before (041 Phase 10): every line, then the walk over them. */
    private static ExecContextSegmentReadService.ParentLineCtxs scopeOverEveryLine(List<SegmentData.Line> lines, Collection<Long> parentTaskIds) {
        final SegmentStates.Adjacency adj = SegmentStates.Adjacency.of(lines);
        final Set<String> set = new HashSet<>();
        for (Long parentTaskId : parentTaskIds) {
            final SegmentData.Line parentLine = adj.index().lineOfTask().get(parentTaskId);
            if (parentLine == null) {
                return new ExecContextSegmentReadService.ParentLineCtxs(Set.of(), parentTaskId);
            }
            set.add(parentLine.ctx());
            for (Long ancestor : SegmentStates.ancestors(adj, parentTaskId)) {
                set.add(adj.index().lineOf(ancestor).ctx());
            }
        }
        return new ExecContextSegmentReadService.ParentLineCtxs(set, null);
    }

    private static List<String> described(List<ExecContextData.TaskVertex> vertices) {
        return vertices.stream().map(v -> v.taskId + "@" + v.taskContextId + "[" + v.tag + "]").toList();
    }

    @Test
    public void test_S6_linesAndStates_areTheSnapshotHalves() {
        final Long ecId = runS6ToFinished();
        final ExecContextSegmentReadService.Snapshot snapshot = segmentReadService.snapshot(ecId);
        assertFalse(snapshot.lines().isEmpty(), "S6 has lines");
        assertEquals(snapshot.lines(), segmentReadService.lines(ecId), "lines = the lines of the snapshot");
        assertEquals(snapshot.states(), segmentReadService.states(ecId), "states = the states of the snapshot");
        assertTrue(segmentReadService.hasSegments(ecId), "S6 has segments");
        assertFalse(segmentReadService.hasSegments(-1L), "no ExecContext #-1");
        assertNull(segmentReadService.parentLineCtxs(-1L, 1L, "1", List.of()), "no scope without a line");
    }

    @Test
    public void test_S6_parentLineCtxs_equalTheScopeOverEveryLine_andReadOnlyTheWayUp() {
        final Long ecId = runS6ToFinished();
        final List<SegmentData.Line> lines = segmentReadService.snapshot(ecId).lines();
        final SegmentStates.Adjacency adj = SegmentStates.Adjacency.of(lines);
        final int segmentCount = segmentRepository.findIdsByExecContextId(ecId).size();
        assertEquals(1 + 2 + 4 + 8, segmentCount, "S6: the root segment and one per grafted line on three levels");

        int checked = 0;
        int fewestRead = Integer.MAX_VALUE;
        for (SegmentData.Line line : lines) {
            for (SegmentData.Vertex v : line.tasks()) {
                final Long taskId = v.taskId();
                final TaskParamsYaml tpy = paramsOf(taskId);
                final String ctx = tpy.task.taskContextId;
                final List<Long> parents = Objects.requireNonNull(tpy.task.init, "init of #" + taskId).parentTaskIds;
                final ExecContextSegmentReadService.ParentLineCtxs expected = scopeOverEveryLine(lines, parents);
                assertNull(expected.missingParent(), "every parent of #" + taskId + " is in a line");

                assertEquals(expected, segmentReadService.parentLineCtxs(ecId, taskId, ctx, parents), "scope of #" + taskId);

                final Set<Long> graphRead = new HashSet<>();
                final SegmentLineView view = new SegmentLineView(ecId,
                        c -> segmentTxService.findSegmentOfCtx(ecId, c),
                        segmentId -> {
                            graphRead.add(segmentId);
                            return partTxService.graph(segmentId);
                        },
                        id -> {
                            final TaskImpl t = taskRepository.findByIdReadOnly(id);
                            if (t == null) {
                                throw new IllegalStateException("Task #" + id + " not found");
                            }
                            return t.getTaskParamsYaml().task.taskContextId;
                        },
                        fork -> segmentRepository.findByExecContextIdAndForkTaskId(ecId, fork));
                assertEquals(expected, ExecContextSegmentReadService.parentLineCtxs(view, taskId, ctx, parents), "scope of #" + taskId + " through a view");

                final Set<String> neededCtxs = new TreeSet<>();
                neededCtxs.add(line.ctx());
                for (Long p : parents) {
                    neededCtxs.add(adj.index().lineOf(p).ctx());
                    SegmentStates.ancestors(adj, p).forEach(a -> neededCtxs.add(adj.index().lineOf(a).ctx()));
                }
                final Set<Long> needed = new TreeSet<>();
                neededCtxs.forEach(c -> needed.add(Objects.requireNonNull(segmentTxService.findSegmentOfCtx(ecId, c), "segment of " + c).id));
                final Set<Long> extra = new TreeSet<>(graphRead);
                extra.removeAll(needed);
                assertTrue(extra.isEmpty(), "#" + taskId + " (ctx " + ctx + "): graph records of segments holding none of its lines: " + extra);
                fewestRead = Math.min(fewestRead, graphRead.size());
                checked++;
            }
        }
        assertTrue(checked > 0, "no Task checked");
        assertTrue(fewestRead < segmentCount, "every Task read every graph record (" + segmentCount + ")");

        final Long anyTask = lines.getFirst().head().taskId();
        assertEquals(Long.valueOf(-1L), segmentReadService.parentLineCtxs(ecId, anyTask, "1", List.of(-1L)).missingParent(),
                "a parent in no line is reported");
    }

    @Test
    public void test_S6_lineGraph_descendants_equalTheOnesOverEveryLine() {
        final Long ecId = runS6ToFinished();
        final List<SegmentData.Line> lines = segmentReadService.snapshot(ecId).lines();
        final SegmentStates.Adjacency adj = SegmentStates.Adjacency.of(lines);
        final ExecContextSegmentReadService.LineGraph lineGraph = segmentReadService.lineGraph(ecId);

        int checked = 0;
        for (SegmentData.Line line : lines) {
            for (SegmentData.Vertex v : line.tasks()) {
                final Long taskId = v.taskId();
                final List<String> expected = new ArrayList<>();
                for (Long id : SegmentStates.descendants(adj, taskId)) {
                    expected.add(id + "@" + adj.index().lineOf(id).ctx() + "[" + adj.vertices().get(id).tag() + "]");
                }
                assertEquals(expected, described(lineGraph.descendants(taskId)), "descendants of #" + taskId + " from one line graph");
                assertEquals(expected, described(segmentReadService.descendants(ecId, taskId)), "descendants of #" + taskId);
                checked++;
            }
        }
        assertTrue(checked > 0, "no Task checked");
        assertEquals(List.of(), ExecContextSegmentReadService.LineGraph.of(List.of()).descendants(1L), "no descendants without a line");
    }
}
