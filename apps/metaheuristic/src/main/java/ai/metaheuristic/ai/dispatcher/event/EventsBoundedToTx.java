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

package ai.metaheuristic.ai.dispatcher.event;

import ai.metaheuristic.ai.dispatcher.event.events.*;
import ai.metaheuristic.api.EnumsApi;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * @author Serge
 * Date: 12/20/2020
 * Time: 2:01 AM
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class EventsBoundedToTx {

    private final ApplicationEventPublisher eventPublisher;
    private final DispatcherEventService dispatcherEventService;

    // TransactionPhase.AFTER_COMMIT

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleSetTaskExecStateTxEvent(SetTaskExecStateInQueueTxEvent event) {
        log.debug("call EventsBoundedToTx.handleSetTaskExecStateTxEvent(execContextId:#{}, taskId:#{}, state:{})", event.execContextId, event.taskId, event.state);

        // logic behind this event doesn't do anything to other Tasks in DAG
        // event will land at ai.metaheuristic.ai.dispatcher.task.TaskProviderTopLevelService.setTaskExecStateInQueue
        eventPublisher.publishEvent(event.to());

        if (EnumsApi.TaskExecState.isFinishedState(event.state)) {
            // This is for logging of MH internal event, Doesn't do actual business logic
            dispatcherEventService.publishTaskEvent(
                (event.state == EnumsApi.TaskExecState.ERROR ? EnumsApi.DispatcherEventType.TASK_ERROR : EnumsApi.DispatcherEventType.TASK_FINISHED).name(),
                    event.coreId, event.taskId,
                    event.execContextId, event.context, event.funcCode);
        }
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleCheckTaskCanBeFinishedTxEvent(CheckTaskCanBeFinishedTxEvent event) {
        log.debug("call EventsBoundedToTx.handleCheckTaskCanBeFinishedTxEvent(execContextId:#{}, taskId:#{})", event.execContextId, event.taskId);
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleTaskFailedWithRecoveryTxEvent(TaskFailedWithRecoveryTxEvent event) {
        // event will land at ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTaskResettingTopLevelService#handleTaskFailedWithRecoveryEvent
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleVariableUploadedTxEvent(VariableUploadedTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleTaskCreatedTxEvent(TaskCreatedTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleUpdateTaskExecStatesInGraphTxEvent(UpdateTaskExecStatesInExecContextTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleStartTaskProcessingTxEvent(StartTaskProcessingTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleSetVariableReceivedTxEvent(SetVariableReceivedTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleProcessDeletedExecContextTxEvent(ProcessDeletedExecContextTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleTaskQueueCleanByExecContextIdTxEvent(TaskQueueCleanByExecContextIdTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleDeleteExecContextTxEvent(DeleteExecContextTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleDeleteExecContextInListTxEvent(DeleteExecContextInListTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleUnAssignTaskTxEventAfterCommit(UnAssignTaskTxAfterCommitEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleUnAssignTaskTxEventAfterCommit(FindUnassignedTasksAndRegisterInQueueTxEvent event) {
        eventPublisher.publishEvent(new FindUnassignedTasksAndRegisterInQueueEvent());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleInitVariablesTxEventAfterCommit(InitVariablesTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleChangeTaskStateToInitForChildrenTasksTxEventAfterCommit(ChangeTaskStateToInitForChildrenTasksTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleRegisterFunctionCodesForStartedExecContextEvent(RegisterFunctionCodesForStartedExecContextTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleInternalFunctionQueueCleanByExecContextIdTxEvent(InternalFunctionQueueCleanByExecContextIdTxEvent event) {
        // the STOPPED state is committed before the queue is cleaned - a Task taken from the queue after that sees it
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleNewWebsocketTxEvent(NewWebsocketTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleVaultEntryChangedTxEvent(VaultEntryChangedTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleExecutionGateChangedTxEvent(ExecutionGateChangedTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    // TransactionPhase.AFTER_ROLLBACK

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_ROLLBACK)
    public void handleUnAssignTaskTxEvent(UnAssignTaskTxEvent event) {
        eventPublisher.publishEvent(event.to());
    }

    // TransactionPhase.AFTER_COMPLETION

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION)
    public void handleResourceCloseTxEvent(ResourceCloseTxEvent event) {
        eventPublisher.publishEvent(event.to());
        event.clean();
    }

}
