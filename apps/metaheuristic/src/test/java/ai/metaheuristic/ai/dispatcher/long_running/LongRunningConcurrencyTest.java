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

package ai.metaheuristic.ai.dispatcher.long_running;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextFSM;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskFinishingTxService;
import ai.metaheuristic.ai.dispatcher.task.TaskSyncService;
import ai.metaheuristic.ai.preparing.MhInternalTaskPipelineRunner;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.api.EnumsApi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

import static ai.metaheuristic.ai.dispatcher.long_running.LongRunningTestSupport.resource;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 078 Phase 0: what runs beside the end of a long-running child ExecContext - the reconciliation, the finish
 * event, the scheduler pass.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class LongRunningConcurrencyTest extends PreparingSourceCode {

    @Autowired private LongRunningTestSupport support;
    @Autowired private MhInternalTaskPipelineRunner pipelineRunner;
    @Autowired private TaskFinishingTxService taskFinishingTxService;
    @Autowired private ExecContextFSM execContextFSM;
    @Autowired private TaskRepository taskRepository;

    private static final String CORRECT_PAIR_MAIN = "source_code/yaml/for-testing-exec-source-code-correct.yaml";
    private static final String CORRECT_PAIR_CHILD = "source_code/yaml/for-testing-exec-source-code-correct-sub-source-code.yaml";

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/" + CORRECT_PAIR_CHILD, EnumsApi.SourceCodeLang.yaml, null);
    }

    /** The root of the correct pair, run until mh.exec-source-code has started the child - its Task IN_PROGRESS. */
    private ExecContextImpl rootWithRunningChild() {
        support.sourceCode(resource(CORRECT_PAIR_CHILD), EnumsApi.SourceCodeLang.yaml);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(resource(CORRECT_PAIR_MAIN), EnumsApi.SourceCodeLang.yaml);
        final ExecContextImpl root = support.createAndStart(main, Map.of("var-input-1", new ExecContextData.VariableValue("in-1")));
        setExecContextForTest(root);
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).until(() -> {
            pipelineRunner.runOnePass(root.id);
            return support.treeOf(root.id).size() > 1;
        });
        return root;
    }

    /**
     * Defect 6: the reconciliation reads the Tasks' states, then each IN_PROGRESS Task's record; a Task whose record says
     * resultReceived and completed is put in taskIsOkIds. A long-running Task finished with an error between the two
     * reads - its record says both - is set OK by finishReconciliation, which doesn't look at the state again.
     */
    @Test
    public void test_staleReconciliationStatus_erroredTask() {
        final ExecContextImpl root = rootWithRunningChild();
        final Long taskId = support.task(root.id, "mh.exec-source-code", "1").id;
        assertEquals(EnumsApi.TaskExecState.IN_PROGRESS,
                EnumsApi.TaskExecState.from(Objects.requireNonNull(taskRepository.findByIdReadOnly(taskId)).execState));

        // the status a reconciliation computed while the Task was IN_PROGRESS and its record already said finished
        final ExecContextData.ReconciliationStatus status = new ExecContextData.ReconciliationStatus(root.id);
        status.taskIsOkIds.add(taskId);

        TaskSyncService.getWithSyncVoid(taskId, () -> taskFinishingTxService.finishWithErrorWithTx(taskId, "078 the child ended with an error"));
        ExecContextSyncService.getWithSyncVoid(root.id, () -> execContextFSM.updateExecContextStatus(root.id, status));

        final TaskImpl task = Objects.requireNonNull(taskRepository.findByIdReadOnly(taskId));
        final EnumsApi.TaskExecState state = EnumsApi.TaskExecState.from(task.execState);
        System.out.println("=== staleReconciliation === task " + state + "\n===");
        assertEquals(EnumsApi.TaskExecState.ERROR_WITH_RECOVERY, state, "a stale status must not turn the errored Task OK");
    }
}
