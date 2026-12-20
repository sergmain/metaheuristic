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

package ai.metaheuristic.ai.dispatcher.internal_functions;

import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.commons.ArtifactCleanerAtDispatcher;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.data.InternalFunctionData;
import ai.metaheuristic.ai.dispatcher.el.EvaluateExpressionLanguage;
import ai.metaheuristic.ai.dispatcher.event.events.InputVariablesInitedEvent;
import ai.metaheuristic.ai.dispatcher.event.events.InternalFunctionQueueCleanByExecContextIdEvent;
import ai.metaheuristic.ai.dispatcher.event.events.InternalFunctionQueueCleanByTaskIdsEvent;
import ai.metaheuristic.ai.dispatcher.event.events.TaskWithInternalContextEvent;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorTopLevelService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextFSM;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context_variable_state.ExecContextVariableStateTopLevelService;
import ai.metaheuristic.ai.dispatcher.repositories.SourceCodeRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeCache;
import ai.metaheuristic.ai.dispatcher.task.TaskFinishingTxService;
import ai.metaheuristic.ai.dispatcher.task.TaskProviderTopLevelService;
import ai.metaheuristic.ai.dispatcher.task.TaskQueue;
import ai.metaheuristic.ai.dispatcher.task.TaskQueueService;
import ai.metaheuristic.ai.dispatcher.task.TaskSyncService;
import ai.metaheuristic.ai.dispatcher.task.TaskTxService;
import ai.metaheuristic.ai.dispatcher.variable.VariableService;
import ai.metaheuristic.ai.dispatcher.variable.VariableSyncService;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.ai.dispatcher.variable.VariableUtils;
import ai.metaheuristic.ai.dispatcher.variable_global.GlobalVariableTxService;
import ai.metaheuristic.ai.exceptions.InternalFunctionException;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.CommonConsts;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.utils.threads.MultiTenantedQueue;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;

/**
 * <p>Error code prefix: {@code 01.706.} (unique to this class).
 *
 * @author Serge
 * Date: 3/15/2020
 * Time: 10:58 PM
 */
