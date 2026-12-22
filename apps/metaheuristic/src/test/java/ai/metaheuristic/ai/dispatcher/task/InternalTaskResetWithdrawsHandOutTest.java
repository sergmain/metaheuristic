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

package ai.metaheuristic.ai.dispatcher.task;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.event.events.TaskWithInternalContextEvent;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextBaselineSupport;
import ai.metaheuristic.ai.dispatcher.internal_functions.TaskWithInternalContextEventService;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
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
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * A reset of a Task sets the Tasks below it back to PRE_INIT. One of them may already have been handed out: a Task with
 * an internal Function that was NONE is registered in TaskQueue, and its {@code TaskWithInternalContextEvent} waits in
 * the internal-function queue. The question is whether the reset takes that hand-out back.
 *
 * <p>If it doesn't, the waiting event is processed while the Task is PRE_INIT and refused ({@code 707.280}), and the
 * Task stays registered in TaskQueue. Once it is NONE again, the allocator skips it as already registered
 * ({@code 703.530}) and publishes no new event - nothing runs it. Seen in {@code TaskResetInsideFanOutLineTest}: the
 * waiting event of {@code cTail} was handed out together with the reset {@code cMid}, refused, and {@code cTail} never
 * ran.
 *
 * <p>The shape is two internal Tasks in a row, {@code stepA} then {@code stepB}. Under the suspended internal-function
 * queue, {@code stepA} is drained, {@code stepB} is handed out and waits, then {@code stepA} is reset.
 *
 * <p>Date: 12/18/2026
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class InternalTaskResetWithdrawsHandOutTest extends PreparingSourceCode {

    private static final String MHSC = """
            source "test-internal-task-reset-withdraws-hand-out-1.0" {
                stepA := internal mh.nop { }
                stepB := internal mh.nop { }
            }
            """;

    @Autowired private PreparingSourceCodeInitService preparingSourceCodeInitService;
    @Autowired private ExecContextBaselineSupport support;
    @Autowired private TaskWithInternalContextEventService taskWithInternalContextEventService;
    @Autowired private TaskResetService taskResetService;
    @Autowired private TaskRepository taskRepository;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://test-internal-task-reset-withdraws-hand-out", EnumsApi.SourceCodeLang.mhsc, MHSC);
    }

    @Test
    public void test_resetOfAnUpstreamTask_takesBackTheHandOutOfAWaitingInternalTask() {
        final PreparingData.PreparingSourceCodeData data =
                preparingSourceCodeInitService.beforePreparingSourceCode(MHSC, EnumsApi.SourceCodeLang.mhsc);
        final MultiTenantedQueue<Long, TaskWithInternalContextEvent> mtq = taskWithInternalContextEventService.TASK_WITH_INTERNAL_CTX_MTQ;
        final AtomicBoolean gateClosed = new AtomicBoolean(true);
        mtq.registerProcessSuspender(gateClosed::get);
        try {
            final ExecContextImpl ec = support.createAndStart(data, null);
            setExecContextForTest(ec);
            final Long ecId = ec.id;
            final Long stepAId = Objects.requireNonNull(taskId(ecId, "stepA"), "PRE: stepA must exist");

            support.settle(ecId);
            final List<Long> first = support.captureHandOut(ecId, 0, new ArrayList<>());
            assertEquals(List.of(stepAId), first, "PRE: stepA is handed out first");
            support.drain(mtq, gateClosed, ecId, first, 0);

            support.settle(ecId);
            final Long stepBId = Objects.requireNonNull(taskId(ecId, "stepB"), "PRE: stepB must exist");
            final List<Long> second = support.captureHandOut(ecId, 1, new ArrayList<>());
            assertEquals(List.of(stepBId), second, "PRE: stepB is handed out after stepA");
            assertTrue(TaskProviderTopLevelService.alreadyRegistered(stepBId), "PRE: stepB is registered in TaskQueue");

            taskResetService.resetTaskAndExecContext(ecId, stepAId);

            final AtomicReference<String> last = new AtomicReference<>("");
            await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(200))
                    .during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(30))
                    .until(() -> {
                        final String now = "stepB=" + state(stepBId) + ", queued=" + mtq.size(stepBId)
                                + ", registered=" + TaskProviderTopLevelService.alreadyRegistered(stepBId);
                        final boolean stable = now.equals(last.get());
                        last.set(now);
                        return stable;
                    });

            // CT Green-1: the reset leaves the hand-out of stepB in place - its event waits in the queue and stepB stays
            // registered in TaskQueue
            // assertEquals("stepB=PRE_INIT, queued=1, registered=true", last.get(),
            assertEquals("stepB=PRE_INIT, queued=0, registered=false", last.get(),
                    "the reset of stepA set stepB back to PRE_INIT - the hand-out of stepB is taken back");
        }
        finally {
            mtq.deRegisterProcessSuspender();
        }
    }

    private EnumsApi.TaskExecState state(Long taskId) {
        final TaskImpl t = Objects.requireNonNull(taskRepository.findByIdReadOnly(taskId));
        return EnumsApi.TaskExecState.from(t.execState);
    }

    private Long taskId(Long ecId, String processCode) {
        return taskRepository.findByExecContextIdReadOnly(ecId).stream()
                .filter(t -> processCode.equals(t.getTaskParamsYaml().task.processCode))
                .map(t -> t.id)
                .findFirst().orElse(null);
    }
}
