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
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCloneService;
import ai.metaheuristic.ai.dispatcher.exec_context_graph.ExecContextGraftService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentGraphRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentTaskStateRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentVariableStateRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskResetService;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeInitService;
import ai.metaheuristic.api.EnumsApi;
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
 * Phase 3 of 076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN: the segment's lifecycle carries its three part records (decision
 * 2.2.2). After top-level production, a graft, a clone, a reset that removes lines and a chunked deletion, every segment
 * of the ExecContext has exactly one record in each part table, no part record exists without its segment, and after
 * the deletion no record of the ExecContext is left in any of the four tables.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class SegmentPartRowsTest extends PreparingSourceCode {

    private static final int BOUND = 2;

    @Autowired private PreparingSourceCodeInitService preparingSourceCodeInitService;
    @Autowired private ExecContextBaselineSupport support;
    @Autowired private SegmentInvariantAsserts invariants;
    @Autowired private ExecContextGraftService execContextGraftService;
    @Autowired private ExecContextCloneService cloneService;
    @Autowired private TaskResetService taskResetService;
    @Autowired private ExecContextChunkedDeletionTxService deletionTxService;
    @Autowired private ExecContextRepository execContextRepository;
    @Autowired private ExecContextSegmentRepository segmentRepository;
    @Autowired private ExecContextSegmentGraphRepository graphRepository;
    @Autowired private ExecContextSegmentTaskStateRepository taskStateRepository;
    @Autowired private ExecContextSegmentVariableStateRepository variableStateRepository;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://segment-baseline-s1", EnumsApi.SourceCodeLang.mhsc, SegmentFixtureShapes.S1.mhsc());
    }

    private Long runToFinished(String items) {
        final PreparingData.PreparingSourceCodeData data =
                preparingSourceCodeInitService.beforePreparingSourceCode(SegmentFixtureShapes.S1.mhsc(), EnumsApi.SourceCodeLang.mhsc);
        final ExecContextBaselineSupport.StepRun run = support.runStepByStep(() -> {
            final ExecContextImpl ec = support.createAndStart(data, items);
            setExecContextForTest(ec);
            return ec.id;
        }, 80);
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(run.execContextId()), "FIXTURE: S1 must reach FINISHED");
        return run.execContextId();
    }

    private Long taskId(Long ecId, String processCode, String ctx) {
        return support.rows(ecId).stream().filter(r -> r.processCode().equals(processCode) && r.ctx().equals(ctx))
                .findFirst().orElseThrow(() -> new AssertionError("no Task " + processCode + "@" + ctx)).id();
    }

    private List<ExecContextSegment> segments(Long ecId) {
        final List<ExecContextSegment> out = new ArrayList<>();
        segmentRepository.findAllById(segmentRepository.findIdsByExecContextId(ecId)).forEach(out::add);
        return out;
    }

    /** Counts of the four tables for one ExecContext: segment, graph, task state, variable state. */
    private List<Long> counts(Long ecId) {
        return List.of(segmentRepository.countByExecContextId(ecId), graphRepository.countByExecContextId(ecId),
                taskStateRepository.countByExecContextId(ecId), variableStateRepository.countByExecContextId(ecId));
    }

    private void assertParts(String phase, Long ecId, long expectedSegments) {
        final List<ExecContextSegment> segments = segments(ecId);
        assertEquals(expectedSegments, segments.size(), phase + ": segments of ExecContext #" + ecId);
        invariants.assertPartRecords(ecId, segments);
        assertEquals(List.of(expectedSegments, expectedSegments, expectedSegments, expectedSegments), counts(ecId),
                phase + ": one record of each part per segment, ExecContext #" + ecId);
    }

    private void deleteChunked(Long ecId) {
        execContextRepository.deleteById(ecId);
        int steps = 0;
        while (deletionTxService.deleteStep(ecId, BOUND, ExecContextChunkedDeletionTxService.ALL) != null) {
            assertTrue(++steps < 10_000, "the deletion must end");
            final List<ExecContextSegment> left = segments(ecId);
            invariants.assertPartRecords(ecId, left);
        }
        assertEquals(List.of(0L, 0L, 0L, 0L), counts(ecId), "nothing of ExecContext #" + ecId + " is left in the four tables");
    }

    @Test
    public void test_production_clone_resetRemovingLines_chunkedDeletion_everySegmentKeepsItsThreeParts() {
        // top-level production and the splitter's three grafted lines
        final Long ecId = runToFinished("L1\nL2\nL3");
        assertParts("PRODUCTION", ecId, 4L);
        invariants.assertAll(ecId);

        // a clone by reference copies every segment with its three parts
        final Long copyId = cloneService.cloneByReference(ecId).clonedExecContextId();
        assertParts("CLONE", copyId, 4L);
        invariants.assertAll(copyId);

        // a reset of a Task above the splitter removes the splitter's grafted lines (TaskResetTxService deletes the lines of
        // a dynamic-subprocess DESCENDANT; the reset Task itself keeps its lines) - their segments go, and their part records
        final Set<Long> lineSegmentIds = new TreeSet<>();
        segments(ecId).stream().filter(s -> s.forkTaskId != null).forEach(s -> lineSegmentIds.add(s.id));
        assertEquals(3, lineSegmentIds.size(), "FIXTURE: one segment per grafted line");
        taskResetService.resetTaskAndExecContext(ecId, taskId(ecId, "prepare", "1"));
        for (Long removed : lineSegmentIds) {
            assertFalse(segmentRepository.existsById(removed), "RESET: segment #" + removed + " of a removed line is deleted");
            assertNull(graphRepository.findByExecContextSegmentId(removed), "RESET: the graph record of removed segment #" + removed);
            assertNull(taskStateRepository.findByExecContextSegmentId(removed), "RESET: the task-state record of removed segment #" + removed);
            assertNull(variableStateRepository.findByExecContextSegmentId(removed), "RESET: the variable-state record of removed segment #" + removed);
        }
        invariants.assertPartRecords(ecId, segments(ecId));

        // chunked deletion of both: nothing left in any of the four tables, at every step no part record without its segment
        deleteChunked(copyId);
        deleteChunked(ecId);
    }

    @Test
    public void test_graft_newSegmentHasItsThreeParts() {
        final PreparingData.PreparingSourceCodeData data =
                preparingSourceCodeInitService.beforePreparingSourceCode(SegmentFixtureShapes.S1.mhsc(), EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl ec = support.createAndStart(data, SegmentFixtureShapes.S1.items());
        setExecContextForTest(ec);
        final long before = segmentRepository.countByExecContextId(ec.id);
        assertParts("PRODUCTION", ec.id, before);

        final ExecContextGraftService.GraftResult gr = execContextGraftService.attachGroup(ec.id, taskId(ec.id, "splitter", "1"),
                new ExecContextGraftService.GroupRef("line"), List.of(), List.of(), ExecContextGraftService.Driver.PLACE_NOW, "mh.nop");

        assertParts("GRAFT", ec.id, before + 1);
        final ExecContextSegment grafted = segmentRepository.findByExecContextIdAndLineCtxId(ec.id, gr.lineCtxId());
        assertNotNull(grafted, "the grafted line has its own segment");
        assertNotNull(graphRepository.findByExecContextSegmentId(grafted.id), "GRAFT: the new segment's graph record");
        assertNotNull(taskStateRepository.findByExecContextSegmentId(grafted.id), "GRAFT: the new segment's task-state record");
        assertNotNull(variableStateRepository.findByExecContextSegmentId(grafted.id), "GRAFT: the new segment's variable-state record");
        invariants.assertAll(ec.id);
    }
}
