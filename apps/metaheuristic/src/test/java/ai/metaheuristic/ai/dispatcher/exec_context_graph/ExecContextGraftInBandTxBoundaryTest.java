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
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextStatusService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.test.tx.TxSupportForTestingService;
import ai.metaheuristic.ai.preparing.MhInternalTaskPipelineRunner;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeService;
import ai.metaheuristic.api.EnumsApi;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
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
 * An in-band graft is expanded inside the transaction of the internal Function that produces the sub-block - here the
 * transaction of {@code mh.batch-line-splitter}'s task creation. Whatever the expansion needs as context (the
 * ExecContext's params, the group, the value a {@code bind(...)} names) is prepared outside that transaction
 * (SPRING-TX-RULES sec 1): the detached ExecContext read refuses to run inside one ({@code TxUtils.checkTxNotExists}).
 *
 * <p>Setup (inline .mhsc): {@code seed} produces a one-line {@code items}; the dynamic splitter splits it into
 * {@code lineVal}; its sequential body is {@code graft grp bind (lineVal) driver run-now}, so the expansion resolves a
 * bound input and sets up the graft - both inside the splitter's transaction.
 *
 * @author Sergio Lissner
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecContextGraftInBandTxBoundaryTest extends PreparingSourceCode {

    @Autowired private TxSupportForTestingService txSupportForTestingService;
    @Autowired private ExecContextSegmentReadService segmentReadService;
    @Autowired private PreparingSourceCodeService preparingSourceCodeService;
    @Autowired private MhInternalTaskPipelineRunner pipelineRunner;
    @Autowired private ExecContextStatusService execContextStatusService;
    @Autowired private ExecContextCache execContextCache;
    @Autowired private TaskRepository taskRepository;

    private static final String MHSC_SOURCE = """
            source "test-inband-tx-boundary-1.0" {
                seed := internal mh.evaluation {
                    -> items: ext=".txt"
                    meta expression = "items = 'HELLO'"
                }
                group grp (<- val) reset-point grpHead {
                    grpHead := internal mh.evaluation {
                        <- val
                        -> echoed: ext=".txt"
                        meta expression = "echoed = val"
                    }
                }
                splitter := internal mh.batch-line-splitter {
                    <- items
                    meta number-of-lines-per-task = "1",
                         variable-for-splitting = "items",
                         output-is-dynamic = "true",
                         output-variable = "lineVal",
                         is-array = "false"
                    sequential {
                        graft grp bind (lineVal) driver run-now
                    }
                }
            }
            """;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://test-inband-tx-boundary", EnumsApi.SourceCodeLang.mhsc, MHSC_SOURCE);
    }

    @AfterEach
    public void afterTest() {
        if (getExecContextForTest() != null) {
            ExecContextSyncService.getWithSyncNullable(getExecContextForTest().id,
                    () -> txSupportForTestingService.deleteByExecContextId(getExecContextForTest().id));
        }
    }

    @Test
    public void test_inBandGraftWithBind_isExpandedInsideTheSplitterTransaction() {
        var result = preparingSourceCodeService.createExecContextForTest(preparingSourceCodeData);
        assertFalse(result.isErrorMessages(), "EC creation from the .mhsc source must not error");
        setExecContextForTest(Objects.requireNonNull(execContextCache.findById(result.execContext.id, true)));
        final Long ecId = getExecContextForTest().id;
        ExecContextSyncService.getWithSyncVoid(ecId, () ->
                SegmentLocks.withLocksVoid(segmentReadService.partRecordIdsOfExecContext(ecId, SegmentLocks.PARTS_GRAPH_AND_TASK_STATE), () ->
                        txSupportForTestingService.produceAndStartAllTasks(preparingSourceCodeData.getSourceCode(), ecId)));
        setExecContextForTest(Objects.requireNonNull(execContextCache.findById(ecId, true)));
        execContextStatusService.resetStatus();

        Throwable pipelineError = null;
        try {
            pipelineRunner.runPipelineToCompletion(ecId, 20);
        }
        catch (Throwable th) {
            pipelineError = th;
        }
        setExecContextForTest(Objects.requireNonNull(execContextCache.findById(ecId, true)));

        final List<TaskImpl> tasks = taskRepository.findByExecContextIdReadOnly(ecId);
        final TaskImpl splitter = Objects.requireNonNull(task(tasks, "splitter"), "the splitter Task is produced with the ExecContext");
        final EnumsApi.TaskExecState splitterState = preparingSourceCodeService.findTaskState(getExecContextForTest(), splitter.id);
        final TaskImpl grpHead = task(tasks, "grpHead");

        // the expansion runs on context prepared before the splitter's transaction: the splitter's Task ends OK, the
        // grafted line exists and its head ran on the bound value
        assertNull(pipelineError, "the pipeline runs to FINISHED");
        assertEquals(EnumsApi.ExecContextState.FINISHED.code, getExecContextForTest().getState(), "the ExecContext reaches FINISHED");
        assertEquals(EnumsApi.TaskExecState.OK, splitterState, "the splitter's transaction committed - its Task is OK");
        assertNotNull(grpHead, "the in-band graft laid its line - grpHead exists");
        assertEquals(EnumsApi.TaskExecState.OK, preparingSourceCodeService.findTaskState(getExecContextForTest(), grpHead.id),
                "grpHead resolved the bound 'val' and ran");
    }

    private static @Nullable TaskImpl task(List<TaskImpl> tasks, String processCode) {
        return tasks.stream().filter(t -> processCode.equals(t.getTaskParamsYaml().task.processCode)).findFirst().orElse(null);
    }
}
