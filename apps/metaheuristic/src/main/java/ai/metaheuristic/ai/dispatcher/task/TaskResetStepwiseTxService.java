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

import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.data.TaskData;
import ai.metaheuristic.ai.dispatcher.event.EventPublisherService;
import ai.metaheuristic.ai.dispatcher.event.events.FindUnassignedTasksAndRegisterInQueueTxEvent;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTaskResettingService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextMaterializeTxService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentStateTxService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentTxService;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.api.EnumsApi;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The transactions of {@link TaskResetStepwiseService} - each one step of a stepwise reset, each called with the
 * ExecContext's lock and the locks of the segments it writes held, and - for a step on one Task - that Task's lock. What
 * each step writes is what {@link TaskResetTxService} writes for that Task in its one transaction.
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class TaskResetStepwiseTxService {

    private final ExecContextCache execContextCache;
    private final ExecContextTaskResettingService execContextTaskResettingService;
    private final ExecContextSegmentStateTxService segmentStateTxService;
    private final ExecContextSegmentTxService segmentTxService;
    private final ExecContextMaterializeTxService materializeTxService;
    private final TaskRepository taskRepository;
    private final VariableRepository variableRepository;
    private final EventPublisherService eventPublisherService;

    /** The references among the reset Tasks become real (072 Phase 12, 2.2.8); reference id -> real id. */
    @Transactional
    public Map<Long, Long> materializeTx(Long execContextId, Set<Long> references) {
        TxUtils.checkTxExists();
        ExecContextSyncService.checkWriteLockPresent(execContextId);
        return materializeTxService.materialize(execContextId, references);
    }

    /**
     * The lines a dynamic-subprocess descendant made leave the segments, their Tasks are SKIPPED and their Variables are
     * deleted - the descendant's re-run makes them again (as {@link TaskResetTxService} does, 801.212 / 801.213).
     */
    @Transactional
    public void removeLinesTx(Long execContextId, List<ExecContextData.TaskVertex> lineTasks) {
        TxUtils.checkTxExists();
        ExecContextSyncService.checkWriteLockPresent(execContextId);
        final Set<Long> taskIds = new LinkedHashSet<>();
        final Set<String> ctxIds = new LinkedHashSet<>();
        lineTasks.forEach(v -> {
            taskIds.add(v.taskId);
            ctxIds.add(v.taskContextId);
        });
        segmentTxService.removeLines(execContextId, taskIds);
        for (Long id : taskIds) {
            TaskProviderTopLevelService.deregisterTask(execContextId, id);
            // SKIPPED, so async internal function processing won't pick it up
            TaskSyncService.getWithSyncVoid(id, () -> {
                final TaskImpl task = taskRepository.findById(id).orElse(null);
                if (task != null) {
                    task.setExecState(EnumsApi.TaskExecState.SKIPPED.value);
                    task.setCompleted(1);
                    task.setCompletedOn(System.currentTimeMillis());
                    taskRepository.save(task);
                }
            });
        }
        for (String ctxId : ctxIds) {
            variableRepository.deleteByExecContextIdAndTaskContextId(execContextId, ctxId);
        }
        log.info("801.340 ExecContext #{}: {} Tasks of the lines of a dynamic sub-process removed, Variables of {} contexts deleted",
                execContextId, taskIds.size(), ctxIds.size());
    }

    /** A descendant of the reset Task: PRE_INIT in MH_TASK, NONE in its segment (801.215). */
    @Transactional
    public void resetDescendantTx(Long execContextId, Long taskId, String taskContextId) {
        TxUtils.checkTxExists();
        ExecContextSyncService.checkWriteLockPresent(execContextId);
        TaskSyncService.checkWriteLockPresent(taskId);
        final ExecContextImpl ec = execContextCache.findById(execContextId);
        if (ec == null) {
            return;
        }
        if (execContextTaskResettingService.resetTask(ec, taskId, EnumsApi.TaskExecState.PRE_INIT) == null) {
            log.warn("801.350 Task #{} wasn't found in ExecContext #{}", taskId, execContextId);
            return;
        }
        // plan 078 Phase 0: a reset Task is no longer SKIPPED by its condition
        segmentStateTxService.updateTaskExecStatesOfReset(execContextId,
                List.of(new TaskData.TaskWithStateAndTaskContextId(taskId, EnumsApi.TaskExecState.NONE, taskContextId)));
    }

    /**
     * The reset Task itself, the last step: the ExecContext goes from FINISHED to STARTED, the Task is INIT in MH_TASK and
     * in its segment, and the scheduler is asked for the Tasks to hand out.
     */
    @Transactional
    public void resetTaskTx(Long execContextId, Long taskId) {
        TxUtils.checkTxExists();
        ExecContextSyncService.checkWriteLockPresent(execContextId);
        TaskSyncService.checkWriteLockPresent(taskId);
        final ExecContextImpl ec = execContextCache.findById(execContextId);
        if (ec == null) {
            return;
        }
        if (ec.state == EnumsApi.ExecContextState.FINISHED.code) {
            ec.setState(EnumsApi.ExecContextState.STARTED.code);
            ec.setCompletedOn(null);
            execContextCache.save(ec);
            log.info("801.360 ExecContext #{} state changed from FINISHED to STARTED", execContextId);
        }
        final String taskContextId = execContextTaskResettingService.resetTask(ec, taskId, EnumsApi.TaskExecState.INIT);
        if (taskContextId == null) {
            log.warn("801.370 Task #{} wasn't found in ExecContext #{}", taskId, execContextId);
            return;
        }
        segmentStateTxService.updateTaskExecStatesOfReset(execContextId,
                List.of(new TaskData.TaskWithStateAndTaskContextId(taskId, EnumsApi.TaskExecState.INIT, taskContextId)));
        eventPublisherService.handleFindUnassignedTasksAndRegisterInQueueEvent(new FindUnassignedTasksAndRegisterInQueueTxEvent());
    }
}
