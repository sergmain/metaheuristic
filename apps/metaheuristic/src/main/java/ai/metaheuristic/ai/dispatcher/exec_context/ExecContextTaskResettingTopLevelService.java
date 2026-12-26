/*
 * Metaheuristic, Copyright (C) 2017-2025, Innovation platforms, LLC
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

import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.data.TaskData;
import ai.metaheuristic.ai.dispatcher.event.events.ResetTaskEvent;
import ai.metaheuristic.ai.dispatcher.event.events.ResetTaskShortEvent;
import ai.metaheuristic.ai.dispatcher.event.events.ResetTasksWithErrorEvent;
import ai.metaheuristic.ai.dispatcher.event.events.TaskFailedWithRecoveryEvent;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentStateTxService;
import ai.metaheuristic.ai.dispatcher.execution_gate.ExecutionGateService;
import ai.metaheuristic.ai.dispatcher.execution_gate.ExecutionGateUtils;
import ai.metaheuristic.ai.dispatcher.repositories.ProcessorCoreRepository;
import ai.metaheuristic.ai.yaml.execution_gate.ExecutionGateParams;
import ai.metaheuristic.ai.yaml.function_exec.FunctionExecUtils;
import ai.metaheuristic.commons.utils.FunctionAnalyzerUtils;
import ai.metaheuristic.commons.yaml.function.FunctionConfigYaml;
import org.jspecify.annotations.Nullable;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.api.ConstsApi;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.utils.threads.MultiTenantedQueue;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * <p>Error code prefix: {@code 01.156.} (unique to this class).
 *
 * @author Serge
 * Date: 11/24/2021
 * Time: 5:49 PM
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ExecContextTaskResettingTopLevelService {

    private final TaskRepository taskRepository;
    private final ExecContextTaskResettingService execContextTaskResettingService;
    private final ExecContextCache execContextCache;
    private final ExecutionGateService executionGateService;
    private final ProcessorCoreRepository processorCoreRepository;
    private final ExecContextSegmentStateTxService segmentStateTxService;
    // 076 Phase 7: the lock set of a recovery reset - the task-state records of the Tasks' segments
    private final ExecContextSegmentReadService segmentReadService;

    private final MultiTenantedQueue<Long, ResetTasksWithErrorEvent> resetTasksWithErrorEventThreadedPool =
            new MultiTenantedQueue<>(100, ConstsApi.SECONDS_10, true, "ExecContextTaskResetting-", this::resetTasksWithErrorForRecovery);

    /**
     * Exposed through an accessor rather than as a public field: this bean carries {@code @Async}
     * methods and is therefore proxied, and a field read on the proxy sees the subclass's own
     * uninitialized field instead of the target's. A method call is delegated to the target.
     */
    public MultiTenantedQueue<Long, ResetTasksWithErrorEvent> getResetTasksWithErrorEventThreadedPool() {
        return resetTasksWithErrorEventThreadedPool;
    }

    @PreDestroy
    public void onExit() {
        resetTasksWithErrorEventThreadedPool.shutdown();
    }

    @Async
    @EventListener
    public void handleResetTasksWithErrorEvent(ResetTasksWithErrorEvent event) {
        resetTasksWithErrorEventThreadedPool.putToQueue(event);
    }

    @Async
    @EventListener
    public void handleTaskFailedWithRecoveryEvent(TaskFailedWithRecoveryEvent event) {
        try {
            analyzeFailure(event.execContextId, event.taskId);
        }
        catch (Throwable th) {
            log.error("01.156.080 error while analyzing the failure of task #{}, execContextId: #{}", event.taskId, event.execContextId, th);
        }
    }

    /**
     * Applies the analyzers to a Task the moment its ERROR_WITH_RECOVERY is committed.
     *
     * <p>The recovery pass below applies them too, but it runs only once an ExecContext has nothing left to
     * assign (ExecContextTaskAssigningTopLevelService), and on an ExecContext of thousands of Tasks that is
     * hours after the failure: a 429 then blocks nothing and slows nothing while every other core keeps calling
     * the same API. Here:
     * <ul>
     * <li>the rule's block opens at once;</li>
     * <li>a free retry ({@code incrementTries: false}) goes back to NONE at once - the block is what delays it;</li>
     * <li>a free retry on an {@code api} rule means the provider said "not now" (a rate limit, an overload, the
     *   spend cap), so the key's starts per minute are halved - see ApiThrottle.</li>
     * </ul>
     *
     * <p>A failure no rule recognises, and one a rule charges to the Task ({@code incrementTries: true}), stay
     * in ERROR_WITH_RECOVERY for the recovery pass, which counts the tries.
     */
    public void analyzeFailure(Long execContextId, Long taskId) {
        TxUtils.checkTxNotExists();

        final TaskImpl task = taskRepository.findByIdReadOnly(taskId);
        if (task==null || task.execState!=EnumsApi.TaskExecState.ERROR_WITH_RECOVERY.value) {
            return;
        }
        final ExecContextImpl ec = execContextCache.findById(execContextId, true);
        if (ec==null) {
            return;
        }
        final TaskParamsYaml tpy = task.getTaskParamsYaml();
        final FunctionConfigYaml.Analyzer hit = FunctionAnalyzerUtils.firstHitInExecResults(
                executionGateService.analyzersOf(tpy.task.function.code),
                FunctionExecUtils.to(task.functionExecResults));
        if (hit==null) {
            return;
        }
        // the pushback first: it is in memory and can't fail, so a failed write below can never skip the throttle
        if (hit.scope==EnumsApi.GateScope.api && !hit.incrementTries) {
            final String apiKey = ExecutionGateUtils.refKeyFor(EnumsApi.GateScope.api, ec.companyId, null, tpy);
            if (apiKey!=null) {
                executionGateService.apiPushback(apiKey);
            }
        }
        openGateFromAnalyzer(ec, task, tpy, hit);
        if (hit.incrementTries) {
            return;
        }

        final Integer ai = segmentStateTxService.triesWasMade(execContextId, taskId);
        final List<TaskData.TaskWithRecoveryStatus> statuses =
                List.of(new TaskData.TaskWithRecoveryStatus(taskId, ai==null ? 0 : ai, EnumsApi.TaskExecState.NONE));
        ExecContextSyncService.getWithSyncVoid(execContextId, () -> {
            // the recovery pass holds this same lock, and it may have taken this Task in the meantime
            final TaskImpl current = taskRepository.findByIdReadOnly(taskId);
            if (current==null || current.execState!=EnumsApi.TaskExecState.ERROR_WITH_RECOVERY.value) {
                return;
            }
            SegmentLocks.withLocksVoid(segmentReadService.partRecordIdsOfTasks(ec.id, List.of(taskId), SegmentLocks.PARTS_TASK_STATE),
                    () -> execContextTaskResettingService.resetTasksWithErrorForRecovery(execContextId, statuses));
            log.info("01.156.090 task #{} failed with what analyzer '{}' recognises, a free retry - back to NONE", taskId, hit.name);
        });
    }

    @Async
    @EventListener
    public void resetTask(ResetTaskEvent event) {
        ExecContextSyncService.getWithSyncVoid(event.execContextId, () -> execContextTaskResettingService.resetTaskWithTx(event.execContextId, event.taskId));
    }

    @Async
    @EventListener
    public void resetTaskShort(ResetTaskShortEvent event) {
        TaskImpl task = taskRepository.findByIdReadOnly(event.taskId);
        if (task==null || EnumsApi.TaskExecState.isFinishedState(task.execState)) {
            return;
        }
        if (task.assignedOn==null || (System.currentTimeMillis() - task.assignedOn<30_000)) {
            return;
        }
        ExecContextSyncService.getWithSyncVoid(task.execContextId, () -> execContextTaskResettingService.resetTaskWithTx(task.execContextId, event.taskId));
    }

    /**
     * Opens a durable block because a Function's own analyzer matched what it printed.
     *
     * <p>Idempotent by construction: re-blocking a key already blocked for at least as long does not
     * open a transaction, so a Function failing across many sibling Tasks costs one write, not one per
     * Task.
     */
    private void openGateFromAnalyzer(ExecContextImpl ec, TaskImpl task, TaskParamsYaml tpy, FunctionConfigYaml.Analyzer hit) {
        final Long processorId = processorIdOf(task);
        final String refKey = ExecutionGateUtils.refKeyFor(hit.scope, ec.companyId, processorId, tpy);
        if (refKey==null) {
            log.warn("156.050 analyzer '{}' of function {} declares scope {}, but no key could be built for task #{}",
                    hit.name, tpy.task.function.code, hit.scope, task.id);
            return;
        }
        final ExecutionGateParams params = new ExecutionGateParams();
        params.triggeredByTaskId = task.id;
        params.functionCode = tpy.task.function.code;
        params.processorId = processorId;
        params.matchedPattern = String.join(" | ", hit.regex);
        params.incrementTries = hit.incrementTries;

        final long blockedUntil = System.currentTimeMillis() + FunctionAnalyzerUtils.parseTimeout(hit.timeout).toMillis();
        log.warn("156.060 analyzer '{}' of function {} matched output of task #{}, blocking {} '{}' until {}",
                hit.name, tpy.task.function.code, task.id, hit.scope, refKey, blockedUntil);
        executionGateService.quarantine(hit.scope, refKey, blockedUntil, hit.name, params);
    }

    /** A Task records the core it ran on; a block covers the whole Processor that core belongs to. */
    @Nullable
    private Long processorIdOf(TaskImpl task) {
        return task.coreId==null ? null : processorCoreRepository.findProcessorIdByCoreId(task.coreId);
    }

    public void resetTasksWithErrorForRecovery(ResetTasksWithErrorEvent event) {
        TxUtils.checkTxNotExists();

        List<Long> taskIds = taskRepository.findTaskForErrorWithRecoveryState(event.execContextId);
        if (taskIds.isEmpty()) {
            return;
        }

        ExecContextImpl ec = execContextCache.findById(event.execContextId, true);
        if (ec==null) {
            return;
        }

        // 041 Phase 9: the tries of a Task are read from its segment, where resetTasksWithErrorForRecovery records them

        final List<TaskData.TaskWithRecoveryStatus> statuses = new ArrayList<>(taskIds.size()+1);
        for (Long taskId : taskIds) {
            TaskImpl task = taskRepository.findByIdReadOnly(taskId);
            if (task==null) {
                continue;
            }
            TaskParamsYaml tpy = task.getTaskParamsYaml();
            Integer ai = segmentStateTxService.triesWasMade(event.execContextId, taskId);
            int triesWasMade = ai == null ? 0 : ai;
            int maxTries = tpy.task.triesAfterError == null ? 0 : tpy.task.triesAfterError;
            // after a try of recovering, we don't need to use CACHE. so it'll be NONE
            final EnumsApi.TaskExecState targetStateByTries = maxTries > triesWasMade ? EnumsApi.TaskExecState.NONE : EnumsApi.TaskExecState.ERROR;

            // ask the Function's own rules what its output meant. The Function author is the one who
            // knows what their tool prints when its key is exhausted or its host is broken; nothing
            // here interprets the text itself.
            final FunctionConfigYaml.Analyzer hit = FunctionAnalyzerUtils.firstHitInExecResults(
                    executionGateService.analyzersOf(tpy.task.function.code),
                    FunctionExecUtils.to(task.functionExecResults));
            if (hit!=null) {
                openGateFromAnalyzer(ec, task, tpy, hit);
            }
            // incrementTries=false means the failure was never this Task's fault, so the attempt is not
            // charged against it - that is the whole difference between a free retry and a normal one
            final int tries = (hit!=null && !hit.incrementTries) ? triesWasMade : triesWasMade+1;
            // ...and for the same reason it can never end the Task: a free retry goes back to NONE even when
            // the Task has no tries of its own left (triesAfterError: 0 included). The block opened above is
            // what delays it - e.g. a throttled API (429) is retried after the rule's timeout, not marked ERROR.
            final EnumsApi.TaskExecState targetState = (hit!=null && !hit.incrementTries) ? EnumsApi.TaskExecState.NONE : targetStateByTries;

            log.warn("999.010 resetTasksWithErrorForRecovery: task #{}, currentState: {}, targetState: {}, triesWasMade: {}, maxTries: {}, execContextId: {}", taskId, EnumsApi.TaskExecState.from(task.execState), targetState, triesWasMade, maxTries, event.execContextId);
            statuses.add(new TaskData.TaskWithRecoveryStatus(taskId, tries, targetState));
        }
        // 076 Phase 7: the task-state records of the reset Tasks' segments - they guard the states and the tries (2.3.13);
        // an ERROR finish writes through its own event. Was: ExecContextTaskStateSyncService.getWithSyncVoid(ec.id, ...)
        ExecContextSyncService.getWithSyncVoid(event.execContextId, ()->
                SegmentLocks.withLocksVoid(segmentReadService.partRecordIdsOfTasks(ec.id,
                                statuses.stream().map(s -> s.taskId).toList(), SegmentLocks.PARTS_TASK_STATE),
                        () -> execContextTaskResettingService.resetTasksWithErrorForRecovery(event.execContextId, statuses)));
        int i=0;
    }

}
