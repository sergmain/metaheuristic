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

package ai.metaheuristic.ai.dispatcher.exec_context_task_state;

import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.data.TaskData;
import ai.metaheuristic.ai.dispatcher.event.events.TransferStateFromTaskQueueToExecContextEvent;
import ai.metaheuristic.ai.dispatcher.event.events.UpdateTaskExecStatesInExecContextEvent;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextOperationStatusWithTaskList;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskExecStateService;
import ai.metaheuristic.ai.dispatcher.task.TaskProviderTopLevelService;
import ai.metaheuristic.ai.dispatcher.task.TaskQueue;
import ai.metaheuristic.ai.dispatcher.task.TaskSyncService;
import ai.metaheuristic.commons.exceptions.CommonRollbackException;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.OperationStatusRest;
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

import java.time.Duration;
import java.util.*;

/**
 * @author Serge
 * Date: 12/18/2020
 * Time: 6:37 PM
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ExecContextTaskStateService {

    private final ExecContextTaskStateTxService execContextTaskStateService;
    private final TaskRepository taskRepository;
    private final ExecContextCache execContextCache;
    private final TaskExecStateService taskExecStateService;
    // 076 Phase 7: the lock set of a state change - the task-state records of its Tasks' segments
    private final ExecContextSegmentReadService segmentReadService;


    private final MultiTenantedQueue<Long, TransferStateFromTaskQueueToExecContextEvent> threadedPoolMap =
        new MultiTenantedQueue<>(2, Duration.ZERO, false, "TransferStateFromTaskQueueToExecContext-",
            this::transferStateFromTaskQueueToExecContext);

    private final MultiTenantedQueue<Long, UpdateTaskExecStatesInExecContextEvent> updateTaskExecStatesInGraphEventThreadedPool =
        new MultiTenantedQueue<>(100, Duration.ZERO, false, "UpdateTaskExecStatesInGraph-",
            this::updateTaskExecStatesExecContext);

    @PreDestroy
    public void onExit() {
        threadedPoolMap.shutdown();
        updateTaskExecStatesInGraphEventThreadedPool.shutdown();
    }

    @Async
    @EventListener
    public void handleEvent(TransferStateFromTaskQueueToExecContextEvent event) {
        threadedPoolMap.putToQueue(event);
    }

    @Async
    @EventListener
    public void handleEvent(UpdateTaskExecStatesInExecContextEvent event) {
        updateTaskExecStatesInGraphEventThreadedPool.putToQueue(event);
    }

    public void updateTaskExecStatesExecContext(UpdateTaskExecStatesInExecContextEvent event) {
        if (event.taskIds.isEmpty()) {
            return;
        }
        ExecContextImpl ec = execContextCache.findById(event.execContextId, true);
        if (ec==null) {
            return;
        }
        try {
            List<TaskData.TaskWithStateAndTaskContextId> taskWithStates = new ArrayList<>(event.taskIds.size()+10);
            log.debug("call ExecContextTaskStateTopLevelService.updateTaskExecStatesExecContext({}, {})", event.execContextId, taskWithStates);
            // 041 Phase 9: neither the whole graph nor the whole task-state record is loaded; a Task whose segment state
            // already equals its MH_TASK state is skipped inside the segment state change (SegmentStateChange.apply)
            for (Long taskId : event.taskIds) {
                TaskImpl task = taskRepository.findByIdReadOnly(taskId);
                if (task==null) {
                    continue;
                }
                if (!event.execContextId.equals(task.execContextId)) {
                    log.error("417.020 (!execContextId.equals(task.execContextId))");
                    continue;
                }
                final EnumsApi.TaskExecState taskExecState = EnumsApi.TaskExecState.from(task.execState);
                TaskParamsYaml taskParams = task.getTaskParamsYaml();
                taskWithStates.add(new TaskData.TaskWithStateAndTaskContextId(taskId, taskExecState, taskParams.task.taskContextId));
            }
            if (!taskWithStates.isEmpty()) {
                // 076 Phase 7: the task-state records of the Tasks' segments; those of the closure and of the joins come
                // through the retry (SegmentLocks). Was: ExecContextTaskStateSyncService.getWithSyncNullable(ec.id, ...)
                SegmentLocks.withLocks(segmentReadService.partRecordIdsOfTasks(ec.id,
                                taskWithStates.stream().map(t -> t.taskId).toList(), SegmentLocks.PARTS_TASK_STATE),
                    () -> updateTaskExecStatesExecContext(event.execContextId, taskWithStates));
            }

        }
        catch (CommonRollbackException e) {
            if (e.status== EnumsApi.OperationStatus.ERROR) {
                log.error("01.417.015 Error "+e.getErrorMessage(), e);
            }
        }
        catch (Throwable th) {
            log.error("417.020 Error, need to investigate ", th);
        }
    }

    private OperationStatusRest updateTaskExecStatesExecContext(Long execContextId, List<TaskData.TaskWithStateAndTaskContextId> taskWithStates) {
        final ExecContextOperationStatusWithTaskList status = execContextTaskStateService.updateTaskExecStatesInGraph(execContextId, taskWithStates);
        persistSkippedTasksInDb(status.childrenTasks);
        return status.status;
    }

    public void transferStateFromTaskQueueToExecContext(TransferStateFromTaskQueueToExecContextEvent event) {
        try {
            log.debug("call ExecContextTaskStateTopLevelService.transferStateFromTaskQueueToExecContext({})", event.execContextId);
            int i = 1;
            long mills = System.currentTimeMillis();
            do {
                // 076 Phase 7: the task-state records of the segments of the Tasks in the groups ready for transferring, as
                // read before the transaction; the transaction re-reads the groups, and what it finds more comes through
                // the retry. Was: ExecContextTaskStateSyncService.getWithSync(event.execContextId, ...)
                TaskQueue.TaskGroups taskGroup = SegmentLocks.withLocks(transferLockSet(event.execContextId),
                    ()-> transferStateFromTaskQueueToExecContext(event.execContextId));
                if (taskGroup.groups.isEmpty()) {
                    break;
                }
                if (System.currentTimeMillis() - mills > 1_000) {
                    break;
                }
                i++;
            } while (true);
            log.info("417.060 transferStateFromTaskQueueToExecContext() was completed in {} loops within {} milliseconds", i-1, System.currentTimeMillis() - mills);
        } catch (Throwable th) {
            log.error("Error, need to investigate ", th);
        }
    }

    /**
     * Persists the to-be-SKIPPED task rows OUTSIDE any open Tx: each per-task write runs in its own
     * @Transactional method wrapped by the per-task lock (getWithSyncVoid), so the lock spans the commit
     * and serializes with variable-init's per-task locked Tx. The graph update committed in a separate Tx
     * (in the TxService); the transient graph/DB split is absorbed by reconciliation.
     */
    private void persistSkippedTasksInDb(Set<TaskData.TaskWithState> skippedTasks) {
        for (TaskData.TaskWithState t : skippedTasks) {
            if (t.state != EnumsApi.TaskExecState.SKIPPED) {
                // rn only SKIPPED state must go here
                throw new IllegalStateException("(t.state!=SKIPPED)");
            }
            if (taskRepository.findByIdReadOnly(t.taskId) == null) {
                log.error("305.200 Graph state is compromised, found task in graph but it doesn't exist in db");
                continue;
            }
            TaskSyncService.getWithSyncVoid(t.taskId,
                () -> taskExecStateService.updateTaskExecStates(t.taskId, EnumsApi.TaskExecState.SKIPPED, true));
        }
    }

    /** 076 Phase 7: the task-state records of the segments of the Tasks in the groups now ready for transferring. */
    private Map<ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part, Set<Long>> transferLockSet(Long execContextId) {
        final List<Long> taskIds = new ArrayList<>();
        for (TaskQueue.TaskGroup group : TaskProviderTopLevelService.getTaskGroupForTransferring(execContextId).groups) {
            for (TaskQueue.AllocatedTask task : group.tasks) {
                if (task != null) {
                    taskIds.add(task.queuedTask.taskId);
                }
            }
        }
        return segmentReadService.partRecordIdsOfTasks(execContextId, taskIds, SegmentLocks.PARTS_TASK_STATE);
    }

    public TaskQueue.TaskGroups transferStateFromTaskQueueToExecContext(Long execContextId) {
        try {
            ExecContextImpl ec = execContextCache.findById(execContextId, true);
            if (ec==null) {
                return TaskQueue.EMPTY;
            }
            // 041 Phase 9: the whole graph is no longer loaded - states go into segments
            final ExecContextTaskStateTxService.TransferStateResult result = execContextTaskStateService.transferStateFromTaskQueueToExecContext(execContextId);
            result.taskGroups().reset();
            persistSkippedTasksInDb(result.skippedTasks());
            return result.taskGroups();
        } catch (CommonRollbackException e) {
            return TaskQueue.EMPTY;
        }
    }

}
