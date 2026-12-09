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

package ai.metaheuristic.ai.dispatcher.exec_context_graph;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.DispatcherContext;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCloneService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextAnchor;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextAnchorService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.test.tx.TxSupportForTestingService;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.CommonConsts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN, Phase 4: MH writes the anchor a process declares on its Task's segment entry,
 * a graft returns the anchor of its reset-point Task, and the anchor resolves in a clone to the clone's Task.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecContextAnchorResolveTest extends PreparingSourceCode {

    private static final String MHSC = """
            source "test-anchor-resolve-1.0" {
                group g reset-point head {
                    head := internal mh.nop { anchor reset }
                }
                group h reset-point head2 {
                    head2 := internal mh.nop { }
                }
                start := internal mh.nop { anchor entry }
                after := internal mh.nop { }
            }
            """;

    @Autowired private TxSupportForTestingService txSupportForTestingService;
    @Autowired private ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService segmentReadService;
    @Autowired private ExecContextCache execContextCache;
    @Autowired private ExecContextGraftService execContextGraftService;
    @Autowired private ExecContextCloneService cloneService;
    @Autowired private ExecContextAnchorService anchorService;
    @Autowired private TaskRepository taskRepository;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://test-anchor-resolve", EnumsApi.SourceCodeLang.mhsc, MHSC);
    }

    private Long produceWithoutStarting() {
        DispatcherContext context = new DispatcherContext(getAccount(), getCompany());
        ExecContextCreatorService.ExecContextCreationResult result =
                txSupportForTestingService.createExecContext(getSourceCode(), context.asUserExecContext());
        setExecContextForTest(result.execContext);
        final Long ecId = getExecContextForTest().id;
        ExecContextSyncService.getWithSyncVoid(ecId, () ->
                // 076 Phase 7: the graph and task-state records of every segment; was the ExecContext-keyed graph and task-state locks
                SegmentLocks.withLocksVoid(segmentReadService.partRecordIdsOfExecContext(ecId, SegmentLocks.PARTS_GRAPH_AND_TASK_STATE), () ->
                                txSupportForTestingService.produceTasksWithoutStarting(getSourceCode(), ecId)));
        setExecContextForTest(Objects.requireNonNull(execContextCache.findById(ecId, true)));
        return ecId;
    }

    private Long taskOf(Long ecId, String processCode) {
        for (TaskImpl t : taskRepository.findByExecContextIdReadOnly(ecId)) {
            if (processCode.equals(t.getTaskParamsYaml().task.processCode)) {
                return t.id;
            }
        }
        throw new AssertionError("no Task of process " + processCode + " in ExecContext #" + ecId);
    }

    @Test
    public void test_anchors_writtenResolvedAndKeptByClone() {
        final Long ecId = produceWithoutStarting();
        final Long startTaskId = taskOf(ecId, "start");

        // a top-level process with `anchor entry`: its Task's entry carries it
        final ExecContextAnchor entry = new ExecContextAnchor(CommonConsts.TOP_LEVEL_CONTEXT_ID, "entry");
        assertEquals(startTaskId, anchorService.resolveTaskId(ecId, entry));
        assertEquals(entry, anchorService.anchorOf(ecId, startTaskId));
        assertNull(anchorService.anchorOf(ecId, taskOf(ecId, "after")), "a process without 'anchor' gives its Task none");

        // a graft of a group whose reset-point process declares `anchor reset`
        ExecContextGraftService.GraftResult g = execContextGraftService.attachGroup(
                ecId, startTaskId, new ExecContextGraftService.GroupRef("g"), List.of(), List.of(),
                ExecContextGraftService.Driver.PLACE_NOW, "mh.nop");
        assertNotNull(g.resetPointTaskId());
        assertNotNull(g.resetPointAnchor(), "the reset-point process declares 'anchor reset'");
        assertEquals("reset", g.resetPointAnchor().name());
        assertEquals(g.lineCtxId(), g.resetPointAnchor().lineCtxId());
        assertEquals(g.resetPointTaskId(), anchorService.resolveTaskId(ecId, g.resetPointAnchor()));

        // a graft of a group whose reset-point process declares none
        ExecContextGraftService.GraftResult h = execContextGraftService.attachGroup(
                ecId, startTaskId, new ExecContextGraftService.GroupRef("h"), List.of(), List.of(),
                ExecContextGraftService.Driver.PLACE_NOW, "mh.nop");
        assertNotNull(h.resetPointTaskId());
        assertNull(h.resetPointAnchor(), "a group's reset-point implies no anchor");

        // the current (copying) clone: the same anchor value resolves to the clone's Task
        // 072 Phase 15: was the copying clone - the anchor resolved to the clone's own Task row:
        // ExecContextCloneService.CloneResult r = cloneService.cloneExecContext(ecId);
        // assertNotEquals(ecId, r.clonedExecContextId());
        // final Long cloned = r.taskIdMap().get(g.resetPointTaskId());
        // assertNotNull(cloned);
        // assertEquals(cloned, anchorService.resolveTaskId(r.clonedExecContextId(), g.resetPointAnchor()),
        //         "the anchor is the same value in the clone and resolves to the clone's Task");
        // assertEquals(r.taskIdMap().get(startTaskId), anchorService.resolveTaskId(r.clonedExecContextId(), entry));
        // a copy by reference: the same anchor value resolves to the same Task id - a reference to the source's record
        ExecContextCloneService.CloneResult r = cloneService.cloneByReference(ecId);
        assertNotEquals(ecId, r.clonedExecContextId());
        assertEquals(g.resetPointTaskId(), anchorService.resolveTaskId(r.clonedExecContextId(), g.resetPointAnchor()),
                "the anchor is the same value in the copy and resolves to the reference - the source's Task id");
        assertEquals(startTaskId, anchorService.resolveTaskId(r.clonedExecContextId(), entry));
        assertEquals(g.resetPointTaskId(), anchorService.resolveTaskId(ecId, g.resetPointAnchor()),
                "the source is unchanged by the clone");
    }
}
