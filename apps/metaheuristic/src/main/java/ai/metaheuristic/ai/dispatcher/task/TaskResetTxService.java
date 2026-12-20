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
import ai.metaheuristic.ai.dispatcher.event.EventPublisherService;
import ai.metaheuristic.ai.dispatcher.event.events.FindUnassignedTasksAndRegisterInQueueTxEvent;
import ai.metaheuristic.ai.dispatcher.event.events.InternalFunctionQueueCleanByTaskIdsEvent;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTaskResettingService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentStateTxService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentTxService;
import ai.metaheuristic.ai.dispatcher.internal_functions.InternalFunctionRegisterService;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.commons.utils.ContextUtils;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.dispatcher.InternalFunction;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * @author Sergio Lissner
 * Date: 3/7/2026
 * Time: 2:14 PM
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class TaskResetTxService {

    private final ExecContextCache execContextCache;
    private final ExecContextTaskResettingService execContextTaskResettingService;
    private final EventPublisherService eventPublisherService;
    private final TaskRepository taskRepository;
    private final InternalFunctionRegisterService internalFunctionRegisterService;
    private final TaskFinishingTxService taskFinishingTxService;
    private final VariableRepository variableRepository;
    private final ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService segmentReadService;
    private final ExecContextSegmentTxService segmentTxService;
    private final ExecContextSegmentStateTxService segmentStateTxService;
    private final ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextMaterializeTxService materializeTxService;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional
    public void resetTaskAndExecContextTx(Long execContextId, Long taskId) {
        resetTaskAndExecContext(execContextId, taskId);
    }

    // 072 Phase 12: the parameter was `Long taskId`; the reset runs on the real id of the requested Task (below)
    public void resetTaskAndExecContext(Long execContextId, Long requestedTaskId) {
        TxUtils.checkTxExists();

        ExecContextSyncService.checkWriteLockPresent(execContextId);
        ExecContextImpl ec = execContextCache.findById(execContextId);
        if (ec == null) {
            return;
        }
        // 076 Phase 7: no ExecContext-keyed lock any more - each part record written checks its own lock
        // (SegmentLocks.checkLocked). Was:
        // ExecContextTaskStateSyncService.checkWriteLockPresent(ec.id);
        // ExecContextTaskStateSyncService.checkWriteLockPresent(ec.id);

        // 072 Phase 12 (2.2.8): in a copy by reference, the reset Task and every descendant that is a reference become real
        // first - the reset writes them and their output Variables; nothing to do in an ExecContext with no reference
        final Set<Long> toBeReal = new LinkedHashSet<>();
        toBeReal.add(requestedTaskId);
        segmentReadService.descendants(execContextId, requestedTaskId).forEach(v -> toBeReal.add(v.taskId));
        final Long taskId = materializeTxService.materialize(execContextId, toBeReal).getOrDefault(requestedTaskId, requestedTaskId);

        // Set ExecContext to STARTED if it was FINISHED
        if (ec.state == EnumsApi.ExecContextState.FINISHED.code) {
            ec.setState(EnumsApi.ExecContextState.STARTED.code);
            ec.setCompletedOn(null);
            execContextCache.save(ec);
            log.info("801.200 ExecContext #{} state changed from FINISHED to STARTED", execContextId);
        }

        // Reset the specified task in DB
        String taskContextId = TaskSyncService.getWithSyncNullable(taskId, () ->
            execContextTaskResettingService.resetTask(ec, taskId, EnumsApi.TaskExecState.INIT));

        if (taskContextId==null) {
            log.warn("801.205 Task #{} wasn't found in execContext #{}", taskId, execContextId);
            return;
        }

        // Find all descendant tasks in the DAG (downstream tasks including mh.finish)
        // 041 Phase 11: from the segments
        // 076-ANALYSIS-SEGMENT-READS § 4.3: one LineGraph - the graph records read once, here (after materialize and the
        // reset of the Task), and asked again below for every dynamic-subprocess descendant; nothing writes a line before
        // the loop ends. Was: segmentReadService.descendants(execContextId, taskId) here and once per such descendant -
        // the whole snapshot each time
        final ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService.LineGraph lineGraph =
                segmentReadService.lineGraph(execContextId);
        Set<ExecContextData.TaskVertex> descendants = new LinkedHashSet<>(lineGraph.descendants(taskId));

        List<String > allTaskContextIds = descendants.stream().map(ExecContextData.TaskVertex::getTaskContextId).collect(Collectors.toList());

        log.info("801.210 Found {} descendant tasks to reset for task #{}", descendants.size(), taskId);

        Set<String> dynamicTaskContextIds = new LinkedHashSet<>();
        // 072 Phase 12: per context of a dynamic-subprocess descendant, every Task below such a descendant
        final java.util.Map<String, Set<Long>> belowByContext = new java.util.LinkedHashMap<>();
        for (ExecContextData.TaskVertex descendant : descendants) {
            TaskImpl task = taskRepository.findById(descendant.taskId).orElse(null);
            if (task == null) {
                continue;
            }
            TaskParamsYaml tpy = task.getTaskParamsYaml();
            if (tpy.task.context != EnumsApi.FunctionExecContext.internal) {
                continue;
            }
            InternalFunction internalFunction = internalFunctionRegisterService.get(tpy.task.function.code);
            if (internalFunction == null) {
                String es = S.f("801.210 Internal function #%s wasn't found in Task #%s, will be marked as ERROR", tpy.task.function.code, taskId);
                log.error(es);
                taskFinishingTxService.finishWithError(task.id, es, EnumsApi.TaskExecState.ERROR);
                return;
            }
            if (!internalFunction.isDynamicSubProcesses(ec.asSimple(), tpy, taskId)) {
                continue;
            }
            dynamicTaskContextIds.add(tpy.task.taskContextId);
            final Set<Long> below = belowByContext.computeIfAbsent(tpy.task.taskContextId, k -> new LinkedHashSet<>());
            // 076-ANALYSIS-SEGMENT-READS § 4.3: was segmentReadService.descendants(execContextId, descendant.taskId)
            lineGraph.descendants(descendant.taskId).forEach(x -> below.add(x.taskId));
            log.warn("998.020 Found dynamic-subprocess task #{}, function: {}, context: {}", descendant.taskId, tpy.task.function.code, tpy.task.taskContextId);
        }

        // For each dynamic-subprocess internal function (e.g. mh.batch-line-splitter) among
        // descendants, ALL its sub-process children must be deleted from the graph.
        // When the splitter is reset to PRE_INIT and re-runs, it will recreate new sub-process
        // tasks and variables. Old sub-process tasks and their variables must be removed.
        // A descendant vertex is a sub-process child if its context is a child (at any depth)
        // of one of the dynamicTaskContextIds.
        Set<Long> deletedTaskIds = new LinkedHashSet<>();
        Set<String> deletedCtxIds = new LinkedHashSet<>();
        if (!dynamicTaskContextIds.isEmpty()) {
            // 072 Phase 12: the selection moved to subProcessTasks - was:
            // List<ExecContextData.TaskVertex> forDeletion = descendants.stream()
            //         .filter(v -> isChildOfDynamicContext(v.taskContextId, dynamicTaskContextIds))
            //         .collect(Collectors.toList());
            // 072 Phase 12 Green-1 seam: the contexts only - was:
            // final java.util.Map<String, Set<Long>> belowByContext = new java.util.LinkedHashMap<>();
            // dynamicTaskContextIds.forEach(ctx -> belowByContext.put(ctx, Set.of()));
            List<ExecContextData.TaskVertex> forDeletion = subProcessTasks(descendants, belowByContext);

            if (!forDeletion.isEmpty()) {
                // 041 Phase 11: the splitter's old lines leave the segments (and their joins' records)
                segmentTxService.removeLines(execContextId, forDeletion.stream().map(v -> v.taskId).collect(Collectors.toCollection(LinkedHashSet::new)));
                forDeletion.forEach(v -> {
                    deletedTaskIds.add(v.taskId);
                    deletedCtxIds.add(v.taskContextId);
                    TaskProviderTopLevelService.deregisterTask(execContextId, v.taskId);

                    // Mark task as SKIPPED in DB so async internal function processing won't pick it up
                    TaskSyncService.getWithSyncVoid(v.taskId, () -> {
                        TaskImpl deletedTask = taskRepository.findById(v.taskId).orElse(null);
                        if (deletedTask != null) {
                            deletedTask.setExecState(EnumsApi.TaskExecState.SKIPPED.value);
                            deletedTask.setCompleted(1);
                            deletedTask.setCompletedOn(System.currentTimeMillis());
                            taskRepository.save(deletedTask);
                            log.info("801.213 Set Task #{} execState to SKIPPED (removed from DAG during reset)", v.taskId);
                        }
                    });
                });
                log.info("801.212 Deleted {} sub-process tasks from graph, contexts: {}", forDeletion.size(), deletedCtxIds);
            }
        }

        // Delete variables for all sub-process contexts removed from graph.
        // This removes input variables created by mh.batch-line-splitter for its sub-process children
        // and also output variables of the deleted tasks — all will be recreated when the splitter re-runs.
        for (String ctxId : deletedCtxIds) {
            variableRepository.deleteByExecContextIdAndTaskContextId(execContextId, ctxId);
            log.info("801.213 Deleted variables for removed context {} in execContext #{}", ctxId, execContextId);
        }

        // Reset remaining descendant tasks (those NOT deleted from graph)
        for (ExecContextData.TaskVertex descendant : descendants) {
            if (deletedTaskIds.contains(descendant.taskId)) {
                log.info("801.214 Skipping reset of dynamically-deleted task #{}", descendant.taskId);
                continue;
            }
            TaskSyncService.getWithSyncVoid(descendant.taskId, () ->
                execContextTaskResettingService.resetTask(ec, descendant.taskId, EnumsApi.TaskExecState.PRE_INIT));
            log.info("801.215 Reset descendant task #{}", descendant.taskId);
        }

        // a hand-out of a reset Task is stale - waiting in the internal-function queue, it would be refused and the Task
        // would stay registered in TaskQueue, so nothing would run it once it is NONE again; it is taken back here, the
        // deleted sub-process Tasks' included. Lands at TaskWithInternalContextEventService.handleInternalFunctionQueueCleanByTaskIdsEvent
        final Set<Long> resetTaskIds = new LinkedHashSet<>();
        resetTaskIds.add(taskId);
        descendants.forEach(v -> resetTaskIds.add(v.taskId));
        eventPublisher.publishEvent(new InternalFunctionQueueCleanByTaskIdsEvent(execContextId, resetTaskIds));

        int _=0;

        // Update graph state (ExecContextTaskState)
        // 041 Phase 11: the states go into the segments - the reset Task INIT, every remaining descendant NONE (as the
        // task-state record had them; MH_TASK holds PRE_INIT for the descendants, and the hand-out order after a reset
        // follows the segment states). Tails leaving OK / dead lower their joins' counts; a revived line that was never
        // registered (born SKIPPED) registers itself.
        final List<ai.metaheuristic.ai.dispatcher.data.TaskData.TaskWithStateAndTaskContextId> segmentStates = new java.util.ArrayList<>();
        segmentStates.add(new ai.metaheuristic.ai.dispatcher.data.TaskData.TaskWithStateAndTaskContextId(taskId, EnumsApi.TaskExecState.INIT, taskContextId));
        for (ExecContextData.TaskVertex descendant : descendants) {
            if (deletedTaskIds.contains(descendant.taskId)) {
                // Remove state entry for deleted tasks
                // (041: removed with its line by removeLines)
                continue;
            }
            segmentStates.add(new ai.metaheuristic.ai.dispatcher.data.TaskData.TaskWithStateAndTaskContextId(descendant.taskId, EnumsApi.TaskExecState.NONE, descendant.taskContextId));
        }
        // plan 078 Phase 0: a reset Task is no longer SKIPPED by its condition
        segmentStateTxService.updateTaskExecStatesOfReset(execContextId, segmentStates);

        // Remove stale entries from ExecContextVariableState for deleted tasks
        // so findVariableInAllInternalContexts won't find variables from removed (orphan) tasks
        // 041 Phase 11: the deleted Tasks' entries went with their lines (removeLines)

        // Trigger task assignment so the scheduler picks up the reset tasks
        eventPublisherService.handleFindUnassignedTasksAndRegisterInQueueEvent(new FindUnassignedTasksAndRegisterInQueueTxEvent());
    }

    /**
     * 072 Phase 12 - the descendants a reset removes as sub-process Tasks, in the order of {@code descendants}.
     * {@code belowByContext}: per context of a dynamic-subprocess descendant, every Task below such a descendant. A
     * descendant is selected when it lies below a dynamic-subprocess descendant D and its context is a child (at any
     * depth) of D's context - the lines D made and will make again. Decision 2.1.11: when the reset Task is inside a line
     * of an earlier splitter and a later splitter of the same context is downstream, the rest of the reset Task's own
     * line is a child of that context too but lies above the later splitter - it stays (whole) and is reset; before,
     * it was selected and {@code removeLines} refused the partial line ({@code 01.913.150}).
     */
    static List<ExecContextData.TaskVertex> subProcessTasks(java.util.Collection<ExecContextData.TaskVertex> descendants,
                                                           java.util.Map<String, Set<Long>> belowByContext) {
        // Green-1 (the context only) - was:
        // return descendants.stream()
        //         .filter(v -> isChildOfDynamicContext(v.taskContextId, belowByContext.keySet()))
        //         .collect(Collectors.toList());
        return descendants.stream()
                .filter(v -> belowByContext.entrySet().stream().anyMatch(e ->
                        e.getValue().contains(v.taskId) && isChildOfDynamicContext(v.taskContextId, Set.of(e.getKey()))))
                .collect(Collectors.toList());
    }

    /**
     * Check whether a taskContextId is a child (at any depth) of one of the dynamic-subprocess contexts.
     * Walks up via {@link ContextUtils#deriveParentTaskContextId} until a match is found or root is reached.
     */
    private static boolean isChildOfDynamicContext(String taskContextId, Set<String> dynamicContextIds) {
        String current = taskContextId;
        for (int i = 0; i < 100; i++) {
            String parent = ContextUtils.deriveParentTaskContextId(current);
            if (parent == null) {
                return false;
            }
            if (dynamicContextIds.contains(parent)) {
                return true;
            }
            current = parent;
        }
        return false;
    }

}
