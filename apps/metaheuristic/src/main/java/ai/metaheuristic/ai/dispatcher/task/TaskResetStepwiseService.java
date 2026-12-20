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
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks;
import ai.metaheuristic.ai.dispatcher.internal_functions.InternalFunctionRegisterService;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.dispatcher.InternalFunction;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The reset of a Task by its id in steps - MH's MCP tool {@code mh_reset_task} (2026-12-12). {@link TaskResetService}
 * resets in one transaction under the ExecContext's write lock, so nothing else of the ExecContext moves while it runs -
 * a stop request neither; on ExecContext #16359 (17,447 segments) one reset held the lock ~9 min, its
 * {@code ExecContextMaterializeTxService.materializeWithVariables} reading every segment under it. Here:
 * <ol>
 *   <li>the Task and its descendants are collected - no transaction, no lock;</li>
 *   <li>the list is reversed - the reset Task is the last one;</li>
 *   <li>each Task is reset in a transaction of its own;</li>
 *   <li>each one under {@link ExecContextSyncService}, the locks of its segment ({@link SegmentLocks}) and
 *       {@link TaskSyncService} - the ExecContext's lock is released between two Tasks, and a Task's row is written only
 *       under the lock its finishing takes too.</li>
 * </ol>
 * What {@link TaskResetTxService} does besides stays, each one step: the references among the collected Tasks become real
 * first - only when there is one, so an ExecContext that is no copy reads no segment for it; the lines a
 * dynamic-subprocess descendant (mh.batch-line-splitter) made are removed with their Variables, not reset; the
 * ExecContext goes from FINISHED to STARTED, and the scheduler is asked, with the last step.
 *
 * <p>Until the last step nothing of it is handed out: a reset descendant is PRE_INIT in MH_TASK, which the hand-out skips,
 * and the reset Task is still finished. What could move a descendant is the reconciliation - a PRE_INIT Task whose
 * direct parents are all finished goes to INIT (01.307.410), and a descendant whose parent is not reset yet looks like
 * one (a {@code tag terminal} descendant runs after an ERROR above it, so its parent can be OK). The reconciliation leaves
 * the Tasks of a running stepwise reset alone ({@link #isBeingReset}).
 *
 * <p>Not atomic: a failure between two steps leaves part of the descendants reset and the reset Task as it was; resetting
 * the Task again finishes it.
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class TaskResetStepwiseService {

    /** The Tasks of the stepwise resets running now - reference and real ids; the reconciliation leaves their PRE_INIT alone. */
    private static final Set<Long> BEING_RESET = ConcurrentHashMap.newKeySet();

    /** Whether {@code taskId} belongs to a stepwise reset running now (ExecContextReconciliationTopLevelService, 01.307.410). */
    public static boolean isBeingReset(Long taskId) {
        return BEING_RESET.contains(taskId);
    }

    private final ExecContextCache execContextCache;
    private final ExecContextSegmentReadService segmentReadService;
    private final TaskRepository taskRepository;
    private final InternalFunctionRegisterService internalFunctionRegisterService;
    private final TaskResetStepwiseTxService txService;
    // DSL v4 (078 Phase 2): a reset reaching a round of a repeat which has a later round is refused
    private final ai.metaheuristic.ai.dispatcher.internal_functions.repeat.RepeatResetGuard repeatResetGuard;

    public void resetTaskAndExecContext(Long execContextId, Long taskId) {
        TxUtils.checkTxNotExists();
        final ExecContextImpl ec = execContextCache.findById(execContextId, true);
        if (ec == null) {
            return;
        }
        repeatResetGuard.checkReset(execContextId, taskId);

        // 1. the Task and its descendants - no transaction, no lock
        final ExecContextSegmentReadService.LineGraph lineGraph = segmentReadService.lineGraph(execContextId);
        final List<ExecContextData.TaskVertex> descendants = lineGraph.descendants(taskId);
        final Set<Long> collected = new LinkedHashSet<>();
        collected.add(taskId);
        descendants.forEach(v -> collected.add(v.taskId));

        // a record of another ExecContext is a reference in this one (ExecContextMaterializeTxService.checkOwnRecord)
        final Set<Long> references = new LinkedHashSet<>();
        // per context of a dynamic-subprocess descendant, every Task below it (TaskResetTxService, 072 Phase 12)
        final Map<String, Set<Long>> belowByContext = new LinkedHashMap<>();
        for (Long id : collected) {
            final TaskImpl task = taskRepository.findByIdReadOnly(id);
            if (task == null) {
                continue;
            }
            if (!execContextId.equals(task.execContextId)) {
                references.add(id);
            }
            if (id.equals(taskId)) {
                continue;
            }
            final TaskParamsYaml tpy = task.getTaskParamsYaml();
            if (tpy.task.context != EnumsApi.FunctionExecContext.internal) {
                continue;
            }
            final InternalFunction internalFunction = internalFunctionRegisterService.get(tpy.task.function.code);
            if (internalFunction == null) {
                throw new IllegalStateException("801.310 Internal function " + tpy.task.function.code + " of Task #" + id
                        + " wasn't found - nothing of ExecContext #" + execContextId + " was reset");
            }
            if (!internalFunction.isDynamicSubProcesses(ec.asSimple(), tpy, taskId)) {
                continue;
            }
            final Set<Long> below = belowByContext.computeIfAbsent(tpy.task.taskContextId, k -> new LinkedHashSet<>());
            lineGraph.descendants(id).forEach(x -> below.add(x.taskId));
        }
        final List<ExecContextData.TaskVertex> forDeletion = belowByContext.isEmpty()
                ? List.of() : TaskResetTxService.subProcessTasks(descendants, belowByContext);
        log.info("801.300 ExecContext #{}: stepwise reset of Task #{} - {} descendants, {} references, {} Tasks of dynamic sub-process lines",
                execContextId, taskId, descendants.size(), references.size(), forDeletion.size());

        final Set<Long> marked = new LinkedHashSet<>(collected);
        BEING_RESET.addAll(marked);
        try {
            // the references become real first - one step, only when there is one
            final Map<Long, Long> realOf = references.isEmpty() ? Map.of()
                    : ExecContextSyncService.getWithSync(execContextId, () -> SegmentLocks.withLocks(
                            segmentReadService.partRecordIdsOfTasks(execContextId, references, SegmentLocks.PARTS_ALL),
                            () -> txService.materializeTx(execContextId, references)));
            marked.addAll(realOf.values());
            BEING_RESET.addAll(realOf.values());

            // the lines a dynamic-subprocess descendant made go, with their Variables - its re-run makes them again
            final Set<Long> deleted = new LinkedHashSet<>();
            if (!forDeletion.isEmpty()) {
                final List<ExecContextData.TaskVertex> lineTasks = forDeletion.stream().map(v -> real(v, realOf)).toList();
                final List<Long> lineTaskIds = lineTasks.stream().map(v -> v.taskId).toList();
                ExecContextSyncService.getWithSyncVoid(execContextId, () -> SegmentLocks.withLocksVoid(
                        segmentReadService.partRecordIdsOfTasks(execContextId, lineTaskIds, SegmentLocks.PARTS_ALL),
                        () -> txService.removeLinesTx(execContextId, lineTasks)));
                deleted.addAll(lineTaskIds);
            }

            // 2. reversed - the reset Task is the last one
            final List<ExecContextData.TaskVertex> reversed = new ArrayList<>(descendants);
            Collections.reverse(reversed);
            // 3, 4. a transaction per Task, under the ExecContext's lock, the locks of its segment and the Task's lock
            for (ExecContextData.TaskVertex v : reversed) {
                final ExecContextData.TaskVertex d = real(v, realOf);
                if (deleted.contains(d.taskId)) {
                    continue;
                }
                ExecContextSyncService.getWithSyncVoid(execContextId, () -> SegmentLocks.withLocksVoid(
                        segmentReadService.partRecordIdsOfTasks(execContextId, List.of(d.taskId), SegmentLocks.PARTS_ALL),
                        () -> TaskSyncService.getWithSyncVoid(d.taskId,
                                () -> txService.resetDescendantTx(execContextId, d.taskId, d.taskContextId))));
            }
            final Long realTaskId = realOf.getOrDefault(taskId, taskId);
            ExecContextSyncService.getWithSyncVoid(execContextId, () -> SegmentLocks.withLocksVoid(
                    segmentReadService.partRecordIdsOfTasks(execContextId, List.of(realTaskId), SegmentLocks.PARTS_ALL),
                    () -> TaskSyncService.getWithSyncVoid(realTaskId, () -> txService.resetTaskTx(execContextId, realTaskId))));
            log.info("801.320 ExecContext #{}: Task #{} reset in steps - {} descendants reset, {} Tasks of dynamic sub-process lines removed",
                    execContextId, realTaskId, descendants.size() - deleted.size(), deleted.size());
        }
        finally {
            BEING_RESET.removeAll(marked);
        }
    }

    /** {@code v} with the id of its real Task when it was a reference that became real. */
    private static ExecContextData.TaskVertex real(ExecContextData.TaskVertex v, Map<Long, Long> realOf) {
        final Long id = realOf.get(v.taskId);
        return id == null ? v : new ExecContextData.TaskVertex(id, v.taskContextId, v.tag);
    }
}
