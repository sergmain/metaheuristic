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
package ai.metaheuristic.ai.dispatcher.exec_context;

import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.utils.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * Phase 02 — MH-side ExecContext clone service.
 *
 * Two-stage clone (no thread-local state, no extra schema columns):
 *
 * Stage 1 — copy rows. Insert a new ExecContext (state=CLONING), a new
 * ExecContextGraph / ExecContextTaskState / ExecContextVariableState (params
 * copied verbatim), then for every Task in the source ExecContext insert a
 * new Task and record (oldTaskId -&gt; newTaskId) in
 * {@code ConcurrentHashMap<Long,Long>}. After that, the variable IDs
 * referenced by the source's ExecContextVariableState are cloned in parallel
 * on a fixed thread pool — each variable in its own transaction — and the
 * (oldVarId -&gt; newVarId) pairs are written into a second
 * {@code ConcurrentHashMap<Long,Long>}.
 *
 * Stage 2 — rewrite references. Using the Stage 1 maps, rewrite:
 *   - the DOT graph in ExecContextGraph.params (vertex IDs);
 *   - the Long keys of ExecContextTaskStateParamsYaml.states / triesWasMade;
 *   - the JSON inside ExecContextVariableState.params (taskId per state row,
 *     id per VariableInfo).
 * Then flip the new ExecContext from CLONING to FINISHED.
 *
 * 041-EXEC-CONTEXT-SEGMENTS-PLAN Phase 13 (decision 15): graph, task state and variable state live in the segment and
 * join records. The Variables to clone are the ones the segments' variable-state entries refer to, and after the Tasks
 * every segment is copied with the id maps, one segment per transaction, then the join records in pages
 * ({@code ExecContextSegmentCloneTxService}). The three whole-ExecContext records are still copied and rewritten as
 * above until they are removed (Phase 21); nothing reads them.
 *
 * <p>Each step of a clone ({@link CloneStep}) runs through the caller's {@link StepTimer} ({@link CloneOptions}) - a
 * hook that lets a caller time the steps without this service knowing how they are recorded; none by default.
 *
 * <p>072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN Phase 11: {@link #cloneByReference} - a copy with no Task record, its Task
 * entries references to the source's (or, for an entry that is a reference in the source, its owner's) records.
 *
 * <p>072 Phase 15: the copying clone ({@code cloneExecContext}, Stages 1-3 above) is removed - {@link #cloneByReference}
 * is the clone.
 *
 * <p>Error code prefix: {@code 01.958.} (unique to this class).
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class ExecContextCloneService {

    private final ExecContextRepository execContextRepository;
    // 072 Phase 15: removed with the copying clone - private final TaskRepository taskRepository;
    private final ExecContextCloneTxService cloneTxService;
    private final ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService segmentReadService;
    private final ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentCloneTxService segmentCloneTxService;
    private final ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository segmentRepository;
    private final ai.metaheuristic.ai.dispatcher.repositories.ExecContextJoinRepository joinRepository;
    private final ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextReferenceReadService referenceReadService;

    /** Join records copied per transaction (041 Phase 13, decision 3). */
    private static final int JOIN_PAGE = 500;

    /** A step of a clone, as a {@link StepTimer} sees it - in the order the clone runs them. */
    public enum CloneStep {
        /** Stage 1a - the new ExecContext record. */
        EC,
        /** Stage 1b - the Variables the source's segments refer to, read and cloned in parallel. */
        VARIABLES,
        // 072 Phase 15: removed with the copying clone -
        //   TASKS_READ: "Stage 1c - the source's Tasks read, the allow-list applied."
        //   PRE_ALLOCATE: "Stage 1c pass A - one placeholder Task per source Task, one transaction each."
        //   FILL: "Stage 1c pass B - each placeholder filled with its source Task's content and rewritten ids."
        /** Stage 1d - the segments, one transaction each. */
        SEGMENTS,
        /** Stage 1d - the join records, in pages. */
        JOINS,
        /** Stage 3 - CLONING -> FINISHED. */
        FINALIZE
    }

    /**
     * Runs one step of a clone - the caller's hook to time the steps. It must run {@code body} exactly once, on the
     * calling thread, before it returns, and let whatever the body throws pass through; a timer that does not run the
     * body once is refused (01.958.010).
     */
    @FunctionalInterface
    public interface StepTimer {
        StepTimer NONE = (step, body) -> body.run();

        void run(CloneStep step, Runnable body);
    }

    // 072 Phase 15: the allow-list is gone with the copying clone - was
    //   record CloneOptions(int variableThreads, @Nullable Set<Long> taskIdAllowList, StepTimer stepTimer)
    public record CloneOptions(int variableThreads, StepTimer stepTimer) {
        public static final CloneOptions DEFAULTS = new CloneOptions(4);

        public CloneOptions(int variableThreads) {
            this(variableThreads, StepTimer.NONE);
        }

        /** These options, with {@code timer} running the steps. */
        public CloneOptions withStepTimer(StepTimer timer) {
            return new CloneOptions(variableThreads, timer);
        }
    }

    /**
     * Runs {@code body} as {@code step} through {@code timer} and returns its value. A timer that did not run the body
     * exactly once is refused: the step's value would be missing, or its writes done twice.
     */
    static <T> T step(StepTimer timer, CloneStep step, Supplier<T> body) {
        final List<T> out = new ArrayList<>(1);
        timer.run(step, () -> out.add(body.get()));
        if (out.size() != 1) {
            throw new IllegalStateException("01.958.010 the step timer ran clone step " + step + " " + out.size()
                    + " time(s), it must run it exactly once");
        }
        return out.get(0);
    }

    /** {@link #step} for a step with no value. */
    static void stepRun(StepTimer timer, CloneStep step, Runnable body) {
        step(timer, step, () -> {
            body.run();
            return Boolean.TRUE;
        });
    }

    public record CloneResult(
            Long clonedExecContextId,
            long taskCount,
            long variableCount,
            long elapsedMillis,
            java.util.Map<Long, Long> taskIdMap,
            java.util.Map<Long, Long> variableIdMap,
            Long sourceExecContextId) {
    }

    // 072 Phase 15: removed with the copying clone (the user, 2026-12-04) - cloneExecContext(Long) and
    //   cloneExecContext(Long, CloneOptions):
    //   "Stage 1a — copy ExecContext envelope and child rows"; "Stage 1b — clone Variable rows in parallel FIRST so the
    //   variableIdMap is available when cloning Tasks"; "Stage 1c — clone Task rows, build oldTaskId -> newTaskId map"
    //   as a "Two-pass clone with PRE-ALLOCATED IDs (Phase 13.G.5)" (TASKS_READ, PRE_ALLOCATE, FILL); "Stage 1d
    //   (041 Phase 13) — copy every segment, one per transaction, then the join records in pages, through the complete
    //   Task and Variable id maps"; "Stage 3 — flip CLONING -> FINISHED". A copy is cloneByReference.

    /** {@link #cloneByReference(Long, CloneOptions)} with {@link CloneOptions#DEFAULTS}. */
    public CloneResult cloneByReference(Long sourceExecContextId) {
        return cloneByReference(sourceExecContextId, CloneOptions.DEFAULTS);
    }

    /**
     * 072 Phase 11 - copies ExecContext {@code sourceExecContextId} BY REFERENCE (decisions 2.1.1, 2.1.2): a new
     * ExecContext with copies of the source's segment and join records and no Task record. Every Task entry of the copy is
     * a reference ({@code ref}) to the record the source's entry names, and the Variables of a reference Task are its
     * owner's. The ExecContext-level input Variables (2.2.7: no variable-state entry lists them as an output, and they live
     * in the top-level context) are copied as the copy's own - blobs shared, as {@link ExecContextCloneTxService#insertNewVariable}
     * does - and the copy's variable-state entries name the copies. The segments keep their ids, forks, anchors and
     * structure hashes; the join records keep their join Task ids.
     *
     * <p>Steps through the options' {@link StepTimer}: EC, VARIABLES, SEGMENTS, JOINS, FINALIZE. {@code taskIdAllowList}
     * has no meaning here and is ignored. (072 Phase 15: the allow-list is gone with the copying clone.)
     *
     * @return the result with {@code taskCount} 0 and an empty {@code taskIdMap}; {@code variableIdMap} holds the
     *         ExecContext-level inputs, source id -> the copy's id
     */
    public CloneResult cloneByReference(Long sourceExecContextId, CloneOptions options) {
        TxUtils.checkTxNotExists();
        final long start = System.currentTimeMillis();
        final StepTimer timer = options.stepTimer();

        final ExecContextImpl source = execContextRepository.findByIdNullable(sourceExecContextId);
        if (source == null) {
            throw new IllegalArgumentException("01.958.020 Source ExecContext not found: " + sourceExecContextId);
        }
        final ExecContextImpl newEc = step(timer, CloneStep.EC, () -> cloneTxService.insertNewExecContext(source));
        final Long newEcId = newEc.id;

        final ConcurrentHashMap<Long, Long> inputVariableIdMap = new ConcurrentHashMap<>();
        final Set<Long> inputVarIds = step(timer, CloneStep.VARIABLES, () -> {
            final Set<Long> ids = cloneTxService.topLevelVariableIds(segmentReadService.inputOnlyVariableIds(sourceExecContextId));
            cloneVariablesInParallel(ids, newEcId, options.variableThreads(), inputVariableIdMap);
            return ids;
        });

        stepRun(timer, CloneStep.SEGMENTS, () -> {
            for (Long sourceSegmentId : segmentRepository.findIdsByExecContextId(sourceExecContextId)) {
                segmentCloneTxService.copySegmentByReference(sourceSegmentId, newEcId, inputVariableIdMap);
            }
            // 072 Phase 13: the readers through the entries know the copy has references from now on
            referenceReadService.markHasReferences(newEcId);
        });
        stepRun(timer, CloneStep.JOINS, () -> {
            final List<Long> sourceJoinIds = joinRepository.findIdsByExecContextId(sourceExecContextId);
            for (int from = 0; from < sourceJoinIds.size(); from += JOIN_PAGE) {
                segmentCloneTxService.copyJoins(sourceJoinIds.subList(from, Math.min(from + JOIN_PAGE, sourceJoinIds.size())), newEcId, java.util.Map.of());
            }
        });
        stepRun(timer, CloneStep.FINALIZE, () -> cloneTxService.finalizeCloneState(newEcId));

        final long elapsed = System.currentTimeMillis() - start;
        log.info("01.958.030 ExecContext #{} copied by reference to #{}: {} input variable(s), elapsedMs={}",
                sourceExecContextId, newEcId, inputVarIds.size(), elapsed);
        return new CloneResult(newEcId, 0, inputVarIds.size(), elapsed,
                java.util.Map.of(), java.util.Map.copyOf(inputVariableIdMap), sourceExecContextId);
    }

    private void cloneVariablesInParallel(Set<Long> sourceVarIds, Long newEcId,
                                          int nThreads, ConcurrentHashMap<Long, Long> variableIdMap) {
        if (sourceVarIds.isEmpty()) {
            return;
        }
        int threads = Math.max(1, Math.min(nThreads, sourceVarIds.size()));
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            List<CompletableFuture<Void>> futures = new ArrayList<>(sourceVarIds.size());
            for (Long varId : sourceVarIds) {
                futures.add(CompletableFuture.runAsync(() -> {
                    ExecContextCloneTxService.VariableClonedIds pair =
                            cloneTxService.insertNewVariable(varId, newEcId);
                    variableIdMap.put(pair.oldVariableId(), pair.newVariableId());
                }, executor));
            }
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        } finally {
            executor.shutdown();
        }
    }

    @SneakyThrows
    static Set<Long> collectVariableIds(@Nullable String variableStateJson) {
        Set<Long> ids = new HashSet<>();
        if (S.b(variableStateJson)) {
            return ids;
        }
        ExecContextApiData.ExecContextVariableStates parsed = JsonUtils.getMapper()
                .readValue(variableStateJson, ExecContextApiData.ExecContextVariableStates.class);
        for (ExecContextApiData.VariableState st : parsed.states) {
            collectIds(st.inputs, ids);
            collectIds(st.outputs, ids);
        }
        return ids;
    }

    private static void collectIds(@Nullable List<ExecContextApiData.VariableInfo> list, Set<Long> ids) {
        if (list == null) {
            return;
        }
        for (ExecContextApiData.VariableInfo vi : list) {
            if (vi.id != null) {
                ids.add(vi.id);
            }
        }
    }
}
