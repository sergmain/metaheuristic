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
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskTxService;
import ai.metaheuristic.api.EnumsApi;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Per-row insert/update helpers for {@link ExecContextCloneService}.
 *
 * Every public method runs in its own {@code REQUIRES_NEW} transaction so the
 * orchestrator can run multiple inserts/updates from outside any enclosing
 * transactional scope, including from a fixed-size thread pool when cloning
 * variables in parallel.
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class ExecContextCloneTxService {

    private final ExecContextRepository execContextRepository;
    // 072 Phase 15: removed with the copying clone - private final TaskRepository taskRepository;
    private final VariableRepository variableRepository;
    // 072 Phase 15: removed with the copying clone - private final TaskTxService taskTxService;

    /**
     * Insert the new ExecContext row in {@code state=CLONING}. Graph / task-state /
     * variable-state pointers are filled in later by
     * {@link #updateExecContextChildPointers}.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ExecContextImpl insertNewExecContext(ExecContextImpl source) {
        ExecContextImpl dst = new ExecContextImpl();
        dst.sourceCodeId = source.sourceCodeId;
        dst.companyId = source.companyId;
        dst.accountId = source.accountId;
        dst.createdOn = System.currentTimeMillis();
        dst.completedOn = null;
        dst.valid = source.valid;
        dst.state = EnumsApi.ExecContextState.CLONING.code;
        // 041 Phase 21: the three record pointers are gone with the records
        // dst.execContextGraphId = 0L;          // placeholder, rewritten in stage 2
        // dst.execContextTaskStateId = 0L;      // placeholder, rewritten in stage 2
        // dst.execContextVariableStateId = 0L;  // placeholder, rewritten in stage 2
        dst.rootExecContextId = source.rootExecContextId;
        dst.latch = source.latch == null ? "" : source.latch;
        dst.setParams(source.getParams());
        return execContextRepository.save(dst);
    }

    // 041 Phase 21: insertNewGraph / insertNewTaskState / insertNewVariableState are gone with the whole-ExecContext
    // records - the clone copies segment and join records (ExecContextSegmentCloneTxService)

    // 072 Phase 15: removed with the copying clone (the user, 2026-12-04) -
    //   insertNewTask (three overloads): "Insert one new Task. Returns the new (oldId, newId) pair." / "Phase 13.G.5 —
    //   clone a task into the new ExecContext, rewriting: (a) variable IDs in TaskParamsYaml.inputs/outputs from
    //   source-EC space to clone-EC space (else resetTask fails 171.520 cross-EC), (b) parent task IDs in
    //   TaskParamsYaml.task.init.parentTaskIds (else TaskVariableInitTxService fails 179.240 vertex-not-found when
    //   looking up parents in the cloned graph)."
    //   rewriteTaskParamsIds: "Phase 13.G.5 — rewrite the variable IDs and parent task IDs in a TaskParamsYaml string."
    //   preAllocateClonedTask: "Phase 13.G.5 — pass A of the clone: insert a minimal placeholder TaskImpl row to
    //   allocate a row id. The row is filled in pass B."
    //   fillClonedTask: "Phase 13.G.5 — pass B of the clone: fill the pre-allocated row at clonedTaskId with the source
    //   task's content (state, params), rewriting variable IDs in inputs/outputs via variableIdMap and parent task IDs
    //   in task.init.parentTaskIds via taskIdMap."
    //   rewriteClonedTaskParentIds: "Phase 13.G.5 — pass 2 of the clone: rewrite an already-cloned task's
    //   TaskParamsYaml.task.init.parentTaskIds from source-EC space to clone-EC space."
    // A copy by reference writes no Task record; becoming real (ExecContextMaterializeTxService) writes them.

    /**
     * Clone one Variable row. Variable's blob (variableBlobId) is shared, not
     * copied. Returns the new (oldVarId, newVarId) pair so the caller can map
     * them in {@code ConcurrentHashMap<oldVarId, newVarId>}.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public VariableClonedIds insertNewVariable(Long sourceVariableId, Long newExecContextId) {
        Variable src = variableRepository.findById(sourceVariableId).orElse(null);
        if (src == null) {
            throw new IllegalStateException("Source variable not found: " + sourceVariableId);
        }
        Variable dst = new Variable();
        // Clone Variables verbatim. Source-EC immutability is the contract: every
        // attribute of the source's Variable rows is preserved on the clone, including
        // inited/nullified/variableBlobId. Blobs are SHARED (not copied) — same
        // variableBlobId means both rows reference the same content. Subsequent task
        // resets in the clone will reset OUTPUT Variables to inited=false before the
        // re-running task writes them; that's the existing per-task-reset path.
        dst.inited = src.inited;
        dst.nullified = src.nullified;
        dst.variableBlobId = src.variableBlobId;
        dst.name = src.name;
        dst.execContextId = newExecContextId;
        dst.taskContextId = src.taskContextId;
        dst.uploadTs = src.uploadTs;
        dst.filename = src.filename;
        dst.setParams(src.getParams());
        Variable saved = variableRepository.save(dst);
        return new VariableClonedIds(sourceVariableId, saved.id);
    }

    /**
     * 072 Phase 11 (2.2.7) - of {@code variableIds}, those of the top-level context, sorted: the ExecContext-level inputs
     * among the input-only Variables. A splitter's dynamic Variable lives in its line's context and belongs to the splitter
     * Task (2.1.2), so it is not one.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public java.util.Set<Long> topLevelVariableIds(java.util.Collection<Long> variableIds) {
        final java.util.Set<Long> out = new java.util.TreeSet<>();
        for (Variable v : variableRepository.findAllById(variableIds)) {
            if (ai.metaheuristic.commons.CommonConsts.TOP_LEVEL_CONTEXT_ID.equals(v.taskContextId)) {
                out.add(v.id);
            }
        }
        return out;
    }

    // 041 Phase 21: removed with the whole-ExecContext records -
    //   writeRewrittenChildren: "Stage 2: persist rewritten params for graph / task-state / variable-state
    //   and flip the new ExecContext to FINISHED."
    //   updateExecContextChildPointers: "Stage 1 follow-up: once the graph / task-state / variable-state rows
    //   have ids, point the new ExecContext at them."

    /**
     * Commit: flip CLONING -> FINISHED on the new ExecContext.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void finalizeCloneState(Long newExecContextId) {
        ExecContextImpl ec = execContextRepository.findById(newExecContextId).orElseThrow();
        ec.state = EnumsApi.ExecContextState.FINISHED.code;
        execContextRepository.save(ec);
    }

    // 072 Phase 15: removed with the copying clone and the tests that used them (the user, 2026-12-04) -
    //   debugFindById / debugFindByIdReadOnly: "MINIMAL ISOLATION DIAGNOSTICS — two independent read paths to the same
    //   TaskImpl row, each in its own REQUIRES_NEW TX."
    //   debugSaveTask: "MINIMAL DIAGNOSTIC HELPER — save a TaskImpl from outside any TX (used by tests that mutate a
    //   task's params and need it persisted)."
    //   record TaskClonedIds(Long oldTaskId, Long newTaskId)
    public record VariableClonedIds(Long oldVariableId, Long newVariableId) {}
}
