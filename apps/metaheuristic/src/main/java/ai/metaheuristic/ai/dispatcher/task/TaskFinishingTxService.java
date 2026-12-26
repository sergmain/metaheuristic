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

package ai.metaheuristic.ai.dispatcher.task;

import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.cache.CacheTxService;
import ai.metaheuristic.ai.dispatcher.event.DispatcherEventService;
import ai.metaheuristic.ai.dispatcher.event.EventPublisherService;
import ai.metaheuristic.ai.dispatcher.event.events.*;
import ai.metaheuristic.ai.dispatcher.execution_gate.ExecutionGateService;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.ai.yaml.function_exec.FunctionExecUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.FunctionApiData;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.yaml.snakeyaml.error.YAMLException;

import java.util.List;

/**
 * @author Serge
 * Date: 12/17/2020
 * Time: 7:56 PM
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class TaskFinishingTxService {

    private final DispatcherEventService dispatcherEventService;
    private final TaskTxService taskService;
    private final CacheTxService cacheService;
    private final TaskRepository taskRepository;
    private final TaskProviderTopLevelService taskProviderTopLevelService;
    private final EventPublisherService eventPublisherService;
    private final ApplicationEventPublisher eventPublisher;
    private final TaskExecStateService taskExecStateService;
    private final TaskTxService taskTxService;
    private final ExecutionGateService executionGateService;

    @Transactional
    public void finishAsOkAndStoreVariable(Long taskId, ExecContextParams ecpy) {
        finishAsOk(taskId, ecpy, true);
    }

    @Transactional
    public void finishAsOk(Long taskId) {
        finishAsOk(taskId, null, false);
    }

    private void finishAsOk(Long taskId, @Nullable ExecContextParams ecpy, boolean store) {
        if (store && ecpy==null) {
            throw new IllegalStateException("(store && ecpy==null)");
        }
        TaskSyncService.checkWriteLockPresent(taskId);

        TaskImpl task = taskRepository.findById(taskId).orElse(null);
        if (task==null) {
            log.warn("319.100 Reporting about non-existed task #{}", taskId);
            return;
        }

        eventPublisherService.publishUpdateTaskExecStatesInGraphTxEvent(new UpdateTaskExecStatesInExecContextTxEvent(task.execContextId, List.of(taskId)));

        taskExecStateService.updateTaskExecStates(task, EnumsApi.TaskExecState.OK, true);
        taskTxService.save(task);

        // a Task using an API key that finished OK lets the key's starts per minute grow back - see ApiThrottle
        executionGateService.apiTaskSucceeded(task.execContextId, task.getTaskParamsYaml());

        if (store) {
            TaskParamsYaml tpy = task.getTaskParamsYaml();

            if (tpy.task.cache!=null && tpy.task.cache.enabled) {
                ExecContextParams.Process p = ecpy.findProcess(tpy.task.processCode);
                if (p==null) {
                    log.warn("319.120 Process {} wasn't found", tpy.task.processCode);
                    return;
                }
                cacheService.storeVariables(tpy, p.function);
            }
        }
    }

    @Transactional
    public void finishWithErrorWithTx(Long taskId, String console) {
        finishWithError(taskId, console, EnumsApi.TaskExecState.ERROR_WITH_RECOVERY);
    }

    @Transactional
    public void finishWithErrorWithTx(Long taskId, String console, EnumsApi.TaskExecState targetState) {
        finishWithError(taskId, console, targetState);
    }

    public void finishWithError(Long taskId, @Nullable String console, EnumsApi.TaskExecState targetState) {
        TxUtils.checkTxExists();

        try {
            TaskImpl task = taskRepository.findById(taskId).orElse(null);
            if (task==null) {
                log.warn("319.140 task #{} wasn't found", taskId);
                return;
            }
            if (task.execState==targetState.value && (task.execState==EnumsApi.TaskExecState.ERROR_WITH_RECOVERY.value || task.execState==EnumsApi.TaskExecState.ERROR.value)) {
                log.warn("319.145 task #{} was already finished", taskId);
                return;
            }
            TaskParamsYaml taskParamYaml=null;
            try {
                //noinspection unused
                taskParamYaml = task.getTaskParamsYaml();
            } catch (YAMLException e) {
                String es = S.f("319.160 Task #%s has broken params yaml, error: %s, params:\n%s", task.getId(), e.toString(), task.getParams());
                log.error(es, e.toString());
            }

            finishTaskAsError(task, console, targetState);

            dispatcherEventService.publishTaskEvent(EnumsApi.DispatcherEventType.TASK_ERROR.name(), task.coreId, task.id, task.execContextId,
                    taskParamYaml==null ? null : taskParamYaml.task.context, taskParamYaml==null ? null : taskParamYaml.task.function.code );
        } catch (Throwable th) {
            log.warn("319.165 Error while processing the task #{} with internal function. Error: {}", taskId, th.getMessage());
            log.warn("319.170 Error", th);
            ExceptionUtils.rethrow(th);
        }
    }

    private void finishTaskAsError(TaskImpl task, @Nullable String console, EnumsApi.TaskExecState targetState) {
        log.warn("999.030 finishTaskAsError: task #{}, currentState: {}, targetState: {}, execContextId: {}", task.id, EnumsApi.TaskExecState.from(task.execState), targetState, task.execContextId);
        final boolean updatePossible = targetState.value == task.execState &&
                                       (task.execState == EnumsApi.TaskExecState.ERROR_WITH_RECOVERY.value || task.execState == EnumsApi.TaskExecState.ERROR.value) &&
                                       task.completed!=0 && task.resultReceived!=0 && !S.b(task.functionExecResults);
        if (updatePossible) {
            log.info("319.200 task: #{}, updatePossible: {}", task.id, updatePossible);
            return;
        }
        task.setExecState(targetState.value);
        task.setCompleted(1);
        task.setCompletedOn(System.currentTimeMillis());

        if (S.b(task.functionExecResults)) {
            TaskParamsYaml tpy = task.getTaskParamsYaml();
            if (targetState==EnumsApi.TaskExecState.ERROR && console==null) {
                log.error("319.240 (console==null)");
            }
            FunctionApiData.FunctionExec functionExec = TaskFinishingUtils.buildErrorFunctionExec(tpy.task.function.code, console, targetState);
            task.setFunctionExecResults(FunctionExecUtils.toString(functionExec));
        }
        task.setResultReceived(1);
        task = taskService.save(task);

        eventPublisherService.publishUpdateTaskExecStatesInGraphTxEvent(new UpdateTaskExecStatesInExecContextTxEvent(task.execContextId, List.of(task.id)));
        eventPublisher.publishEvent(new ChangeTaskStateToInitForChildrenTasksTxEvent(task.id));

        setTaskExecStateInQueue(task.execContextId, task.id, targetState);

        if (targetState==EnumsApi.TaskExecState.ERROR_WITH_RECOVERY) {
            // the analyzers read this failure as soon as it is committed - ExecContextTaskResettingTopLevelService.analyzeFailure()
            eventPublisherService.publishTaskFailedWithRecoveryTxEvent(new TaskFailedWithRecoveryTxEvent(task.execContextId, task.id));
        }
    }

    private void setTaskExecStateInQueue(Long execContextId, Long taskId, EnumsApi.TaskExecState state) {
        log.debug("01.319.360 set task #{} as {}", taskId, state);
        TaskQueueSyncStaticService.getWithSyncVoid(()-> {
            boolean b = TaskQueueService.setTaskExecState(execContextId, taskId, state);
            // inform Processors that they can request a new task
            eventPublisher.publishEvent(new NewWebsocketTxEvent(Enums.WebsocketEventType.task));

            log.debug("01.319.400 task #{}, state: {}, result: {}", taskId, state, b);
            if (b) {
                // event will land at ai.metaheuristic.ai.dispatcher.exec_context_task_state.ExecContextTaskStateService#handleEvent
                // logic behind this event doesn't do anything to other Tasks in DAG
                eventPublisher.publishEvent(new TransferStateFromTaskQueueToExecContextEvent(execContextId));
            }
        });
    }


}
