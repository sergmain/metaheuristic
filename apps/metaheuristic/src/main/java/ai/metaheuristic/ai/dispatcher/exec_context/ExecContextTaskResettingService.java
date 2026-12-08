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
import ai.metaheuristic.ai.dispatcher.event.EventPublisherService;
import ai.metaheuristic.ai.dispatcher.event.events.SetTaskExecStateInQueueTxEvent;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentStateTxService;
import ai.metaheuristic.ai.dispatcher.southbridge.AssetFileService;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskFinishingTxService;
import ai.metaheuristic.ai.dispatcher.task.TaskSyncService;
import ai.metaheuristic.ai.dispatcher.task.TaskTxService;
import ai.metaheuristic.ai.dispatcher.variable.VariableSyncService;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.exceptions.CommonRollbackException;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * @author Serge
 * Date: 10/15/2020
 * Time: 9:02 AM
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ExecContextTaskResettingService {

    private final ExecContextCache execContextCache;
    private final VariableTxService variableTxService;
    private final AssetFileService assetFileService;
    private final TaskRepository taskRepository;
    private final TaskTxService taskTxService;
    private final EventPublisherService eventPublisherService;
    private final TaskFinishingTxService taskFinishingTxService;
    private final ExecContextSegmentStateTxService segmentStateTxService;

    @Transactional(rollbackFor =  CommonRollbackException.class)
    public void resetTasksWithErrorForRecovery(Long execContextId, List<TaskData.TaskWithRecoveryStatus> statuses) {
        ExecContextSyncService.checkWriteLockPresent(execContextId);

        ExecContextImpl ec = execContextCache.findById(execContextId);
        if (ec==null) {
            return;
        }

        // 041 Phase 9: the whole-ExecContext task-state record is no longer read - the recovered state and the tries go
        // into the Task's segment (ExecContextSegmentStateTxService.resetForRecovery)

        for (TaskData.TaskWithRecoveryStatus status : statuses) {
            if (status.targetState== EnumsApi.TaskExecState.ERROR) {
                // console is null because an actual text of error was specified with TaskExecState.ERROR_WITH_RECOVERY
                TaskSyncService.getWithSyncVoid(status.taskId,
                        ()-> taskFinishingTxService.finishWithError(status.taskId, null, EnumsApi.TaskExecState.ERROR));
            }
            else if (status.targetState==EnumsApi.TaskExecState.NONE) {
                TaskSyncService.getWithSyncVoid(status.taskId, ()->resetTask(ec, status.taskId, EnumsApi.TaskExecState.NONE));

                segmentStateTxService.resetForRecovery(execContextId, status.taskId, status.targetState, status.triesWasMade);
                // A Task state lives in two stores, and assignment reads the GRAPH one:
                // ExecContextGraphService.findAllForAssigning() returns only NONE / CHECK_CACHE vertices.
                // resetTask() above writes the DB state and the task queue but not the graph, so without
                // this line the vertex keeps ERROR_WITH_RECOVERY and the Task the DB now calls ready is
                // never a candidate for assignment again - the ExecContext stalls with no error anywhere.
                // The ERROR branch above needs no equivalent: finishWithError() publishes
                // UpdateTaskExecStatesInExecContextTxEvent, which carries its state into the graph.
                // Both stores move inside this one transaction, so nothing can observe them disagreeing.

                // A Task's state lives in two stores, and assignment reads the GRAPH one:
                // ExecContextGraphService.findAllForAssigning() returns only NONE / CHECK_CACHE vertices.
                // resetTask() above writes the DB state and the task queue but not the graph, so without
                // this line the vertex keeps ERROR_WITH_RECOVERY and the Task the DB now calls ready is
                // never a candidate for assignment again - the ExecContext stalls with no error anywhere.
                // The ERROR branch above needs no equivalent: finishWithError() publishes
                // UpdateTaskExecStatesInExecContextTxEvent, which carries its state into the graph.
                // Both stores move inside this one transaction, so nothing can observe them disagreeing.
            }
            else {
                throw new IllegalStateException("status.targetState==");
            }
        }
    }

    @Transactional
    public void resetTaskWithTx(Long execContextId, Long taskId) {
        TaskSyncService.checkWriteLockNotPresent(taskId);

        ExecContextImpl execContext = execContextCache.findById(execContextId);
        if (execContext==null) {
            return;
        }
        TaskSyncService.getWithSyncVoid(taskId, ()->resetTask(execContext, taskId));
    }

    @Nullable
    public String resetTask(ExecContextImpl execContext, Long taskId) {
        return resetTask(execContext, taskId, null);
    }

    @Nullable
    public String resetTask(ExecContextImpl execContext, Long taskId, EnumsApi.@Nullable TaskExecState targetExecState) {
        TxUtils.checkTxExists();
        ExecContextSyncService.checkWriteLockPresent(execContext.id);
        TaskSyncService.checkWriteLockPresent(taskId);

        TaskImpl task = taskRepository.findById(taskId).orElse(null);
        log.info("155.080 Start re-setting task #{}", taskId);
        log.warn("999.020 resetTask: task #{}, targetExecState: {}, execContextId: {}", taskId, targetExecState, execContext.id);
//        log.warn("999.021 resetTask caller stack for task #{}:", taskId, new Exception("stack trace"));
        if (task == null) {
            log.error("155.120 Found a non-existed task, graph consistency for ExecContext#{} is failed", execContext.id);
            execContext.completedOn = System.currentTimeMillis();
            execContext.state = EnumsApi.ExecContextState.ERROR.code;
            return null;
        }
        // 072 Phase 12 (2.2.10): a record of another ExecContext is a reference in this one - it becomes real before a
        // reset writes it (TaskResetTxService does that), never written in place
        ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextMaterializeTxService.checkOwnRecord(execContext.id, task);

        TaskParamsYaml taskParams = task.getTaskParamsYaml();
        final ExecContextParams.Process process = execContext.getExecContextParamsYaml().findProcess(taskParams.task.processCode);
        if (process==null) {
            throw new CommonRollbackException("155.160 Process '" + taskParams.task.processCode + "' wasn't found", EnumsApi.OperationStatus.ERROR);
        }

        task.setFunctionExecResults(null);
        task.setCoreId(null);
        task.setAssignedOn(null);
        task.setCompleted(0);
        task.setCompletedOn(null);
        if (targetExecState==null) {
            task.execState = process.cache != null && process.cache.enabled ? EnumsApi.TaskExecState.CHECK_CACHE.value : EnumsApi.TaskExecState.NONE.value;
        }
        else {
            task.execState = targetExecState.value;
        }
        task.setResultReceived(0);
        task.setResultResourceScheduledOn(0);

        // Clear the fromCache flag so the task is no longer marked as served from cache.
        // Output variables are reset below, so the cached data is gone — the flag must reflect that.
        taskParams.task.fromCache = false;
        // The output Variables are reset below (inited=false), so none of the outputs is uploaded any more. A stale
        // uploaded=true would let the Task count its outputs as delivered on its next result, before the new upload.
        taskParams.task.outputs.forEach(o -> o.uploaded = false);
        task.updateParams(taskParams);

        // 072 Phase 12: was taskTxService.save(task);
        taskTxService.save(task, execContext.id);
        for (TaskParamsYaml.OutputVariable output : taskParams.task.outputs) {
            if (output.context== EnumsApi.VariableContext.global) {
                throw new CommonRollbackException("155.200 (output.context== EnumsApi.VariableContext.global)", EnumsApi.OperationStatus.ERROR);
            }
            // Route through AssetFileService so the on-disk Southbridge cache file is invalidated
            // alongside the DB-side reset. See AssetFileService javadoc for ordering rationale.
            VariableSyncService.getWithSyncVoidForCreation(output.id, ()-> assetFileService.resetVariable(execContext.id, output.id));
        }

        // logic behind this event doesn't do anything to other Tasks in DAG
        eventPublisherService.publishSetTaskExecStateInQueueTxEvent(
                new SetTaskExecStateInQueueTxEvent(task.execContextId, task.id, EnumsApi.TaskExecState.from(task.execState), null, null, null));

        log.info("155.240 task #{} and its output variables were re-setted to initial state", taskId);

        return taskParams.task.taskContextId;
    }

}
