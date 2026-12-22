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

package ai.metaheuristic.ai.dispatcher.internal_functions;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.event.events.TaskWithInternalContextEvent;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextStatusService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskSyncService;
import ai.metaheuristic.ai.dispatcher.test.tx.TxSupportForTestingService;
import ai.metaheuristic.ai.preparing.MhInternalTaskPipelineRunnerTxService;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeService;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.utils.threads.MultiTenantedQueue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * A Task with an internal Function is dispatched to the internal-function queue more than once: every allocator scan
 * that finds it NONE publishes a {@code TaskWithInternalContextEvent}, and a test driver may put one too. The queue
 * keeps one waiting event per Task, but an event arriving while the first one is being processed waits and is processed
 * right after it - when the Task is IN_PROGRESS: its Function has run, the OK is written asynchronously a moment later.
 * {@code TaskWithInternalContextService.preProcessing} sees IN_PROGRESS and refuses ({@code 707.250 already in
 * progress}). The question is whether the Function runs a second time anyway.
 *
 * <p>Seen in {@code ExecContextGraftRunNowRejoinTest}: the in-band graft of {@code wrapper} ran twice, the second run
 * removed the first run's grafted Tasks ({@code 995.100}, {@code 995.115}) and the test found its Task gone
 * ({@code 01.918.020 Task #6568 ... is not in segment}).
 *
 * <p>The Task is put into IN_PROGRESS while the queue is suspended - the state a duplicate dispatch finds - and the
 * dispatch is then drained. The sub-process {@code stepA} exists only if {@code wrapper}'s Function ran.
 *
 * <p>Date: 12/18/2026
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class InternalFunctionDuplicateDispatchTest extends PreparingSourceCode {

    private static final String MHSC = """
            source "test-internal-function-duplicate-dispatch-1.0" {
                wrapper := internal mh.nop {
                    sequential {
                        stepA := internal mh.nop { }
                    }
                }
            }
            """;

    @Autowired private TaskWithInternalContextEventService taskWithInternalContextEventService;
    @Autowired private TxSupportForTestingService txSupportForTestingService;
    @Autowired private ExecContextSegmentReadService segmentReadService;
    @Autowired private PreparingSourceCodeService preparingSourceCodeService;
    @Autowired private ExecContextStatusService execContextStatusService;
    @Autowired private ExecContextCache execContextCache;
    @Autowired private TaskRepository taskRepository;
    @Autowired private MhInternalTaskPipelineRunnerTxService mhInternalTaskPipelineRunnerTxService;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://test-internal-function-duplicate-dispatch", EnumsApi.SourceCodeLang.mhsc, MHSC);
    }

    @Test
    public void test_taskAlreadyInProgress_dispatchedAgain_itsFunctionDoesNotRunAgain() {
        final MultiTenantedQueue<Long, TaskWithInternalContextEvent> mtq = taskWithInternalContextEventService.TASK_WITH_INTERNAL_CTX_MTQ;
        // nothing is processed until the dispatch below is drained - the allocator's own dispatch of wrapper waits too
        mtq.registerProcessSuspender(() -> true);
        try {
            var result = preparingSourceCodeService.createExecContextForTest(preparingSourceCodeData);
            assertFalse(result.isErrorMessages(), "PRE: ExecContext creation must not error");
            setExecContextForTest(Objects.requireNonNull(execContextCache.findById(result.execContext.id, true)));
            final Long ecId = getExecContextForTest().id;
            ExecContextSyncService.getWithSyncVoid(ecId, () ->
                    SegmentLocks.withLocksVoid(segmentReadService.partRecordIdsOfExecContext(ecId, SegmentLocks.PARTS_GRAPH_AND_TASK_STATE), () ->
                            txSupportForTestingService.produceAndStartAllTasks(preparingSourceCodeData.getSourceCode(), ecId)));
            final ExecContextImpl ec = Objects.requireNonNull(execContextCache.findById(ecId, true));
            setExecContextForTest(ec);
            execContextStatusService.resetStatus();

            final Long wrapperId = Objects.requireNonNull(taskId(ecId, "wrapper"), "PRE: wrapper must exist");
            await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200))
                    .until(() -> state(wrapperId) == EnumsApi.TaskExecState.NONE);

            // another dispatch has already taken wrapper - the state preProcessing sets before running a Function
            TaskSyncService.getWithSyncVoid(wrapperId, () -> mhInternalTaskPipelineRunnerTxService.transitionToInProgress(wrapperId));
            // the duplicate dispatch
            taskWithInternalContextEventService.putToQueue(new TaskWithInternalContextEvent(ec.sourceCodeId, ecId, wrapperId));
            assertEquals(1, mtq.size(wrapperId), "PRE: one dispatch of wrapper waits in the suspended queue");

            mtq.deRegisterProcessSuspender();
            mtq.processPoolOfExecutors(wrapperId);

            final AtomicReference<String> last = new AtomicReference<>("");
            await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(200))
                    .during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(30))
                    .until(() -> {
                        final String now = "wrapper=" + state(wrapperId) + ", stepA=" + count(ecId, "stepA");
                        final boolean stable = mtq.size(wrapperId) == 0 && now.equals(last.get());
                        last.set(now);
                        return stable;
                    });

            assertEquals("wrapper=IN_PROGRESS, stepA=0", last.get(),
                    "wrapper was IN_PROGRESS when dispatched again - its Function must not run, so no stepA is created");
        }
        finally {
            mtq.deRegisterProcessSuspender();
        }
    }

    private EnumsApi.TaskExecState state(Long taskId) {
        final TaskImpl t = Objects.requireNonNull(taskRepository.findByIdReadOnly(taskId));
        return EnumsApi.TaskExecState.from(t.execState);
    }

    private List<TaskImpl> tasks(Long ecId, String processCode) {
        return taskRepository.findByExecContextIdReadOnly(ecId).stream()
                .filter(t -> processCode.equals(t.getTaskParamsYaml().task.processCode))
                .toList();
    }

    private Long taskId(Long ecId, String processCode) {
        return tasks(ecId, processCode).stream().map(t -> t.id).findFirst().orElse(null);
    }

    private int count(Long ecId, String processCode) {
        return tasks(ecId, processCode).size();
    }
}
