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

import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.event.events.FindUnassignedTasksAndRegisterInQueueEvent;
import ai.metaheuristic.ai.dispatcher.event.events.TaskWithInternalContextEvent;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextBaselineSupport;
import ai.metaheuristic.ai.dispatcher.internal_functions.TaskWithInternalContextEventService;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.List;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Tasks with an internal Function while no Processor has connected to the Dispatcher since its start
 * ({@code Globals.State.awaitingForProcessor} is true) - a fresh deployment whose Processor isn't ready yet.
 *
 * <p>The allocator event of the scheduler ({@code FindUnassignedTasksAndRegisterInQueueEvent}, the event
 * {@code Schedulers.DispatcherSchedulers.registerInternalTasks} publishes - the scheduler itself is inert under
 * {@code globals.testing}) goes through the real event bus to
 * {@code ExecContextTaskAssigningTopLevelService.handleEvaluateProviderEvent}. The internal-function queue
 * ({@code TASK_WITH_INTERNAL_CTX_MTQ}) is suspended for the whole test, so a Task the allocator hands out stays in it
 * and is read there - it is never executed. Every assertion reads the real TaskQueue and the real queue.
 *
 * <p>Date: 12/17/2026
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class InternalTaskWithoutProcessorTest extends PreparingSourceCode {

    private static final String MHSC = """
            source "internal-task-without-processor-1.0" {
                step := internal mh.nop { }
            }
            """;

    // function-01:1.1 is one of the external Functions of the harness's shared infra; a .mhsc can't reference a code
    // with a ':' version suffix, so this SourceCode is yaml
    private static final String YAML_EXTERNAL = """
            source:
              uid: external-task-without-processor-1.0
              processes:
                - code: step
                  name: step
                  function:
                    code: function-01:1.1
                    context: external
            """;

    @Autowired private Globals globals;
    @Autowired private ApplicationEventPublisher eventPublisher;
    @Autowired private PreparingSourceCodeInitService preparingSourceCodeInitService;
    @Autowired private ExecContextBaselineSupport support;
    @Autowired private TaskWithInternalContextEventService taskWithInternalContextEventService;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://internal-task-without-processor", EnumsApi.SourceCodeLang.mhsc, MHSC);
    }

    @Test
    public void test_noProcessorHasConnected_internalTaskIsHandedOut() {
        final MultiTenantedQueue<Long, TaskWithInternalContextEvent> mtq = taskWithInternalContextEventService.TASK_WITH_INTERNAL_CTX_MTQ;
        final boolean awaitingForProcessor = globals.state.awaitingForProcessor;
        // the shared context may have received a keep-alive from an earlier class of the same JVM
        globals.state.awaitingForProcessor = true;
        mtq.registerProcessSuspender(() -> true);
        try {
            final PreparingData.PreparingSourceCodeData data = preparingSourceCodeInitService.beforePreparingSourceCode(MHSC, EnumsApi.SourceCodeLang.mhsc);
            final ExecContextImpl ec = support.createAndStart(data, null);
            // the harness's per-test ExecContext pointer follows this run
            setExecContextForTest(ec);
            // no Task is left in INIT - the allocator registers only a Task in NONE
            support.settle(ec.id);

            final Long stepTaskId = support.rows(ec.id).stream()
                    .filter(r -> "step".equals(r.processCode()))
                    .map(ExecContextBaselineSupport.TaskRow::id)
                    .findFirst()
                    .orElseThrow();

            eventPublisher.publishEvent(new FindUnassignedTasksAndRegisterInQueueEvent());

            // CHARACTERIZATION: the allocator event is dropped while no Processor has connected - the Task with an
            // internal Function isn't registered in TaskQueue and isn't handed to the internal-function queue
            // flipped: the Dispatcher processes the Task with an internal Function without waiting for any Processor -
            // it is registered in TaskQueue and handed to the internal-function queue
            await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200))
                    .until(() -> TaskProviderTopLevelService.alreadyRegistered(stepTaskId)
                            && support.queuedTaskIds(ec.id).equals(List.of(stepTaskId)));
        }
        finally {
            mtq.deRegisterProcessSuspender();
            globals.state.awaitingForProcessor = awaitingForProcessor;
        }
    }

    /**
     * An external Task still waits for a Processor. The scan reads the STARTED ExecContexts in ascending id order, so
     * the scan that hands out the internal Task of the later ExecContext has passed the external Task of the earlier
     * one - after both ExecContexts were settled.
     */
    @Test
    public void test_noProcessorHasConnected_externalTaskWaitsForProcessor() {
        final MultiTenantedQueue<Long, TaskWithInternalContextEvent> mtq = taskWithInternalContextEventService.TASK_WITH_INTERNAL_CTX_MTQ;
        final boolean awaitingForProcessor = globals.state.awaitingForProcessor;
        // the shared context may have received a keep-alive from an earlier class of the same JVM
        globals.state.awaitingForProcessor = true;
        mtq.registerProcessSuspender(() -> true);
        try {
            // the ExecContext with the external Task is created first - it has the lower id
            final ExecContextImpl externalEc = support.createAndStart(
                    preparingSourceCodeInitService.beforePreparingSourceCode(YAML_EXTERNAL, EnumsApi.SourceCodeLang.yaml), null);
            support.settle(externalEc.id);
            final ExecContextImpl internalEc = support.createAndStart(
                    preparingSourceCodeInitService.beforePreparingSourceCode(MHSC, EnumsApi.SourceCodeLang.mhsc), null);
            // the harness's per-test ExecContext pointer follows this run
            setExecContextForTest(internalEc);
            support.settle(internalEc.id);

            final Long externalTaskId = stepTaskId(externalEc.id);
            final Long internalTaskId = stepTaskId(internalEc.id);

            eventPublisher.publishEvent(new FindUnassignedTasksAndRegisterInQueueEvent());

            // the internal Task handed out is the proof that a scan has read both ExecContexts
            await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200))
                    .until(() -> TaskProviderTopLevelService.alreadyRegistered(internalTaskId)
                            && support.queuedTaskIds(internalEc.id).equals(List.of(internalTaskId)));

            assertFalse(TaskProviderTopLevelService.alreadyRegistered(externalTaskId),
                    "an external Task must not be registered in TaskQueue while no Processor has connected");
        }
        finally {
            mtq.deRegisterProcessSuspender();
            globals.state.awaitingForProcessor = awaitingForProcessor;
        }
    }

    private Long stepTaskId(Long execContextId) {
        return support.rows(execContextId).stream()
                .filter(r -> "step".equals(r.processCode()))
                .map(ExecContextBaselineSupport.TaskRow::id)
                .findFirst()
                .orElseThrow();
    }
}
