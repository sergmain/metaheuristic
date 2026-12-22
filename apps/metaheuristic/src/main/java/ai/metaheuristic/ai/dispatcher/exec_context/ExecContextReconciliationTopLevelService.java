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

import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.data.TaskData;
import ai.metaheuristic.ai.dispatcher.dispatcher_params.DispatcherParamsTopLevelService;
import ai.metaheuristic.ai.dispatcher.event.events.ChangeTaskStateToInitForChildrenTasksEvent;
import ai.metaheuristic.ai.dispatcher.event.events.UpdateTaskExecStatesInExecContextEvent;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentData;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskProviderTopLevelService;
import ai.metaheuristic.ai.dispatcher.task.TaskQueue;
import ai.metaheuristic.ai.dispatcher.task.TaskTxService;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.task.TaskApiData;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static ai.metaheuristic.api.EnumsApi.FunctionExecContext;
import static ai.metaheuristic.api.EnumsApi.TaskExecState;

/**
 * <p>Error code prefix: {@code 01.307.} (unique to this class).
 *
 * @author Serge
 * Date: 4/20/2021
 * Time: 9:58 PM
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ExecContextReconciliationTopLevelService {

    private final TaskTxService taskTxService;
    private final ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService segmentReadService;
    private final TaskRepository taskRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final DispatcherParamsTopLevelService dispatcherParamsTopLevelService;
    private final ExecContextReadinessStateService execContextReadinessStateService;
    private final ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextReferenceReadService referenceReadService;

    public ExecContextData.ReconciliationStatus reconcileStates(final Long execContextId) {
        TxUtils.checkTxNotExists();
        ExecContextData.ReconciliationStatus status = new ExecContextData.ReconciliationStatus(execContextId);

        if (execContextReadinessStateService.isNotReady(execContextId)) {
            return status;
        }

        // Reconcile states in db and in graph
        // 041 Phase 10: every Task but the root line's head, with its segment state - what the descendants of the one
        // root vertex were in the whole graph. A segmented ExecContext has exactly one root line (SegmentStates.Adjacency).
        final ExecContextSegmentReadService.Snapshot snapshot = segmentReadService.snapshot(execContextId);
        final SegmentData.Line rootLine =
                snapshot.lines().stream().filter(SegmentData.Line::isRoot).findFirst().orElse(null);

        if (rootLine==null) {
            return status;
        }
        final long rootHead = rootLine.head().taskId();
        final Set<TaskData.TaskWithState> vertices = new java.util.HashSet<>();
        for (SegmentData.Line line : snapshot.lines()) {
            for (SegmentData.Vertex v : line.tasks()) {
                if (v.taskId() != rootHead) {
                    vertices.add(new TaskData.TaskWithState(v.taskId(), snapshot.states().getOrDefault(v.taskId(), TaskExecState.NONE)));
                }
            }
        }

        final Map<Long, TaskApiData.TaskState> states = taskTxService.getExecStateOfTasks(execContextId);
        final Map<Long, TaskQueue.AllocatedTask> allocatedTasks = TaskProviderTopLevelService.getTaskExecStates(execContextId);
        // 072 Phase 13: a reference has no Task record of this ExecContext by design (its record is its owner's,
        // terminal and read-only) - not a non-created Task
        final Set<Long> references = referenceReadService.referenceTaskIds(execContextId);

        List<Long> taskIds = new ArrayList<>();
        for (TaskData.TaskWithState tv : vertices) {

            TaskApiData.TaskState taskState = states.get(tv.taskId);
            if (taskState==null && references.contains(tv.taskId)) {
                continue;
            }
            if (taskState==null) {
                status.isNullState.set(true);
            }
            else if (System.currentTimeMillis()- taskState.updatedOn() >5_000 && tv.state.value!= taskState.execState()) {

                TaskQueue.AllocatedTask allocatedTask = allocatedTasks.get(tv.taskId);
                if (allocatedTask==null) {
                    if (taskState.execState() == TaskExecState.IN_PROGRESS.value && tv.state== TaskExecState.NONE) {
                        if (dispatcherParamsTopLevelService.isLongRunning(tv.taskId)) {
                            log.warn("307.030 Found different states for task #{}, db: {}, graph: {}, allocatedTask wasn't found, state of long-running task will be updated in graph",
                                    tv.taskId, TaskExecState.from(taskState.execState()), tv.state);
                            taskIds.add(tv.taskId);
                        }
                        else{
                            // 307.040 Found different states for task #191791, db: IN_PROGRESS, graph: NONE, allocatedTask wasn't found, non-long-running task will be reset
                            log.warn("307.040 Found different states for task #{}, db: {}, graph: {}, allocatedTask wasn't found, non-long-running task will be reset",
                                    tv.taskId, TaskExecState.from(taskState.execState()), tv.state);
                            taskIds.add(tv.taskId);
                        }
                    }
                    else if (taskState.execState() == TaskExecState.NONE.value && tv.state== TaskExecState.CHECK_CACHE) {
                        // 307.060 Found different states for task, db: NONE, graph: CHECK_CACHE, allocatedTask wasn't found
                        // ---> This is a normal situation, will occur after restarting dispatcher
                    }
                    else if (taskState.execState() == TaskExecState.OK.value && tv.state== TaskExecState.CHECK_CACHE) {
                        // 307.055 Found different states for task #375939, db: OK, graph: CHECK_CACHE, allocatedTask wasn't found. trying to update a state of task in execContext.
                        log.warn("307.055 Found different states for task #{}, db: {}, graph: {}, allocatedTask wasn't found. trying to update a state of task in execContextGraph.",
                                tv.taskId, TaskExecState.from(taskState.execState()), tv.state);
                        // this situation can occure if task was stoped, then MH was restarted, and then task was started again
                        taskIds.add(tv.taskId);
                    }
                    else {
                        log.warn("307.060 Found different states for task #{}, db: {}, graph: {}, allocatedTask wasn't found, trying to update a state of task in execContextGraph",
                                tv.taskId, TaskExecState.from(taskState.execState()), tv.state);
                        taskIds.add(tv.taskId);
                    }
                }
                else if (!allocatedTask.assigned) {
                    if (taskState.execState() == TaskExecState.NONE.value &&  tv.state== TaskExecState.CHECK_CACHE && allocatedTask.state==null) {
                        // 307.070 Found different states for task, db: NONE, graph: CHECK_CACHE, assigned: false, state in queue: null
                        // ---> This is a normal situation, will occur after restarting a dispatcher
                        log.warn("307.070 Found different states for task #{}, db: {}, graph: {}, assigned: false, state in queue: null, trying to update a state of task in execContextGraph",
                                tv.taskId, TaskExecState.from(taskState.execState()), tv.state);
                        taskIds.add(tv.taskId);
                    }
                    else if (taskState.execState() == TaskExecState.NONE.value &&  tv.state== TaskExecState.CHECK_CACHE && allocatedTask.state== TaskExecState.NONE) {
                        // 307.080 Found different states for task, db: NONE, graph: CHECK_CACHE, assigned: false, state in queue: null
                        // ---> This is a normal situation, will occur after restarting a dispatcher
                        log.warn("307.080 Found different states for task #{}, db: {}, graph: {}, assigned: false, state in queue: {}, trying to update a state of task in execContextGraph",
                                tv.taskId, TaskExecState.from(taskState.execState()), tv.state, allocatedTask.state);
                        taskIds.add(tv.taskId);
                    }
                    else if (taskState.execState() == TaskExecState.ERROR_WITH_RECOVERY.value &&  tv.state== TaskExecState.NONE && allocatedTask.state== TaskExecState.NONE) {
                        // 307.085 Found different states for task #31786, db: ERROR_WITH_RECOVERY, graph: NONE, assigned: false, state in queue: NONE, required steps are unknown
                        // ---> This is a normal situation, will occur after restarting a dispatcher
                        log.warn("307.085 Found different states for task #{}, db: {}, graph: {}, assigned: false, state in queue: {}, trying to update a state of task in execContextGraph",
                                tv.taskId, TaskExecState.from(taskState.execState()), tv.state, allocatedTask.state);
                        TaskProviderTopLevelService.deregisterTask(execContextId, tv.taskId);
                        taskIds.add(tv.taskId);
                    }
                    else if (taskState.execState() == TaskExecState.ERROR_WITH_RECOVERY.value &&  tv.state==TaskExecState.CHECK_CACHE && allocatedTask.state== TaskExecState.NONE) {
                        // ---> This is a normal situation, will occur after restarting a dispatcher
                        log.warn("307.087 Found different states for task #{}, db: {}, graph: {}, assigned: false, state in queue: {}, trying to update a state of task in execContextGraph",
                                tv.taskId, TaskExecState.from(taskState.execState()), tv.state, allocatedTask.state);
                        TaskProviderTopLevelService.deregisterTask(execContextId, tv.taskId);
                        taskIds.add(tv.taskId);
                    }
                    else if (taskState.execState() == TaskExecState.PRE_INIT.value &&  tv.state== TaskExecState.NONE && allocatedTask.state== TaskExecState.NONE) {
                        // 01.307.090 Found different states for task #2, db: PRE_INIT, graph: NONE, assigned: false, state in queue: NONE
                        // ---> MH_TASK is the source of truth: the Task left NONE there without the queue and the graph following it
                        // (2026-10-28 22:14: 299 Tasks, logged as 307.100 "required steps are unknown")
                        log.warn("01.307.090 Found different states for task #{}, db: {}, graph: {}, assigned: false, state in queue: {}, trying to update a state of task in execContextGraph",
                                tv.taskId, TaskExecState.from(taskState.execState()), tv.state, allocatedTask.state);
                        // the graph alone isn't enough: the entry stays queued as NONE, the hand-out stops at it on every poll
                        // and nothing queued behind it is handed out (TaskHandOutStaleQueueEntryTest)
                        TaskProviderTopLevelService.deregisterTask(execContextId, tv.taskId);
                        taskIds.add(tv.taskId);
                    }
                    else {
                        log.warn("307.100 Found different states for task #{}, db: {}, graph: {}, assigned: false, state in queue: {}, required steps are unknown",
                                tv.taskId, TaskExecState.from(taskState.execState()), tv.state, allocatedTask.state);
                    }
                }
                else if (EnumsApi.TaskExecState.isFinishedState(taskState.execState()) && taskState.execState() ==allocatedTask.state.value) {
                    // ---> This is a normal situation
                    // statuses of tasks are copying from taskQueue when all tasks in a group will be finished. so there is a period of time when the state is as this
                }
                else if (taskState.execState() == TaskExecState.IN_PROGRESS.value &&  tv.state== TaskExecState.CHECK_CACHE && allocatedTask.state== TaskExecState.IN_PROGRESS) {
                    // Found different states for task , db: IN_PROGRESS, graph: CHECK_CACHE, state in queue: IN_PROGRESS
                    // ---> This is a normal situation
                }
                else if (taskState.execState() == TaskExecState.IN_PROGRESS.value &&  tv.state== TaskExecState.NONE && allocatedTask.state== TaskExecState.IN_PROGRESS) {
                    // 307.120 Found different states for task , db: IN_PROGRESS, graph: NONE, state in queue: IN_PROGRESS
                    // ---> This is a normal situation
                }
                else if (taskState.execState() == TaskExecState.IN_PROGRESS.value &&  tv.state== TaskExecState.NONE && allocatedTask.state== TaskExecState.ERROR_WITH_RECOVERY) {
                    // 307.270 Found different states for task #1279, db: IN_PROGRESS, graph: NONE, state in queue: ERROR_WITH_RECOVERY
                    // ---> This is a normal situation
                }
                else if (taskState.execState() == TaskExecState.OK.value &&  tv.state== TaskExecState.NONE && allocatedTask.state== TaskExecState.NONE) {
                    // 307.130 Found different states for task #222176, db: OK, graph: NONE, state in queue: NONE, required steps are unknown
                    log.warn("307.130 Found different states for task #{}, db: OK, graph: NONE, allocatedTask: NONE, trying to update a state of task in execContext", tv.taskId);
                    taskIds.add(tv.taskId);
                }
                else if (taskState.execState() == TaskExecState.OK.value &&  tv.state== TaskExecState.NONE && allocatedTask.state== TaskExecState.IN_PROGRESS) {
                    // 307.135 Found different states for task #222154, db: OK, graph: NONE, state in queue: IN_PROGRESS, required steps are unknown
                    log.warn("307.135 Found different states for task #{}, db: OK, graph: NONE, allocatedTask: IN_PROGRESS, trying to update a state of task in execContext", tv.taskId);
                    taskIds.add(tv.taskId);
                }
                else if (taskState.execState() == TaskExecState.CHECK_CACHE.value &&  tv.state== TaskExecState.NONE && allocatedTask.state== TaskExecState.CHECK_CACHE) {
                    log.warn("307.137 Found different states for task #{}, db: CHECK_CACHE, graph: NONE, allocatedTask: CHECK_CACHE, trying to update a state of task in execContext", tv.taskId);
                    taskIds.add(tv.taskId);
                }
                else if (taskState.execState() == TaskExecState.CHECK_CACHE.value &&  tv.state== TaskExecState.IN_PROGRESS && allocatedTask.state== TaskExecState.CHECK_CACHE) {
                    // 307.135 Found different states for task #222154, db: OK, graph: NONE, state in queue: IN_PROGRESS, required steps are unknown
                    log.warn("307.141 Found different states for task #{}, db: CHECK_CACHE, graph: IN_PROGRESS, allocatedTask: CHECK_CACHE, trying to update a state of task in execContext", tv.taskId);
                    taskIds.add(tv.taskId);
                }
                else if (taskState.execState() == TaskExecState.ERROR_WITH_RECOVERY.value &&  tv.state== TaskExecState.NONE && allocatedTask.state== TaskExecState.ERROR_WITH_RECOVERY) {
                    log.warn("307.145 Found different states for task #{}, db: ERROR_WITH_RECOVERY, graph: NONE, allocatedTask: ERROR_WITH_RECOVERY, trying to update a state of task in execContext", tv.taskId);
                    TaskProviderTopLevelService.deregisterTask(execContextId, tv.taskId);
                    taskIds.add(tv.taskId);
                }
                else if (taskState.execState() == TaskExecState.ERROR_WITH_RECOVERY.value &&  tv.state== TaskExecState.CHECK_CACHE && allocatedTask.state== TaskExecState.ERROR_WITH_RECOVERY) {
                    log.warn("307.150 Found different states for task #{}, db: ERROR_WITH_RECOVERY, graph: CHECK_CACHE, allocatedTask: ERROR_WITH_RECOVERY, trying to update a state of task in execContext", tv.taskId);
                    TaskProviderTopLevelService.deregisterTask(execContextId, tv.taskId);
                    taskIds.add(tv.taskId);
                }
                else if (taskState.execState() == TaskExecState.CHECK_CACHE.value &&  tv.state== TaskExecState.ERROR_WITH_RECOVERY && allocatedTask.state== TaskExecState.CHECK_CACHE) {
//                    log.warn("307.155 Found different states for task #{}, db: CHECK_CACHE, graph: ERROR_WITH_RECOVERY, allocatedTask: CHECK_CACHE, trying to update a state of task in execContext", tv.taskId);
//                    taskIds.add(tv.taskId);
                }
                else {
                    // 307.140 Found different states for task #66935, db: OK, graph: NONE, state in queue: IN_PROGRESS, required steps are unknown
                    log.error("307.270 Found different states for task #{}, db: {}, graph: {}, state in queue: {}, required steps are unknown",
                            tv.taskId, TaskExecState.from(taskState.execState()), tv.state, allocatedTask.state);
                }
            }
        }
        eventPublisher.publishEvent(new UpdateTaskExecStatesInExecContextEvent(execContextId, taskIds));

        if (status.isNullState.get()) {
            log.info("307.300 Found non-created task, graph consistency is failed");
            return status;
        }

        // fix actual state of tasks (can be as a result of OptimisticLockingException)
        // fix IN_PROCESSING state
        // find and reset all hanging up tasks
        states.entrySet().stream()
                .filter(e-> TaskExecState.IN_PROGRESS.value== e.getValue().execState())
                .forEach(e->{
                    Long taskId = e.getKey();
                    TaskImpl task = taskRepository.findByIdReadOnly(taskId);
                    TaskImpl task = taskTxService.findByIdReadOnly(taskId);
                    // the Task left IN_PROGRESS after `states` was read (an internal function finishes within milliseconds;
                    // a condition SKIPs it) - completed and resultReceived are set, and taking it as OK would overwrite SKIPPED
                    if (task != null && task.execState != TaskExecState.IN_PROGRESS.value) {
                        log.info("01.307.420 Task #{} isn't IN_PROGRESS anymore, state: {}", task.id, TaskExecState.from(task.execState));
                        return;
                    }
                    if (task != null) {
                        TaskParamsYaml tpy = task.getTaskParamsYaml();

                        if (task.resultReceived!=0 && task.completed!=0) {
                            status.taskIsOkIds.add(task.id);
                        }
                        else {
                            // did this task hang up at processor?
                            if (task.assignedOn != null) {
                                if (task.accessByProcessorOn == null) {
                                    // processor must start to download variables in 2 minutes
                                    // only if there is any input variable and context of task is FunctionExecContext.external
                                    // TODO 2021-05-17 check that internal function is setting task.accessByProcessorOn at all
                                    if (tpy.task.context== FunctionExecContext.external && !tpy.task.inputs.isEmpty() && (System.currentTimeMillis() - task.assignedOn) > 120_000) {
                                        log.info("307.360 Reset task #{} at processor #{}, The reason - hasn't started to download variables in 2 minutes",
                                                task.id, task.coreId);
                                        status.taskForResettingIds.add(task.id);
                                    }
                                }
                                else {
                                    if (tpy.task.timeoutBeforeTerminate != null && tpy.task.timeoutBeforeTerminate != 0L) {
                                        // +4 is for waiting network communications at the last moment. i.e. wait for 4 seconds more
                                        // +180 second for finish uploading of results
                                        // TODO 2021-04-22 need to rewrite with better formula of decision
                                        final long timeoutForChecking = (tpy.task.timeoutBeforeTerminate + 184 ) * 1000;
                                        final long oneHourToMills = TimeUnit.HOURS.toMillis(1);
                                        long effectiveTimeout = Math.min(timeoutForChecking, oneHourToMills);
                                        if ((System.currentTimeMillis() - task.accessByProcessorOn) > effectiveTimeout) {
                                            log.info("307.400 Reset task #{} at processor #{}, timeoutBeforeTerminate: {}, timeoutForChecking: {}, effective timeout: {}",
                                                    task.id, task.coreId, tpy.task.timeoutBeforeTerminate, timeoutForChecking, effectiveTimeout);
                                            status.taskForResettingIds.add(task.id);
                                        }
                                    }
                                }
                            }
                        }
                    }
                });

        // A PRE_INIT Task whose direct parents are all finished in MH_TASK: its move to INIT, made when the last of them
        // finished, didn't happen (e.g. MH_TASK was set to PRE_INIT afterwards), and nothing else ever moves a PRE_INIT Task.
        // The event takes a direct parent's id and moves to INIT every PRE_INIT child of that parent whose parents are all
        // finished - a child in any other state is left as it is (01.189.240) - so any one of the direct parents will do, and
        // one event per parent is enough.
        final ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentStates.Adjacency adjacency =
                ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentStates.Adjacency.of(snapshot.lines());
        states.entrySet().stream()
                .filter(e -> TaskExecState.PRE_INIT.value == e.getValue().execState())
                // 2026-12-12: not a Task of a stepwise reset running now - its parent may not be reset yet
                // (TaskResetStepwiseService)
                .filter(e -> !ai.metaheuristic.ai.dispatcher.task.TaskResetStepwiseService.isBeingReset(e.getKey()))
                .map(e -> {
                    final List<Long> parents = adjacency.parentsOf(e.getKey());
                    if (parents.isEmpty() || !parents.stream().allMatch(p -> states.get(p) != null && TaskExecState.isFinishedState(states.get(p).execState()))) {
                        return null;
                    }
                    log.warn("01.307.410 Task #{} is PRE_INIT while its direct parents {} are finished, ChangeTaskStateToInitForChildrenTasksEvent is sent for parent #{}",
                            e.getKey(), parents, parents.getFirst());
                    return parents.getFirst();
                })
                .filter(Objects::nonNull)
                .distinct()
                .forEach(parentId -> eventPublisher.publishEvent(new ChangeTaskStateToInitForChildrenTasksEvent(parentId)));
        return status;
    }

}
