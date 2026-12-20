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

package ai.metaheuristic.ai.dispatcher.exec_context_segment;

import ai.metaheuristic.ai.dispatcher.beans.ExecContextJoin;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegment;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentTaskState;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.data.TaskData;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextOperationStatusWithTaskList;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextJoinRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentTaskStateParams;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.OperationStatusRest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Task exec state on segments (041-EXEC-CONTEXT-SEGMENTS-PLAN, Phase 9): the storage side of {@link SegmentStateChange}.
 * A state change reads and writes only the segments of the Tasks it touches - the changed Task's, and those the SKIPPED
 * closure reaches - and the join records of the lines whose tails moved; nothing else of the ExecContext is loaded.
 *
 * <p>Segments are loaded on demand: by the segment owning a Task's ctx, and - for the lines a Task forks - by
 * {@code FORK_TASK_ID}. A join record is read once per call. Only the rows that changed are written.
 *
 * <p>076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 5: a Task's state and a line's registration ({@code registeredLines},
 * decision 2.3.3) are read from and written to the task-state record of the segment; the tries stay in the segment
 * record (decision 2.1.1); the graph record is read, never written.
 *
 * <p>Error code prefix: {@code 01.916.} (unique to this class).
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class ExecContextSegmentStateTxService {

    private final ExecContextSegmentRepository segmentRepository;
    private final ExecContextJoinRepository joinRepository;
    private final ExecContextSegmentTxService segmentTxService;
    private final TaskRepository taskRepository;
    private final ExecContextSegmentPartTxService partTxService;

    /**
     * Sets the exec state of Tasks; ERROR or SKIPPED also marks the SKIPPED closure. Returns, as {@code childrenTasks},
     * the Tasks the closure marked - the caller persists them in {@code MH_TASK} (the same contract as the
     * whole-ExecContext {@code updateTaskExecState} this replaces).
     */
    @Transactional
    public ExecContextOperationStatusWithTaskList updateTaskExecStates(Long execContextId, List<TaskData.TaskWithStateAndTaskContextId> changes) {
        return updateTaskExecStates(execContextId, changes, false);
    }

    /**
     * Plan 078 Phase 0: {@link #updateTaskExecStates} for a reset - a reset Task is no longer SKIPPED by its condition, so
     * every changed Task leaves {@code skippedByCondition}. Only a reset may call it: an ordinary state update can come
     * from an event read before the Task was skipped, and it must not erase the mark.
     */
    @Transactional
    public ExecContextOperationStatusWithTaskList updateTaskExecStatesOfReset(Long execContextId, List<TaskData.TaskWithStateAndTaskContextId> changes) {
        return updateTaskExecStates(execContextId, changes, true);
    }

    private ExecContextOperationStatusWithTaskList updateTaskExecStates(Long execContextId, List<TaskData.TaskWithStateAndTaskContextId> changes, boolean reset) {
        TxUtils.checkTxExists();
        final Loaded loaded = new Loaded(execContextId);
        changes.forEach(c -> loaded.view.hint(c.taskId, c.taskContextId));
        final SegmentStateChange.Result r = SegmentStateChange.apply(loaded.lookup(),
                changes.stream().map(c -> new SegmentStateChange.Change(c.taskId, c.state)).toList());
        loaded.write(r.states(), Map.of(), r.joins(), r.registeredLines(),
                reset ? changes.stream().map(c -> c.taskId).collect(java.util.stream.Collectors.toSet()) : Set.of());

        final ExecContextOperationStatusWithTaskList status = new ExecContextOperationStatusWithTaskList(OperationStatusRest.OPERATION_STATUS_OK);
        r.skipped().forEach(t -> status.childrenTasks.add(new TaskData.TaskWithState(t, EnumsApi.TaskExecState.SKIPPED)));
        return status;
    }

    /** Recovery: a Task that failed with recovery goes back to {@code state} and its tries are recorded, in its segment. */
    @Transactional
    public void resetForRecovery(Long execContextId, Long taskId, EnumsApi.TaskExecState state, int triesWasMade) {
        TxUtils.checkTxExists();
        final Loaded loaded = new Loaded(execContextId);
        final SegmentStateChange.Result r = SegmentStateChange.apply(loaded.lookup(), List.of(new SegmentStateChange.Change(taskId, state)));
        if (!r.skipped().isEmpty()) {
            throw new IllegalStateException("01.916.030 a recovery reset to " + state + " marked Tasks SKIPPED: " + r.skipped()
                    + ", Task #" + taskId + ", ExecContext #" + execContextId);
        }
        loaded.write(r.states(), Map.of(taskId, triesWasMade), r.joins(), r.registeredLines(), Set.of());
    }

    /**
     * Plan 078 Phase 0 (decision 2.2.5): records that a Task was SKIPPED by its own {@code when}, in its segment's
     * task-state record. Called in the transaction that sets the Task SKIPPED in MH_TASK, so whatever reads the Task's
     * parents after that commit - {@code 189.230} - sees the mark; the segment state itself follows asynchronously. The
     * caller holds the lock of the Task's task-state record.
     */
    @Transactional
    public void markSkippedByCondition(Long execContextId, Long taskId) {
        TxUtils.checkTxExists();
        final Loaded loaded = new Loaded(execContextId);
        final ExecContextSegmentTaskState ts = loaded.taskStateOf(loaded.segmentOf(taskId));
        SegmentLocks.checkLocked(Part.TASK_STATE, Set.of(ts.id));
        final ExecContextSegmentTaskStateParams tp = ts.getExecContextSegmentTaskStateParams();
        if (tp.skippedByCondition.add(taskId)) {
            partTxService.saveTaskState(ts, tp);
        }
    }

    /** The tries recorded for a Task in its segment; null when none were recorded. */
    @Nullable
    @Transactional(readOnly = true)
    public Integer triesWasMade(Long execContextId, Long taskId) {
        final Loaded loaded = new Loaded(execContextId);
        return loaded.view.segmentOf(taskId).getExecContextSegmentParams().triesWasMade.get(taskId);
    }

    /** The segments (through a {@link SegmentLineView}) and join records one call has read. */
    private final class Loaded {
        // The segments and join records one call has read, indexed by Task.
        // (lines forked from a Task:) Lines forked from {@code taskId}: in its own segment (static sub-blocks) and segments starting at such a line.
        private final Long execContextId;
        private final SegmentLineView view;
        private final Map<Long, Optional<ExecContextJoin>> joins = new HashMap<>();
        // 076 Phase 5: the task-state records one call has read, by segment id
        private final Map<Long, ExecContextSegmentTaskState> taskStates = new HashMap<>();

        private Loaded(Long execContextId) {
            this.execContextId = execContextId;
            // 041 Phase 10: the on-demand line loading moved into SegmentLineView, shared with the readers
            this.view = new SegmentLineView(execContextId, ctx -> segmentTxService.findSegmentOfCtx(execContextId, ctx),
                    partTxService::graph, this::ctxOf, fork -> segmentRepository.findByExecContextIdAndForkTaskId(execContextId, fork));
        }

        /** 076 Phase 5: the task-state record of segment {@code s}, read once per call. */
        ExecContextSegmentTaskState taskStateOf(ExecContextSegment s) {
            return taskStates.computeIfAbsent(s.id, partTxService::taskState);
        }

        SegmentStateChange.Lookup lookup() {
            // 041 Phase 11: a line's registered flag comes from its stored params
            // 076 Phase 5: from the task-state record of the line's segment (decision 2.3.3)
            return new SegmentStateChange.Lookup(view::lineOf, view::linesForkedFrom, this::joinOf, this::stateOf,
                    ctx -> taskStateOf(view.segmentOfLine(ctx)).getExecContextSegmentTaskStateParams().registeredLines.contains(ctx),
                    // plan 078 Phase 0: a Task SKIPPED by its own `when` is passed, not dead
                    taskId -> taskStateOf(view.segmentOf(taskId)).getExecContextSegmentTaskStateParams().skippedByCondition.contains(taskId));
        }

        SegmentStateChange.@Nullable JoinCount joinOf(Long joinTaskId) {
            return joins.computeIfAbsent(joinTaskId,
                            k -> Optional.ofNullable(joinRepository.findByExecContextIdAndJoinTaskId(execContextId, k)))
                    .map(j -> new SegmentStateChange.JoinCount(j.linesRegistered, j.linesFinished, j.linesDead))
                    .orElse(null);
        }

        EnumsApi.TaskExecState stateOf(Long taskId) {
            return taskStateOf(view.segmentOf(taskId)).getExecContextSegmentTaskStateParams().states.getOrDefault(taskId, EnumsApi.TaskExecState.NONE);
        }

        /** Writes the changed states and tries into their segments, and the moved counts into their join records. */
        void write(Map<Long, EnumsApi.TaskExecState> states, Map<Long, Integer> tries, Map<Long, SegmentStateChange.JoinCount> joinCounts,
                   Set<String> registeredLines, Set<Long> resetTaskIds) {
            // 076 Phase 5: states and registrations into the task-state records, tries into the segment records
            final Map<Long, ExecContextSegmentTaskState> dirtyTaskStates = new LinkedHashMap<>();
            final Map<Long, ExecContextSegment> dirty = new LinkedHashMap<>();
            states.forEach((taskId, state) -> {
                final ExecContextSegmentTaskState ts = taskStateOf(segmentOf(taskId));
                ts.getExecContextSegmentTaskStateParams().states.put(taskId, state);
                dirtyTaskStates.put(ts.id, ts);
            });
            // plan 078 Phase 0: a reset Task is no longer SKIPPED by its condition
            resetTaskIds.forEach(taskId -> {
                final ExecContextSegmentTaskState ts = taskStateOf(segmentOf(taskId));
                if (ts.getExecContextSegmentTaskStateParams().skippedByCondition.remove(taskId)) {
                    dirtyTaskStates.put(ts.id, ts);
                }
            });
            tries.forEach((taskId, n) -> {
                final ExecContextSegment s = segmentOf(taskId);
                s.getExecContextSegmentParams().triesWasMade.put(taskId, n);
                dirty.put(s.id, s);
            });
            // 041 Phase 11: lines a revival registered
            registeredLines.forEach(ctx -> {
                final ExecContextSegmentTaskState ts = taskStateOf(view.segmentOfLine(ctx));
                ts.getExecContextSegmentTaskStateParams().registeredLines.add(ctx);
                dirtyTaskStates.put(ts.id, ts);
            });
            // 076 Phase 7: every task-state record this write reaches, checked at once so one retry adds them all - the
            // records written, the records guarding the tries of the segments written (2.3.13) and those guarding the
            // join records written (the task-state record of the segment owning the join Task, 2.1.11)
            final Set<Long> needed = new TreeSet<>(dirtyTaskStates.keySet());
            dirty.values().forEach(s -> needed.add(taskStateOf(s).id));
            joinCounts.keySet().forEach(joinTaskId -> needed.add(taskStateOf(segmentOf(joinTaskId)).id));
            SegmentLocks.checkLocked(Part.TASK_STATE, needed);
            // a state or tries change leaves the structure - and so STRUCTURE_HASH - as it is (decision 12)
            for (ExecContextSegmentTaskState ts : dirtyTaskStates.values()) {
                final ExecContextSegmentTaskStateParams tp = ts.getExecContextSegmentTaskStateParams();
                partTxService.saveTaskState(ts, tp);
            }
            for (ExecContextSegment s : dirty.values()) {
                final ExecContextSegmentParams p = s.getExecContextSegmentParams();
                s.updateParams(p);
                segmentRepository.save(s);
            }
            joinCounts.forEach((joinTaskId, c) -> {
                // 041 Phase 11: a revived line may register with a join that has no record yet
                final ExecContextJoin j = joins.getOrDefault(joinTaskId, Optional.empty()).orElseGet(() -> {
                    final ExecContextJoin created = new ExecContextJoin();
                    created.execContextId = execContextId;
                    created.joinTaskId = joinTaskId;
                    created.createdOn = System.currentTimeMillis();
                    return created;
                });
                j.linesRegistered = c.registered();
                j.linesFinished = c.finished();
                j.linesDead = c.dead();
                joinRepository.save(j);
            });
        }

        ExecContextSegment segmentOf(Long taskId) {
            return view.segmentOf(taskId);
        }

        private String ctxOf(Long taskId) {
            final TaskImpl t = taskRepository.findByIdReadOnly(taskId);
            if (t == null) {
                throw new IllegalStateException("01.916.050 Task #" + taskId + " not found, ExecContext #" + execContextId);
            }
            return t.getTaskParamsYaml().task.taskContextId;
        }
    }
}
