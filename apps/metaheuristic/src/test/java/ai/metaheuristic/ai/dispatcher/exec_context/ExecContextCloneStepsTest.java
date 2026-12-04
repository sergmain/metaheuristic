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
package ai.metaheuristic.ai.dispatcher.exec_context;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.DispatcherContext;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCloneService.CloneOptions;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCloneService.CloneStep;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.test.tx.TxSupportForTestingService;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.api.EnumsApi;
import lombok.SneakyThrows;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The steps of a real clone, as the caller's step timer sees them: every {@link CloneStep} once, in the declared order,
 * each body run on the caller's thread - and the clone is the same as one made with no timer.
 *
 * <p>Same fixture as {@code ExecContextCloneServiceTest}: an ExecContext of the batch-testing source code with its
 * Tasks produced, so every step has something to do.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecContextCloneStepsTest extends PreparingSourceCode {

    @SneakyThrows
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/source_code/yaml/default-source-code-for-batch-testing.yaml", EnumsApi.SourceCodeLang.yaml, null);
    }

    @Autowired ExecContextCloneService cloneService;
    @Autowired ExecContextRepository execContextRepository;
    @Autowired TaskRepository taskRepository;
    @Autowired TxSupportForTestingService txSupport;

    @Test
    void test_clone_withStepTimer_everyStepOnceInOrderOnTheCallersThread() {
        DispatcherContext ctx = new DispatcherContext(getAccount(), getCompany());
        var creation = txSupport.createExecContext(getSourceCode(), ctx.asUserExecContext());
        setExecContextForTest(creation.execContext);
        step_0_0_produceTasks();
        Long sourceId = getExecContextForTest().id;
        final int sourceTaskCount = taskRepository.findByExecContextIdReadOnly(sourceId).size();
        assertTrue(sourceTaskCount > 0, "FIXTURE: the source ExecContext must have Tasks to clone");

        final Thread caller = Thread.currentThread();
        final List<CloneStep> seen = new ArrayList<>();
        final List<String> notOnCaller = new ArrayList<>();
        final CloneOptions options = CloneOptions.DEFAULTS.withStepTimer((step, body) -> {
            seen.add(step);
            if (Thread.currentThread() != caller) {
                notOnCaller.add(step + " on " + Thread.currentThread().getName());
            }
            body.run();
        });

        // act
        // 072 Phase 15: was cloneService.cloneExecContext(sourceId, options) - the copying clone is removed
        ExecContextCloneService.CloneResult result = cloneService.cloneByReference(sourceId, options);

        // 072 Phase 15: was - every CloneStep, the copying clone's TASKS_READ / PRE_ALLOCATE / FILL included:
        // assertEquals(Arrays.asList(CloneStep.values()), seen, "every step of the clone once, in the declared order");
        assertEquals(List.of(CloneStep.EC, CloneStep.VARIABLES, CloneStep.SEGMENTS, CloneStep.JOINS, CloneStep.FINALIZE), seen,
                "every step of a copy by reference once, in the declared order");
        assertEquals(List.of(), notOnCaller, "the timer is called on the caller's thread");

        // the clone itself is the one a clone with no timer makes
        assertNotEquals(sourceId, result.clonedExecContextId());
        // 072 Phase 15: was - the copying clone wrote one Task row per source Task:
        // assertEquals(sourceTaskCount, result.taskCount());
        // assertEquals(sourceTaskCount, taskRepository.findByExecContextIdReadOnly(result.clonedExecContextId()).size());
        // assertEquals(sourceTaskCount, result.taskIdMap().size());
        assertEquals(0L, result.taskCount(), "a copy by reference has no Task row");
        assertEquals(0, taskRepository.findByExecContextIdReadOnly(result.clonedExecContextId()).size());
        assertEquals(Map.of(), result.taskIdMap());
        ExecContextImpl clone = execContextRepository.findByIdNullable(result.clonedExecContextId());
        assertNotNull(clone);
        assertEquals(EnumsApi.ExecContextState.FINISHED.code, clone.state, "the clone went CLONING -> FINISHED");
    }
}
