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
import ai.metaheuristic.ai.dispatcher.event.events.TaskWithInternalContextEvent;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTopLevelService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextBaselineSupport;
import ai.metaheuristic.ai.dispatcher.task.TaskProviderTopLevelService;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeInitService;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Stopping an ExecContext and the queue of internal-function Tasks ({@code TASK_WITH_INTERNAL_CTX_MTQ}).
 *
 * <p>The queue is suspended before the ExecContext starts, the real allocator scan queues the Tasks
 * ({@link ExecContextBaselineSupport#captureHandOut}), and the ExecContext is stopped through its production entry
 * point ({@code ExecContextTopLevelService.execContextTargetState}) - the one the REST API, the MCP tool and the
 * harness's own cleanup use. Every assertion reads the real queue, the real TaskQueue and {@code MH_TASK}.
 *
 * <p>The shape: {@code fanout} runs alone; its three {@code parallel} children {@code a}, {@code b}, {@code c} are
 * then queued together, and that is the point the ExecContext is stopped at.
 *
 * @author Serge
 * Date: 12/9/2026
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class InternalFunctionQueueStoppedExecContextTest extends PreparingSourceCode {

    private static final String MHSC = """
            source "internal-function-queue-stopped-ec-1.0" {
                fanout := internal mh.nop {
                    parallel {
                        a := internal mh.nop { }
                        b := internal mh.nop { }
                        c := internal mh.nop { }
                    }
                }
                post := internal mh.nop { }
            }
            """;

    @Autowired private PreparingSourceCodeInitService preparingSourceCodeInitService;
    @Autowired private ExecContextBaselineSupport support;
    @Autowired private ExecContextTopLevelService execContextTopLevelService;
    @Autowired private TaskWithInternalContextEventService taskWithInternalContextEventService;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://internal-function-queue-stopped-ec", EnumsApi.SourceCodeLang.mhsc, MHSC);
    }

    private ExecContextImpl createAndStart() {
        final PreparingData.PreparingSourceCodeData data = preparingSourceCodeInitService.beforePreparingSourceCode(MHSC, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl ec = support.createAndStart(data, null);
        // the harness's per-test ExecContext pointer follows this run
        setExecContextForTest(ec);
        return ec;
    }

    /**
     * Runs {@code fanout} through the suspended queue, then lets the allocator queue its three parallel children and
     * returns their task ids, sorted. The gate is closed again when this returns.
     */
    private List<Long> queueTheParallelTasks(MultiTenantedQueue<Long, TaskWithInternalContextEvent> mtq, AtomicBoolean gateClosed, Long execContextId) {
        final List<Long> first = support.captureHandOut(execContextId, 0, new ArrayList<>());
        assertEquals(List.of("fanout"), processCodes(execContextId, first), "the first hand-out must be fanout alone");
        support.drain(mtq, gateClosed, execContextId, first, 0);
        support.settle(execContextId);

        final List<Long> queued = support.captureHandOut(execContextId, 1, new ArrayList<>());
        assertEquals(List.of("a", "b", "c"), processCodes(execContextId, queued), "the second hand-out must be the three parallel Tasks");
        return queued;
    }

    private List<String> processCodes(Long execContextId, List<Long> taskIds) {
        final Map<Long, String> byId = support.rows(execContextId).stream()
                .collect(Collectors.toMap(ExecContextBaselineSupport.TaskRow::id, ExecContextBaselineSupport.TaskRow::processCode));
        return taskIds.stream().map(byId::get).sorted().toList();
    }

    private List<EnumsApi.TaskExecState> states(Long execContextId, List<Long> taskIds) {
        final Map<Long, EnumsApi.TaskExecState> byId = support.rows(execContextId).stream()
                .collect(Collectors.toMap(ExecContextBaselineSupport.TaskRow::id, ExecContextBaselineSupport.TaskRow::state));
        return taskIds.stream().map(byId::get).toList();
    }

    /**
     * The stop and the Tasks of the ExecContext waiting in the internal-function queue; a restart queues them again.
     */
    @Test
    public void test_stop_queuedTasksOfTheExecContext_restartQueuesThemAgain() {
        final MultiTenantedQueue<Long, TaskWithInternalContextEvent> mtq = taskWithInternalContextEventService.TASK_WITH_INTERNAL_CTX_MTQ;
        final AtomicBoolean gateClosed = new AtomicBoolean(true);
        mtq.registerProcessSuspender(gateClosed::get);
        try {
            final ExecContextImpl ec = createAndStart();
            final List<Long> queued = queueTheParallelTasks(mtq, gateClosed, ec.id);

            execContextTopLevelService.execContextTargetState(ec.id, EnumsApi.ExecContextState.STOPPED, ec.companyId);

            // CHARACTERIZATION: the stop leaves the Tasks in the queue and registered in TaskQueue
            // flipped: the stop takes the Tasks out of the queue and out of TaskQueue
            await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200))
                    .until(() -> support.queuedTaskIds(ec.id).isEmpty()
                            && queued.stream().noneMatch(TaskProviderTopLevelService::alreadyRegistered));

            execContextTopLevelService.execContextTargetState(ec.id, EnumsApi.ExecContextState.STARTED, ec.companyId);

            assertEquals(queued, support.captureHandOut(ec.id, 2, new ArrayList<>()),
                    "the restarted ExecContext must have the same three Tasks queued");
        }
        finally {
            mtq.deRegisterProcessSuspender();
        }
    }

    /**
     * The queue hands out the Tasks of a STOPPED ExecContext: the gate opens and they are given to the queue again
     * through its production entry point ({@code putToQueue}, what {@code EventBusService} calls).
     */
    @Test
    public void test_stoppedExecContext_queueDoesNotStartItsTasks() {
        final MultiTenantedQueue<Long, TaskWithInternalContextEvent> mtq = taskWithInternalContextEventService.TASK_WITH_INTERNAL_CTX_MTQ;
        final AtomicBoolean gateClosed = new AtomicBoolean(true);
        mtq.registerProcessSuspender(gateClosed::get);
        try {
            final ExecContextImpl ec = createAndStart();
            final List<Long> queued = queueTheParallelTasks(mtq, gateClosed, ec.id);

            execContextTopLevelService.execContextTargetState(ec.id, EnumsApi.ExecContextState.STOPPED, ec.companyId);

            gateClosed.set(false);
            queued.forEach(taskId -> taskWithInternalContextEventService.putToQueue(new TaskWithInternalContextEvent(ec.sourceCodeId, ec.id, taskId)));

            // CHARACTERIZATION: the internal Functions of the STOPPED ExecContext are started - the Tasks leave NONE
            // flipped: the queue doesn't start them - they leave TaskQueue and stay NONE
            await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200))
                    .until(() -> queued.stream().noneMatch(TaskProviderTopLevelService::alreadyRegistered));
            await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(200))
                    .until(() -> states(ec.id, queued).stream().allMatch(s -> s == EnumsApi.TaskExecState.NONE));
        }
        finally {
            gateClosed.set(true);
            mtq.deRegisterProcessSuspender();
        }
    }
}
