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
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.event.EventPublisherService;
import ai.metaheuristic.ai.dispatcher.event.events.CheckTaskCanBeFinishedTxEvent;
import ai.metaheuristic.ai.dispatcher.event.events.InternalFunctionQueueCleanByExecContextIdTxEvent;
import ai.metaheuristic.ai.dispatcher.event.events.RegisterFunctionCodesForStartedExecContextTxEvent;
import ai.metaheuristic.ai.dispatcher.event.events.UpdateExecContextStatusEvent;
import ai.metaheuristic.ai.dispatcher.signal_bus.ScopeRef;
import ai.metaheuristic.ai.dispatcher.signal_bus.events.ExecContextStateSignalTxEvent;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.ai.yaml.communication.processor.ProcessorCommParamsYaml;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.OperationStatusRest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * @author Serge
 * Date: 1/18/2020
 * Time: 3:34 PM
 */
@SuppressWarnings("DuplicatedCode")
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ExecContextFSM {

    private final ExecContextCache execContextCache;
    private final TaskRepository taskRepository;
    private final ExecContextReconciliationTxService execContextReconciliationTxService;
    private final EventPublisherService eventPublisherService;
    private final ApplicationEventPublisher applicationEventPublisher;

    @Transactional
    public void toFinished(Long execContextId) {
        ExecContextImpl execContext = execContextCache.findById(execContextId);
        if (execContext == null) {
            return;
        }
        toFinished(execContext);
    }

    public void toFinished(ExecContextImpl execContext) {
        TxUtils.checkTxExists();
        ExecContextSyncService.checkWriteLockPresent(execContext.id);
        toStateWithCompletion(execContext, EnumsApi.ExecContextState.FINISHED);
    }

    public void toError(ExecContextImpl execContext) {
        TxUtils.checkTxExists();
        ExecContextSyncService.checkWriteLockPresent(execContext.id);
        toStateWithCompletion(execContext, EnumsApi.ExecContextState.ERROR);
    }

    public void toState(Long execContextId, EnumsApi.ExecContextState state) {
        TxUtils.checkTxExists();
        ExecContextSyncService.checkWriteLockPresent(execContextId);
        ExecContextImpl execContext = execContextCache.findById(execContextId);
        if (execContext==null) {
            return;
        }
        if (execContext.state!=state.code) {
            execContext.setState(state.code);
            execContextCache.save(execContext);
            publishExecContextStateSignal(execContext, state);
        }
    }

    @Transactional
    public OperationStatusRest changeExecContextStateWithTx(EnumsApi.ExecContextState execState, Long execContextId, Long companyUniqueId) {
        if (execState== EnumsApi.ExecContextState.STARTED) {
            eventPublisherService.publishRegisterFunctionCodesForStartedExecContextTxEvent(
                new RegisterFunctionCodesForStartedExecContextTxEvent(execContextId));
        }
        else if (execState== EnumsApi.ExecContextState.STOPPED) {
            // the Tasks of a stopped ExecContext, waiting in the internal-function queue, are taken out of it once this
            // transaction has committed - TaskWithInternalContextEventService.handleInternalFunctionQueueCleanByExecContextIdEvent
            eventPublisherService.publishInternalFunctionQueueCleanByExecContextIdTxEvent(
                new InternalFunctionQueueCleanByExecContextIdTxEvent(execContextId));
        }
        return changeExecContextState(execState, execContextId, companyUniqueId);
    }

    private OperationStatusRest changeExecContextState(EnumsApi.ExecContextState execState, Long execContextId, Long companyUniqueId) {
        ExecContextSyncService.checkWriteLockPresent(execContextId);

        ExecContextImpl execContext = execContextCache.findById(execContextId);
        if (execContext == null) {
            return new OperationStatusRest(EnumsApi.OperationStatus.ERROR, "303.040 execContext wasn't found, execContextId: " + execContextId);
        }
        // read before the state is changed below
        final boolean stoppedToStarted = execContext.state == EnumsApi.ExecContextState.STOPPED.code && execState == EnumsApi.ExecContextState.STARTED;
        if (execContext.state != execState.code) {
            execContext.setState(execState.code);
            execContextCache.save(execContext);
        }
        // The signal carries the ExecContext's CURRENT state, not a transition, so a request that found it
        // already in the target state still has something true to announce - and that announcement is the
        // only way a consumer holding a stale entry is brought back into agreement. Pressing Start on an
        // ExecContext already STARTED published nothing, which is what left EC #293 showing STOPPED with no
        // way to clear it. Only the announcement is unconditional here; the write above stays guarded.
        // The engine-driven transitions (toState, toStateWithCompletion) keep their guards deliberately:
        // they fire constantly, and re-announcing an unchanged state there would be noise. This method is
        // reached only from an explicit target-state request, so the volume is one signal per user action.
        publishExecContextStateSignal(execContext, execState);

        // A resumed ExecContext is reconciled at once: the states of its Tasks in the queue and in the graph are brought in
        // line with MH_TASK now, not at the scheduler's next pass (up to 630 s). A plain event, not a Tx-bound one: the
        // reconciliation reads Tasks, the queue and the graph, not this ExecContext's state, so it doesn't wait for this
        // commit; the status update after it takes the ExecContext's lock, which the caller holds until this transaction has
        // committed.
        if (stoppedToStarted) {
            applicationEventPublisher.publishEvent(new UpdateExecContextStatusEvent(execContextId));
        }

        return OperationStatusRest.OPERATION_STATUS_OK;
    }

    private void toStateWithCompletion(ExecContextImpl execContext, EnumsApi.ExecContextState state) {
        if (execContext.state != state.code) {
            execContext.setCompletedOn(System.currentTimeMillis());
            execContext.setState(state.code);
            execContextCache.save(execContext);
            publishExecContextStateSignal(execContext, state);
        } else if (execContext.state!= EnumsApi.ExecContextState.FINISHED.code && execContext.completedOn != null) {
            log.error("303.080 Integrity failed, current state: {}, new state: {}, but execContext.completedOn!=null",
                    execContext.state, state.code);
        }
    }

    private void publishExecContextStateSignal(ExecContextImpl execContext, EnumsApi.ExecContextState state) {
        java.util.Map<String, Object> info = new java.util.LinkedHashMap<>();
        info.put("state", state.code);
        info.put("stateName", state.name());
        info.put("sourceCodeId", execContext.sourceCodeId);
        try {
            String uid = execContext.getExecContextParamsYaml().sourceCodeUid;
            if (uid != null) {
                info.put("sourceCodeUid", uid);
            }
        } catch (RuntimeException ignore) {
            // params YAML may not be parseable in all paths; sourceCodeUid is optional
        }
        info.put("startedAt", execContext.createdOn);
        if (execContext.completedOn != null) {
            info.put("completedAt", execContext.completedOn);
        }
        applicationEventPublisher.publishEvent(new ExecContextStateSignalTxEvent(
            execContext.id, state.code, new ScopeRef(execContext.companyId), info));
    }

    @Transactional
    public void storeExecResultWithTx(ProcessorCommParamsYaml.ReportTaskProcessingResult.SimpleTaskExecResult result) {
        TxUtils.checkTxExists();
        TaskImpl task = taskRepository.findById(result.taskId).orElse(null);
        if (task==null) {
            log.warn("303.100 Reporting about non-existed task #{}", result.taskId);
            return;
        }
        if (task.resultReceived!=0) {
            return;
        }

        storeExecResult(task, result);

        taskRepository.save(task);
    }

    public void storeExecResult(TaskImpl task, ProcessorCommParamsYaml.ReportTaskProcessingResult.SimpleTaskExecResult result) {
        task.setFunctionExecResults(result.getResult());
        task.setResultReceived(1);
        // the outputs are due from now on - TaskRepository.findForMissingResultVariables asks for a resend only when they are
        // still missing 15 s later
        task.setResultResourceScheduledOn(System.currentTimeMillis());

        eventPublisherService.publishCheckTaskCanBeFinishedTxEvent(new CheckTaskCanBeFinishedTxEvent(task.execContextId, task.id));
    }

    public void updateExecContextStatus(Long execContextId, ExecContextData.ReconciliationStatus status) {
        ExecContextSyncService.checkWriteLockPresent(execContextId);
        execContextReconciliationTxService.finishReconciliation(status);
    }

    public List<Long> getAllByProcessorIdIsNullAndExecContextIdAndIdIn(Long execContextId, List<ExecContextData.TaskVertex> vertices, int page) {
        final List<Long> idsForSearch = ExecContextUtils.getIdsForSearch(vertices, page, 20);
        if (idsForSearch.isEmpty()) {
            return List.of();
        }
        return taskRepository.findForAssigning(execContextId, idsForSearch);
    }

}