@SuppressWarnings("unused")
@Slf4j
@Service
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class TaskWithInternalContextEventService {

    private final TaskWithInternalContextService taskWithInternalContextService;
    private final TaskWithInternalContextTopLevelService taskWithInternalContextTopLevelService;
    private final ExecContextCache execContextCache;
    private final ExecContextFSM execContextFSM;
    private final TaskRepository taskRepository;

    private final TaskTxService taskService;
    private final VariableTxService variableTxService;
    private final InternalFunctionVariableService internalFunctionVariableService;
    private final SourceCodeCache sourceCodeCache;
    private final ExecContextCreatorTopLevelService execContextCreatorTopLevelService;
    private final SourceCodeRepository sourceCodeRepository;
    private final GlobalVariableTxService globalVariableService;
    private final VariableRepository variableRepository;
    private final TaskFinishingTxService taskFinishingTxService;
    private final ApplicationEventPublisher eventPublisher;
    private final VariableService variableTopLevelService;
    private final ExecContextVariableStateTopLevelService execContextVariableStateTopLevelService;
    private final InternalFunctionProcessor internalFunctionProcessor;
    private final ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService segmentReadService;
    private final Globals globals;

    public final MultiTenantedQueue<Long, TaskWithInternalContextEvent> TASK_WITH_INTERNAL_CTX_MTQ =
        new MultiTenantedQueue<>(100, Duration.ofSeconds(0), true, null, this::process);

    // bounds how many internal-function Tasks execute concurrently across the whole dispatcher.
    // The MultiTenantedQueue is now keyed by taskId (one virtual thread per ready Task), so this
    // permit count is the real ceiling on parallel internal-function execution.
    private Semaphore internalFunctionSemaphore;

    @PostConstruct
    public void init() {
        this.internalFunctionSemaphore = new Semaphore(globals.dispatcher.internalFunctionMaxConcurrency, true);
    }

    @SuppressWarnings("MethodMayBeStatic")
    @PreDestroy
    public void onExit() {
        TASK_WITH_INTERNAL_CTX_MTQ.clearQueue();
    }

    public void clearQueue() {
        TASK_WITH_INTERNAL_CTX_MTQ.clearQueue();
    }

    public void putToQueue(final TaskWithInternalContextEvent event) {
        TASK_WITH_INTERNAL_CTX_MTQ.putToQueue(event);
    }

    // An ExecContext was stopped: its Tasks waiting in the queue are taken out of it, and out of TaskQueue, so that the
    // allocator registers them again once the ExecContext is started again. A Task already taken by its thread (waiting
    // for a permit) isn't in the queue any more - processGuarded() skips it.
    // Not @Async: @Async would make this bean a proxy, and through the proxy the public TASK_WITH_INTERNAL_CTX_MTQ field
    // reads null. It is off the stopping thread anyway - the event is published by the @Async AFTER_COMMIT handler
    // EventsBoundedToTx.handleInternalFunctionQueueCleanByExecContextIdTxEvent, and this listener runs on that thread.
    @EventListener
    public void handleInternalFunctionQueueCleanByExecContextIdEvent(InternalFunctionQueueCleanByExecContextIdEvent event) {
        try {
            cleanQueueByExecContextId(event.execContextId());
        }
        catch (Throwable th) {
            log.error("01.706.420 Error while cleaning the internal-function queue of ExecContext #" + event.execContextId(), th);
        }
    }

    private void cleanQueueByExecContextId(Long execContextId) {
        ExecContextImpl execContext = execContextCache.findById(execContextId, true);
        // started again before this event arrived - its queued Tasks are valid again
        if (execContext!=null && execContext.state!=EnumsApi.ExecContextState.STOPPED.code) {
            return;
        }
        final List<TaskWithInternalContextEvent> removed =
                TASK_WITH_INTERNAL_CTX_MTQ.removeEvents(e -> execContextId.equals(e.execContextId));
        removed.forEach(e -> TaskProviderTopLevelService.deregisterTask(e.execContextId, e.taskId));
        log.info("01.706.400 ExecContext #{} was stopped, {} Task(s) taken out of the internal-function queue", execContextId, removed.size());
    }

    // Tasks were reset - set back to INIT / PRE_INIT. A hand-out of one of them is stale: its event, processed, is
    // refused (707.280) and the Task stays registered in TaskQueue, so once it is NONE again the allocator skips it as
    // already registered (703.530), publishes no new event, and nothing runs it. As for a stopped ExecContext, its event
    // is taken out of the queue and the Task out of TaskQueue, so that the allocator registers it again once it is NONE.
    // A Task already taken by its thread isn't in the queue any more - it is still taken out of TaskQueue, and its
    // thread refuses it.
    // Not @Async (see above): it runs on the resetting thread, inside its transaction, and touches no DB - only the
    // queue and TaskQueue. A rollback leaves a Task as it was, NONE, and the allocator registers it again.
    @EventListener
    public void handleInternalFunctionQueueCleanByTaskIdsEvent(InternalFunctionQueueCleanByTaskIdsEvent event) {
        try {
            final List<TaskWithInternalContextEvent> removed =
                    TASK_WITH_INTERNAL_CTX_MTQ.removeEvents(e -> event.taskIds().contains(e.taskId));
            // an external Task stays in TaskQueue - it is offered there again once it is NONE
            final List<Long> deregistered = event.taskIds().stream()
                    .filter(TaskWithInternalContextEventService::isRegisteredAsInternal)
                    .toList();
            deregistered.forEach(taskId -> TaskProviderTopLevelService.deregisterTask(event.execContextId(), taskId));
            log.info("01.706.430 {} Task(s) of ExecContext #{} were reset, {} taken out of the internal-function queue, {} out of TaskQueue",
                    event.taskIds().size(), event.execContextId(), removed.size(), deregistered.size());
        }
        catch (Throwable th) {
            log.error("01.706.440 Error while taking reset Tasks of ExecContext #" + event.execContextId() + " out of the internal-function queue", th);
        }
    }

    private static boolean isRegisteredAsInternal(Long taskId) {
        final TaskQueue.AllocatedTask allocatedTask = TaskQueueService.alreadyRegisteredAsTaskWithSync(taskId);
        return allocatedTask!=null && allocatedTask.queuedTask.execContext==EnumsApi.FunctionExecContext.internal;
    }

    private void process(final TaskWithInternalContextEvent event) {
        TxUtils.checkTxNotExists();

        try {
            internalFunctionSemaphore.acquire();
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("706.070 interrupted while waiting for an internal-function permit, task #{}", event.taskId);
            return;
        }
        try {
            processGuarded(event);
        }
        finally {
            internalFunctionSemaphore.release();
        }
    }

    private void processGuarded(final TaskWithInternalContextEvent event) {
        TxUtils.checkTxNotExists();

        ExecContextImpl execContext = execContextCache.findById(event.execContextId, true);
        if (execContext==null) {
            return;
        }
        // a STOPPED ExecContext is paused: its Task isn't started, and it leaves TaskQueue so that the allocator
        // registers it again once the ExecContext is started again
        if (execContext.state==EnumsApi.ExecContextState.STOPPED.code) {
            log.info("01.706.390 Task #{} isn't started, ExecContext #{} is STOPPED", event.taskId, event.execContextId);
            TaskProviderTopLevelService.deregisterTask(event.execContextId, event.taskId);
            return;
        }
        final ExecContextApiData.SimpleExecContext simpleExecContext = execContext.asSimple();
        ArtifactCleanerAtDispatcher.setBusy();
        try {
            TaskSyncService.getWithSyncVoid(event.taskId,
                    () -> {
                        // a Task dispatched again while it is IN_PROGRESS (its Function has run, the OK comes
                        // asynchronously) or already finished isn't run a second time
                        if (taskWithInternalContextService.preProcessing(simpleExecContext, event.taskId)) {
                            processInternalFunction(simpleExecContext, event.taskId);
                        }
                    });
        }
        catch (InternalFunctionException e) {
            if (e.result.processing != Enums.InternalFunctionProcessing.ok) {
                log.error("706.100 error type: {}, message: {}\n\tsourceCodeId: {}, execContextId: {}",
                        e.result.processing, e.result.error, event.sourceCodeId, event.execContextId);
                final String console = "706.130 Task #" + event.taskId + " was finished with status '" + e.result.processing + "', text of error: " + e.result.error;
                ExecContextSyncService.getWithSyncVoid(event.execContextId,
                        () -> TaskSyncService.getWithSyncVoid(event.taskId,
                                () -> taskFinishingTxService.finishWithErrorWithTx(event.taskId, console)));
            }
        }
        catch (Throwable th) {
            final String es = "706.150 Error while processing the task #"+event.taskId+" with internal function. Error: " + th.getMessage() +
                    ". Cause error: " + (th.getCause()!=null ? th.getCause().getMessage() : " is null.");

            log.error(es, th);
            ExecContextSyncService.getWithSyncVoid(event.execContextId,
                    () -> TaskSyncService.getWithSyncVoid(event.taskId,
                            () -> taskFinishingTxService.finishWithErrorWithTx(event.taskId, es)));
        }
        finally {
            ArtifactCleanerAtDispatcher.notBusy();
        }
    }

    private void processInternalFunction(ExecContextApiData.SimpleExecContext simpleExecContext, Long taskId) {
        TxUtils.checkTxNotExists();
        TaskImpl task = taskRepository.findByIdReadOnly(taskId);
        if (task==null) {
            log.warn("706.180 Task #{} with internal context doesn't exist", taskId);
            return;
        }

        if (task.execState != EnumsApi.TaskExecState.IN_PROGRESS.value) {
            log.error("706.210 Task #"+task.id+" already in progress.");
            return;
        }

        TaskParamsYaml taskParamsYaml = task.getTaskParamsYaml();
        ExecContextParams.Process p = simpleExecContext.paramsYaml.findProcess(taskParamsYaml.task.processCode);
        if (p == null) {
            if (CommonConsts.MH_FINISH_FUNCTION.equals(taskParamsYaml.task.processCode)) {
                ExecContextParams.FunctionDefinition function =
                        new ExecContextParams.FunctionDefinition(CommonConsts.MH_FINISH_FUNCTION, "", EnumsApi.FunctionExecContext.internal, EnumsApi.FunctionRefType.code);
                p = new ExecContextParams.Process(CommonConsts.MH_FINISH_FUNCTION, CommonConsts.MH_FINISH_FUNCTION, CommonConsts.TOP_LEVEL_CONTEXT_ID, function);
            }
            else {
                final String msg = "706.240 can't find process '" + taskParamsYaml.task.processCode + "' in execContext with Id #" + simpleExecContext.execContextId;
                log.warn(msg);
                throw new InternalFunctionException(new InternalFunctionData.InternalFunctionProcessingResult(Enums.InternalFunctionProcessing.process_not_found, msg));
            }
        }

        boolean notSkip = true;
        if (!S.b(p.condition)) {
            // in EvaluateExpressionLanguage.evaluate() we need only to use variableService.setVariableAsNull(v.id)
            // because mh.evaluate doesn't have any output variables
            Object obj = EvaluateExpressionLanguage.evaluate(
                simpleExecContext.execContextId, taskId, taskParamsYaml.task.taskContextId, p.condition,
                internalFunctionVariableService, globalVariableService, variableTxService, variableRepository,
                    (v) -> VariableSyncService.getWithSyncVoidForCreation(v.id,
                            ()-> variableTxService.setVariableAsNull(taskId, v.id)));
            if (obj!=null && !(obj instanceof Boolean)) {
                if (obj instanceof VariableUtils.VariableHolder variableHolder) {
                    obj = extractBooleanFromVariableHolder(variableHolder);
                }
                else {
                    final String es = "706.300 condition '" + p.condition + " has returned not boolean value but " + obj.getClass().getSimpleName();
                    log.error(es);
                    throw new InternalFunctionException(Enums.InternalFunctionProcessing.source_code_is_broken, es);
                }
            }
            notSkip = Boolean.TRUE.equals(obj);
            int i=0;
        }
        if (notSkip) {
            initInputVariableEmptiness(simpleExecContext.execContextId, taskId, taskParamsYaml);
            boolean isLongRunning = internalFunctionProcessor.process(simpleExecContext, taskId, taskParamsYaml.task.taskContextId, taskParamsYaml);
            if (!isLongRunning) {
                taskWithInternalContextService.storeResult(taskId, taskParamsYaml.task.function.code);
            }
        }
        else {
            // plan 078 Phase 0: skipTask marks the Task in its segment's task-state record - that record's lock
            ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks.withLocksVoid(
                    segmentReadService.partRecordIdsOfTasks(simpleExecContext.execContextId, List.of(taskId),
                            ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks.PARTS_TASK_STATE),
                    () -> taskWithInternalContextService.skipTask(taskId));
        }
    }

    private void initInputVariableEmptiness(Long execContextId, Long taskId, TaskParamsYaml taskParamsYaml) {
        List<InputVariablesInitedEvent.InputVariableState> inputStates = new ArrayList<>();
        for (TaskParamsYaml.InputVariable input : taskParamsYaml.task.inputs) {
            if (input.context != EnumsApi.VariableContext.global) {
                Variable sv = variableTxService.getVariable(input.id);
                input.empty = sv.nullified;
            }
            inputStates.add(new InputVariablesInitedEvent.InputVariableState(input.id, input.empty));
        }
        eventPublisher.publishEvent(new InputVariablesInitedEvent(execContextId, taskId, inputStates));
    }

    private Boolean extractBooleanFromVariableHolder(VariableUtils.VariableHolder variableHolder) {
        if (variableHolder.notInited()) {
            throw new InternalFunctionException(Enums.InternalFunctionProcessing.source_code_is_broken,
                    "706.330 condition variable is not initialized");
        }
        String strValue;
        if (variableHolder.variable != null) {
            strValue = variableTxService.getVariableDataAsString(variableHolder.variable.id);
        } else if (variableHolder.globalVariable != null) {
            strValue = globalVariableService.getVariableDataAsString(variableHolder.globalVariable.id);
        } else {
            throw new InternalFunctionException(Enums.InternalFunctionProcessing.source_code_is_broken,
                    "706.360 both local and global variables are null in condition variable holder");
        }
        return Boolean.parseBoolean(strValue);
    }

}
