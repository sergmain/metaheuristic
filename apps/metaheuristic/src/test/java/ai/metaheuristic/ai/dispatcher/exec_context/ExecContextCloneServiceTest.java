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

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.DispatcherContext;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.test.tx.TxSupportForTestingService;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.api.EnumsApi;
import lombok.SneakyThrows;
import org.apache.commons.io.IOUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 02 — ExecContextCloneService integration test.
 *
 * Seeds a SourceCode, creates an ExecContext via the standard test path,
 * then clones it with the new service and asserts that the clone:
 *   - is a different ExecContext row;
 *   - has its own graph / task-state / variable-state row pointers;
 *   - ends in state=FINISHED (clone went through CLONING -> FINISHED).
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecContextCloneServiceTest extends PreparingSourceCode {

    @SneakyThrows
        public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/source_code/yaml/default-source-code-for-batch-testing.yaml", EnumsApi.SourceCodeLang.yaml, null);
    }

    @Autowired ExecContextCloneService cloneService;
    @Autowired ExecContextRepository execContextRepository;
    @Autowired TaskRepository taskRepository;
    @Autowired VariableRepository variableRepository;
    @Autowired TxSupportForTestingService txSupport;
    @Autowired ExecContextCloneTxService cloneTxService;
    @Autowired ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService segmentReadService;


    @Test
    void test_clone_minimalFreshExecContext_producesFinishedClone() {
        // arrange — create a fresh ExecContext via the standard path
        DispatcherContext ctx = new DispatcherContext(getAccount(), getCompany());
        var creation = txSupport.createExecContext(getSourceCode(), ctx.asUserExecContext());
        setExecContextForTest(creation.execContext);
        Long sourceId = getExecContextForTest().id;

        // act — clone
        // 072 Phase 15: was cloneService.cloneExecContext(sourceId) - the copying clone is removed
        ExecContextCloneService.CloneResult result =
                cloneService.cloneByReference(sourceId);

        // assert — clone exists, distinct id, FINISHED, distinct child pointers
        assertThat(result).isNotNull();
        assertThat(result.clonedExecContextId()).isNotEqualTo(sourceId);

        ExecContextImpl clone = execContextRepository
                .findByIdNullable(result.clonedExecContextId());
        assertThat(clone).isNotNull();
        assertThat(clone.state).isEqualTo(EnumsApi.ExecContextState.FINISHED.code);

        ExecContextImpl source = execContextRepository.findByIdNullable(sourceId);
        // 041 Phase 21 (the whole-ExecContext record ids are gone): assertThat(clone.execContextGraphId).isNotEqualTo(source.execContextGraphId);
        // 041 Phase 21 (the whole-ExecContext record ids are gone): assertThat(clone.execContextTaskStateId).isNotEqualTo(source.execContextTaskStateId);
        // 041 Phase 21 (the whole-ExecContext record ids are gone): assertThat(clone.execContextVariableStateId).isNotEqualTo(source.execContextVariableStateId);

        // identity-bearing fields preserved
        assertThat(clone.sourceCodeId).isEqualTo(source.sourceCodeId);
        assertThat(clone.companyId).isEqualTo(source.companyId);
        assertThat(clone.accountId).isEqualTo(source.accountId);
    }

    @Test
    void test_clone_allTasks_allVariables_rowCountsMatch() {
        DispatcherContext ctx = new DispatcherContext(getAccount(), getCompany());
        var creation = txSupport.createExecContext(getSourceCode(), ctx.asUserExecContext());
        setExecContextForTest(creation.execContext);
        // Produce tasks so the clone has something non-trivial to copy.
        step_0_0_produceTasks();
        Long sourceId = getExecContextForTest().id;

        long sourceTaskCount = taskRepository.findByExecContextIdReadOnly(sourceId).size();
        assertThat(sourceTaskCount).isGreaterThan(0);

        //act
        // 072 Phase 15: was cloneService.cloneExecContext(sourceId) - the copying clone is removed
        ExecContextCloneService.CloneResult result = cloneService.cloneByReference(sourceId);

        // assert — identical Task row count between source and clone
        // 072 Phase 15: was - the copying clone wrote one Task row per source Task:
        // long clonedTaskCount = taskRepository.findByExecContextIdReadOnly(result.clonedExecContextId()).size();
        // assertThat(clonedTaskCount).isEqualTo(sourceTaskCount);
        // assertThat(result.taskCount()).isEqualTo(sourceTaskCount);
        // a copy by reference has no Task row; its graph has every Task of the source, as a reference
        assertTrue(taskRepository.findByExecContextIdReadOnly(result.clonedExecContextId()).isEmpty(), "a copy by reference has no Task row");
        assertEquals(0L, result.taskCount());
        assertEquals(graphOf(sourceId).nodes().keySet(), graphOf(result.clonedExecContextId()).nodes().keySet(),
                "the copy's graph has every Task of the source");
        assertEquals(sourceTaskCount, graphOf(result.clonedExecContextId()).nodes().size());
    }

    // 072 Phase 15 (the user, 2026-12-04: deleted with the code it tested): test_clone_filteredTasks_onlyAllowListedTasksCloned
    // - the allow-list (CloneOptions.taskIdAllowList) is gone with the copying clone

    @Test
    void test_clone_variableBlobs_areShared_notCopied() {
        DispatcherContext ctx = new DispatcherContext(getAccount(), getCompany());
        var creation = txSupport.createExecContext(getSourceCode(), ctx.asUserExecContext());
        setExecContextForTest(creation.execContext);
        // 072 Phase 15 (fixture): Tasks produced, so the copy has segments to reference
        step_0_0_produceTasks();
        Long sourceId = getExecContextForTest().id;

        //act
        // 072 Phase 15: was cloneService.cloneExecContext(sourceId) - the copying clone is removed
        ExecContextCloneService.CloneResult result = cloneService.cloneByReference(sourceId);

        // The clone keeps the same VARIABLE_BLOB_ID values as the source — blobs are
        // shared, not copied. Compare the multi-set of blob ids on both sides.
        // 072 Phase 15: was - every blob of the source's Variables on the clone's (the copying clone copied every Variable):
        // Set<Long> sourceBlobs = variablesByExecContext(sourceId).stream()
        //         .map(v -> v.variableBlobId)
        //         .filter(java.util.Objects::nonNull)
        //         .collect(Collectors.toSet());
        // Set<Long> clonedBlobs = variablesByExecContext(result.clonedExecContextId()).stream()
        //         .map(v -> v.variableBlobId)
        //         .filter(java.util.Objects::nonNull)
        //         .collect(Collectors.toSet());

        // Every blob id present on source must also be present on clone (sharing).
        // assertThat(clonedBlobs).containsAll(sourceBlobs);
        // a copy by reference copies only the ExecContext-level inputs (2.2.7); each copy shares its source's blob.
        // 072 Phase 15: was assertFalse(result.variableIdMap().isEmpty(), "FIXTURE: the source has ExecContext-level inputs");
        // observed: this batch source code never creates its 'startInputAs: input-data' Variable, so the source has no
        // ExecContext-level input and the copy owns no Variable. The blob of a copied input is pinned as shared by
        // ExecContextCloneByReferenceTest ('items').
        assertEquals(java.util.Map.of(), result.variableIdMap(), "the batch source has no ExecContext-level input");
        assertEquals(0L, result.variableCount());
        assertTrue(variableRepository.findAllByExecContextId(org.springframework.data.domain.Pageable.unpaged(), result.clonedExecContextId()).isEmpty(),
                "the copy owns no Variable record");
        result.variableIdMap().forEach((srcId, copyId) -> {
            final Variable src = variableRepository.findByIdReadOnly(srcId);
            final Variable copy = variableRepository.findByIdReadOnly(copyId);
            assertNotNull(src);
            assertNotNull(copy);
            assertEquals(result.clonedExecContextId(), copy.execContextId, "Variable #" + copyId + " is the copy's own record");
            assertEquals(src.variableBlobId, copy.variableBlobId, "the blob of Variable #" + srcId + " is shared, not copied");
        });
    }


    /**
     * Phase 13.G.5 — Characterization test for the parent-task-id rewrite bug
     * in {@link ExecContextCloneService#cloneExecContext}.
     *
     * <p>The clone preserves {@code TaskParamsYaml.task.init.parentTaskIds}
     * verbatim from the source EC's task rows, but those IDs reference SOURCE-EC
     * task rows. After the clone, downstream code that looks up a parent task in
     * the CLONED EC's graph (e.g. {@link ai.metaheuristic.ai.dispatcher.task.TaskVariableInitTxService}
     * via {@code getAllParentTaskContextIds} → {@code findVertexByTaskId}) fails
     * with {@code 179.240 vertex wasn't found for task #X} because the source-EC
     * parent ID does not appear in the clone's graph (the graph rewriter properly
     * replaced it with the clone-EC ID).
     *
     * <p>Test asserts: for every cloned task that has parentTaskIds, every parent
     * id present in {@code TaskParamsYaml.task.init.parentTaskIds} must be a
     * CLONE-EC task id (i.e. exists in {@code TaskRepository.findByExecContextId}
     * for the cloned EC), not a source-EC task id.
     *
     * <p>Green-1 (with fix): all parentTaskIds resolve to clone-EC tasks. Without
     * the fix, the assertion fails because parentTaskIds still point at source-EC
     * task rows.
     */
    @Test
    void test_clone_taskParentIds_rewrittenToCloneSpace() {
        DispatcherContext ctx = new DispatcherContext(getAccount(), getCompany());
        var creation = txSupport.createExecContext(getSourceCode(), ctx.asUserExecContext());
        setExecContextForTest(creation.execContext);
        step_0_0_produceTasks();
        Long sourceId = getExecContextForTest().id;

        // Confirm at least one source task has non-empty parentTaskIds — otherwise
        // the bug is unobservable in this fixture and we should fail loudly so a
        // future maintainer doesn't think the test passed by giving zero data.
        List<TaskImpl> sourceTasks = taskRepository.findByExecContextIdReadOnly(sourceId);
        assertThat(sourceTasks).isNotEmpty();
        long sourceTasksWithParents = sourceTasks.stream()
                .map(TaskImpl::getTaskParamsYaml)
                .filter(tpy -> tpy.task != null && tpy.task.init != null
                        && tpy.task.init.parentTaskIds != null
                        && !tpy.task.init.parentTaskIds.isEmpty())
                .count();
        assertThat(sourceTasksWithParents)
                .as("fixture must have at least one task with parentTaskIds for this test to be meaningful")
                .isGreaterThan(0);

        Set<Long> sourceTaskIdSet = sourceTasks.stream()
                .map(t -> t.id)
                .collect(Collectors.toSet());

        // act — clone
        // 072 Phase 15: was cloneService.cloneExecContext(sourceId) - the copying clone is removed
        ExecContextCloneService.CloneResult result = cloneService.cloneByReference(sourceId);
        Long cloneId = result.clonedExecContextId();
        assertThat(cloneId).isNotEqualTo(sourceId);

        // 072 Phase 15: a copy by reference has no Task row - every Task of its graph is the source's record, whose
        // parentTaskIds are source Task ids, and the copy's graph has those very ids
        assertTrue(taskRepository.findByExecContextIdReadOnly(cloneId).isEmpty(), "a copy by reference has no Task row");
        final Set<Long> copyVertices = graphOf(cloneId).nodes().keySet();
        assertEquals(sourceTaskIdSet, copyVertices, "the copy's graph names the source's Tasks");
        final java.util.List<String> notInCopyGraph = new java.util.ArrayList<>();
        for (Long vid : copyVertices) {
            final TaskImpl t = taskRepository.findByIdReadOnly(vid);
            assertNotNull(t, "Task #" + vid + " of the copy's graph has a record");
            final ai.metaheuristic.commons.yaml.task.TaskParamsYaml vtpy = t.getTaskParamsYaml();
            if (vtpy.task == null || vtpy.task.init == null || vtpy.task.init.parentTaskIds == null) {
                continue;
            }
            vtpy.task.init.parentTaskIds.stream().filter(pid -> !copyVertices.contains(pid))
                    .forEach(pid -> notInCopyGraph.add("task=#" + vid + " parentTaskId=" + pid));
        }
        assertEquals(List.of(), notInCopyGraph, "every parentTaskId of a Task of the copy's graph is a vertex of it");

        /* 072 Phase 15: was - the copying clone's own Task rows, each parentTaskId rewritten to a clone-EC Task id:
        // gather cloned tasks; build set of CLONE-EC task ids for membership checks
        List<TaskImpl> clonedTasks = taskRepository.findByExecContextIdReadOnly(cloneId);
        Set<Long> cloneTaskIdSet = clonedTasks.stream()
                .map(t -> t.id)
                .collect(Collectors.toSet());
        assertThat(cloneTaskIdSet).hasSize(sourceTasks.size());

        // assert — every parentTaskId on every cloned task must be a clone-EC task id,
        // never a source-EC task id. Builds full diagnostic on failure.
        java.util.List<String> violations = new java.util.ArrayList<>();
        for (TaskImpl ct : clonedTasks) {
            ai.metaheuristic.commons.yaml.task.TaskParamsYaml tpy = ct.getTaskParamsYaml();
            if (tpy.task == null || tpy.task.init == null || tpy.task.init.parentTaskIds == null) {
                continue;
            }
            for (Long pid : tpy.task.init.parentTaskIds) {
                boolean isCloneSpace = cloneTaskIdSet.contains(pid);
                boolean isSourceSpace = sourceTaskIdSet.contains(pid);
                if (!isCloneSpace) {
                    violations.add("clonedTask=#" + ct.id + " parentTaskId=" + pid
                            + (isSourceSpace ? " [SOURCE-EC ID — bug: rewrite missing]"
                                             : " [unknown — neither clone nor source EC]"));
                }
            }
        }
        assertThat(violations)
                .as("every parentTaskId on every cloned task must be remapped to clone-EC space; " +
                    "violations indicate ExecContextCloneTxService.insertNewTask did not rewrite " +
                    "TaskParamsYaml.task.init.parentTaskIds via taskIdMap")
                .isEmpty();
        */
    }


    // 072 Phase 15 (the user, 2026-12-04: deleted with the code they tested): test_minimalRepro_preAllocateThenReadInAnotherTx,
    // test_minimalRepro_twoPassLoop_fillClonedTaskFindsAllRows - pre-allocate / fill are gone with the copying clone

    /**
     * THIRD-LEVEL REPRO — clones a real produced ExecContext and asserts that
     * for every cloned task, every parentTaskId in its TaskParamsYaml has a
     * matching vertex in the cloned ExecContextGraph. This is the exact
     * invariant TaskVariableInitTxService.getAllParentTaskContextIds checks at
     * runtime (line 184: throws "179.240 vertex wasn\'t found for task #X" if
     * any parent is missing).
     */
    @Test
    void test_clone_everyParentTaskId_hasMatchingVertexInClonedGraph() {
        DispatcherContext ctx = new DispatcherContext(getAccount(), getCompany());
        var creation = txSupport.createExecContext(getSourceCode(), ctx.asUserExecContext());
        setExecContextForTest(creation.execContext);
        step_0_0_produceTasks();
        Long sourceId = getExecContextForTest().id;

        // act
        // 072 Phase 15: was cloneService.cloneExecContext(sourceId) - the copying clone is removed
        ExecContextCloneService.CloneResult result = cloneService.cloneByReference(sourceId);
        Long clonedEcId = result.clonedExecContextId();

        // 072 Phase 15: a copy by reference has no Task row - every vertex of its graph is a Task record of the source, and
        // every parentTaskId of those records is a vertex of the copy's graph
        assertTrue(taskRepository.findByExecContextIdReadOnly(clonedEcId).isEmpty(), "a copy by reference has no Task row");
        final ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentData.Graph copyGraph = graphOf(clonedEcId);
        final java.util.List<String> recordless = new java.util.ArrayList<>();
        final java.util.List<String> parentNotVertex = new java.util.ArrayList<>();
        for (Long vid : copyGraph.nodes().keySet()) {
            final TaskImpl t = taskRepository.findByIdReadOnly(vid);
            if (t == null) {
                recordless.add("vertex #" + vid);
                continue;
            }
            assertEquals(sourceId, t.execContextId, "vertex #" + vid + " is a record of the source");
            final ai.metaheuristic.commons.yaml.task.TaskParamsYaml vtpy = t.getTaskParamsYaml();
            if (vtpy.task != null && vtpy.task.init != null && vtpy.task.init.parentTaskIds != null) {
                vtpy.task.init.parentTaskIds.stream().filter(pid -> findVertexByTaskId(copyGraph, pid) == null)
                        .forEach(pid -> parentNotVertex.add("task=#" + vid + " parentTaskId=" + pid));
            }
        }
        assertFalse(copyGraph.nodes().isEmpty(), "FIXTURE: the copy's graph has vertices");
        assertEquals(List.of(), recordless, "every vertex of the copy's graph has a Task record");
        assertEquals(List.of(), parentNotVertex, "every parentTaskId must have a matching vertex in the copy's graph");

        /* 072 Phase 15: was - the copying clone's own Task rows:
        // load cloned graph + cloned tasks
        ExecContextImpl clonedEc = execContextRepository.findByIdNullable(clonedEcId);
        assertThat(clonedEc).isNotNull();
        ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentData.Graph clonedGraph = graphOf(clonedEc.id);
        java.util.List<TaskImpl> clonedTasks =
                taskRepository.findByExecContextIdReadOnly(clonedEcId);

        Set<Long> clonedTaskIds = clonedTasks.stream().map(t -> t.id).collect(Collectors.toSet());

        // find every graph vertex by probing each clonedTaskId AND each potential parentTaskId
        Set<Long> graphVertexTaskIds = new java.util.HashSet<>();
        Set<Long> probeIds = new java.util.HashSet<>(clonedTaskIds);
        for (TaskImpl ct : clonedTasks) {
            ai.metaheuristic.commons.yaml.task.TaskParamsYaml tpy = ct.getTaskParamsYaml();
            if (tpy.task != null && tpy.task.init != null && tpy.task.init.parentTaskIds != null) {
                probeIds.addAll(tpy.task.init.parentTaskIds);
            }
        }
        for (Long pid : probeIds) {
            ai.metaheuristic.ai.dispatcher.data.ExecContextData.TaskVertex v =
                    findVertexByTaskId(clonedGraph, pid);
            if (v != null) {
                graphVertexTaskIds.add(v.taskId);
            }
        }

        org.slf4j.LoggerFactory.getLogger(getClass())
                .info("DIAG3: clonedTaskIds={} graphVertexTaskIds={}",
                        clonedTaskIds, graphVertexTaskIds);

        // every cloned task row must have a matching graph vertex
        java.util.List<String> missingVertices = new java.util.ArrayList<>();
        for (Long ctId : clonedTaskIds) {
            if (!graphVertexTaskIds.contains(ctId)) {
                missingVertices.add("clonedTaskId=" + ctId + " has no vertex in cloned graph");
            }
        }
        assertThat(missingVertices)
                .as("every cloned task row must have a matching vertex in the cloned graph")
                .isEmpty();

        // every parent referenced by any cloned task\'s params must be a vertex in the cloned graph
        java.util.List<String> missingParents = new java.util.ArrayList<>();
        for (TaskImpl ct : clonedTasks) {
            ai.metaheuristic.commons.yaml.task.TaskParamsYaml tpy = ct.getTaskParamsYaml();
            if (tpy.task == null || tpy.task.init == null || tpy.task.init.parentTaskIds == null) {
                continue;
            }
            for (Long pid : tpy.task.init.parentTaskIds) {
                if (!graphVertexTaskIds.contains(pid)) {
                    missingParents.add("clonedTask=#" + ct.id + " parentTaskId=" + pid
                            + " is NOT a vertex in the cloned graph (task rows: " + clonedTaskIds + ")");
                }
            }
        }
        assertThat(missingParents)
                .as("every parentTaskId on every cloned task must have a matching vertex in the cloned graph "
                    + "(this is the invariant TaskVariableInitTxService line 184 enforces)")
                .isEmpty();
        */
    }


    /**
     * FOURTH-LEVEL DIAGNOSTIC — for the source EC, compare:
     *   - count of TaskImpl rows by execContextId
     *   - count of vertices in the ExecContextGraph
     * If they differ, the graph contains vertices for tasks that don\'t exist
     * as TaskImpl rows (or vice-versa). Then for the cloned EC, the same
     * comparison. The bug surfaces when source-graph has MORE vertices than
     * source tasks → graph rewrite fails to remap them → cloned graph contains
     * source-EC IDs as vertices.
     */
    @Test
    void test_clone_diagnoseSourceGraphVsTasksMismatch() {
        DispatcherContext ctx = new DispatcherContext(getAccount(), getCompany());
        var creation = txSupport.createExecContext(getSourceCode(), ctx.asUserExecContext());
        setExecContextForTest(creation.execContext);
        step_0_0_produceTasks();
        Long sourceId = getExecContextForTest().id;

        // probe source
        ExecContextImpl src = execContextRepository.findByIdNullable(sourceId);
        assertThat(src).isNotNull();
        java.util.List<TaskImpl> srcTasks = taskRepository.findByExecContextIdReadOnly(sourceId);
        Set<Long> srcTaskRowIds = srcTasks.stream().map(t -> t.id).collect(Collectors.toSet());

        ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentData.Graph srcGraph = graphOf(src.id);
        Set<Long> srcGraphVertexIds = collectGraphVertexTaskIds(srcGraph, srcTaskRowIds);

        org.slf4j.LoggerFactory.getLogger(getClass())
                .info("DIAG4 source: ec={} taskRowIds={} graphVertexIds={}",
                        sourceId, srcTaskRowIds, srcGraphVertexIds);

        // act — clone
        // 072 Phase 15: was cloneService.cloneExecContext(sourceId) - the copying clone is removed
        ExecContextCloneService.CloneResult result = cloneService.cloneByReference(sourceId);
        Long clonedId = result.clonedExecContextId();

        // 072 Phase 15: a copy by reference has no Task row; the vertices of its graph are the source's Task rows
        assertEquals(srcTaskRowIds, srcGraphVertexIds, "SOURCE: graph vertex ids must equal task row ids");
        assertTrue(taskRepository.findByExecContextIdReadOnly(clonedId).isEmpty(), "CLONE: a copy by reference has no Task row");
        assertEquals(srcTaskRowIds, collectGraphVertexTaskIds(graphOf(clonedId), srcTaskRowIds),
                "CLONE: the copy's graph vertex ids are the source's Task row ids");

        /* 072 Phase 15: was - the copying clone's own Task rows against its graph:
        // probe clone
        ExecContextImpl clone = execContextRepository.findByIdNullable(clonedId);
        java.util.List<TaskImpl> clonedTasks = taskRepository.findByExecContextIdReadOnly(clonedId);
        Set<Long> clonedTaskRowIds = clonedTasks.stream().map(t -> t.id).collect(Collectors.toSet());
        ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentData.Graph clonedGraph = graphOf(clone.id);
        Set<Long> clonedGraphVertexIds = collectGraphVertexTaskIds(clonedGraph, clonedTaskRowIds);

        org.slf4j.LoggerFactory.getLogger(getClass())
                .info("DIAG4 clone: ec={} taskRowIds={} graphVertexIds={}",
                        clonedId, clonedTaskRowIds, clonedGraphVertexIds);
        org.slf4j.LoggerFactory.getLogger(getClass())
                .info("DIAG4 clone graph DOT: {}", ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentDotUtils.toDot(clonedGraph));

        // ASSERTIONS — strict equality
        assertThat(srcGraphVertexIds)
                .as("SOURCE: graph vertex ids must equal task row ids "
                    + "(otherwise graph carries vertices for tasks that don\'t exist)")
                .isEqualTo(srcTaskRowIds);
        assertThat(clonedGraphVertexIds)
                .as("CLONE: graph vertex ids must equal cloned task row ids "
                    + "(otherwise graph rewrite missed some vertices)")
                .isEqualTo(clonedTaskRowIds);
        */
    }

    /**
     * Collect the set of taskIds that appear as vertices in the given graph.
     * We can\'t enumerate them directly (readOnlyGraph is private), so we probe
     * by candidate taskIds. Pass a reasonably large candidate set.
     */
    private static Set<Long> collectGraphVertexTaskIds(
            ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentData.Graph graph,
            Set<Long> candidates) {
        Set<Long> probeSet = new java.util.HashSet<>(candidates);
        // also probe a wide range to catch source-EC IDs leaking into clone graph
        for (long id = 1; id <= 500; id++) probeSet.add(id);
        Set<Long> found = new java.util.HashSet<>();
        for (Long id : probeSet) {
            ai.metaheuristic.ai.dispatcher.data.ExecContextData.TaskVertex v =
                    findVertexByTaskId(graph, id);
            if (v != null) {
                found.add(v.taskId);
            }
        }
        return found;
    }


    // 041 Phase 21: test_clone_ecgCache_returnsRewrittenGraph is gone with ExecContextGraphCache. Its Javadoc read:
    // "FIFTH-LEVEL DIAGNOSTIC - does ExecContextGraphCache.findById return the REWRITTEN graph (clone-EC IDs) or a
    // stale source-EC version? This is the exact path TaskVariableInitTxService.intiVariables uses at runtime to
    // resolve parent vertices."


    /**
     * SIXTH-LEVEL DIAGNOSTIC — does the cloned EC have rootExecContextId pointing
     * at the SOURCE ec or at itself? If a source EC is self-rooted
     * (rootExecContextId == sourceEcId) and clone copies rootExecContextId
     * verbatim, the clone's rootExecContextId will point at the SOURCE — which
     * may cause downstream code that does "find by rootExecContextId" to pick
     * up source-EC tasks instead of clone-EC tasks.
     */
    @Test
    void test_clone_rootExecContextId_isProperlyPropagated() {
        DispatcherContext ctx = new DispatcherContext(getAccount(), getCompany());
        var creation = txSupport.createExecContext(getSourceCode(), ctx.asUserExecContext());
        setExecContextForTest(creation.execContext);
        step_0_0_produceTasks();
        Long sourceId = getExecContextForTest().id;

        ExecContextImpl src = execContextRepository.findByIdNullable(sourceId);
        assertThat(src).isNotNull();
        org.slf4j.LoggerFactory.getLogger(getClass())
                .info("DIAG6 source: id={} rootExecContextId={}",
                        src.id, src.rootExecContextId);

        // 072 Phase 15: was cloneService.cloneExecContext(sourceId) - the copying clone is removed
        ExecContextCloneService.CloneResult result = cloneService.cloneByReference(sourceId);
        ExecContextImpl clone = execContextRepository.findByIdNullable(result.clonedExecContextId());
        org.slf4j.LoggerFactory.getLogger(getClass())
                .info("DIAG6 clone: id={} rootExecContextId={}",
                        clone.id, clone.rootExecContextId);

        // If source is self-rooted (rootExecContextId == src.id), then clone is
        // ALSO self-rooted (rootExecContextId == clone.id). Otherwise clone
        // inherits the same root.
        if (java.util.Objects.equals(src.rootExecContextId, src.id)) {
            assertThat(clone.rootExecContextId)
                    .as("source was self-rooted; clone must ALSO be self-rooted "
                      + "(otherwise downstream code finding tasks by rootExecContextId "
                      + "will pick up source-EC tasks, not clone-EC tasks)")
                    .isEqualTo(clone.id);
        } else {
            assertThat(clone.rootExecContextId)
                    .as("source had a separate root; clone should inherit it")
                    .isEqualTo(src.rootExecContextId);
        }
    }


    /**
     * SEVENTH-LEVEL DIAGNOSTIC — for every cloned task, every parentTaskId in
     * its TaskParamsYaml.task.init.parentTaskIds MUST be:
     *   (a) a clone-EC task id (i.e. in the set of clonedTaskRowIds), AND
     *   (b) a vertex in the cloned graph.
     * This is the EXACT runtime invariant TaskVariableInitTxService line 184
     * enforces. If this fails, we have the repro.
     */
    @Test
    void test_clone_parentTaskIds_areAllInCloneGraphAndInCloneTaskRowIds() {
        DispatcherContext ctx = new DispatcherContext(getAccount(), getCompany());
        var creation = txSupport.createExecContext(getSourceCode(), ctx.asUserExecContext());
        setExecContextForTest(creation.execContext);
        step_0_0_produceTasks();
        Long sourceId = getExecContextForTest().id;

        // 072 Phase 15: was cloneService.cloneExecContext(sourceId) - the copying clone is removed
        ExecContextCloneService.CloneResult result = cloneService.cloneByReference(sourceId);
        Long clonedId = result.clonedExecContextId();

        // 072 Phase 15: a copy by reference has no Task row - the parentTaskIds of the Task records its graph names are
        // records of the source and vertices of the copy's graph
        assertTrue(taskRepository.findByExecContextIdReadOnly(clonedId).isEmpty(), "a copy by reference has no Task row");
        final ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentData.Graph refGraph = graphOf(clonedId);
        final java.util.List<String> refNotSource = new java.util.ArrayList<>();
        final java.util.List<String> refNotInGraph = new java.util.ArrayList<>();
        for (Long vid : refGraph.nodes().keySet()) {
            final TaskImpl t = taskRepository.findByIdReadOnly(vid);
            assertNotNull(t, "vertex #" + vid + " has a Task record");
            final ai.metaheuristic.commons.yaml.task.TaskParamsYaml vtpy = t.getTaskParamsYaml();
            if (vtpy.task == null || vtpy.task.init == null || vtpy.task.init.parentTaskIds == null) {
                continue;
            }
            for (Long pid : vtpy.task.init.parentTaskIds) {
                final TaskImpl p = taskRepository.findByIdReadOnly(pid);
                if (p == null || !sourceId.equals(p.execContextId)) {
                    refNotSource.add("task#" + vid + " parentTaskId=" + pid);
                }
                if (findVertexByTaskId(refGraph, pid) == null) {
                    refNotInGraph.add("task#" + vid + " parentTaskId=" + pid);
                }
            }
        }
        assertEquals(List.of(), refNotSource, "every parentTaskId MUST be a Task record of the source");
        assertEquals(List.of(), refNotInGraph, "every parentTaskId MUST be a vertex in the copy's graph");

        /* 072 Phase 15: was - the copying clone's own Task rows:
        ExecContextImpl clone = execContextRepository.findByIdNullable(clonedId);
        java.util.List<TaskImpl> clonedTasks = taskRepository.findByExecContextIdReadOnly(clonedId);
        Set<Long> clonedTaskRowIds = clonedTasks.stream().map(t -> t.id).collect(Collectors.toSet());
        ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentData.Graph clonedGraph = graphOf(clone.id);

        java.util.List<String> notInRows = new java.util.ArrayList<>();
        java.util.List<String> notInGraph = new java.util.ArrayList<>();

        for (TaskImpl ct : clonedTasks) {
            ai.metaheuristic.commons.yaml.task.TaskParamsYaml tpy = ct.getTaskParamsYaml();
            if (tpy.task == null || tpy.task.init == null || tpy.task.init.parentTaskIds == null) continue;
            for (Long pid : tpy.task.init.parentTaskIds) {
                if (!clonedTaskRowIds.contains(pid)) {
                    notInRows.add("task#" + ct.id + " parentTaskId=" + pid);
                }
                ai.metaheuristic.ai.dispatcher.data.ExecContextData.TaskVertex v =
                        findVertexByTaskId(clonedGraph, pid);
                if (v == null) {
                    notInGraph.add("task#" + ct.id + " parentTaskId=" + pid);
                }
            }
        }

        org.slf4j.LoggerFactory.getLogger(getClass())
                .info("DIAG7: clonedTasksCount={} notInRows={} notInGraph={}",
                        clonedTasks.size(), notInRows, notInGraph);

        assertThat(notInRows)
                .as("every parentTaskId MUST point at a clone-EC task row")
                .isEmpty();
        assertThat(notInGraph)
                .as("every parentTaskId MUST be a vertex in the cloned graph "
                  + "(this is the runtime invariant TaskVariableInitTxService line 184)")
                .isEmpty();
        */
    }


    // 072 Phase 15 (the user, 2026-12-04: deleted with the code it tested): test_clone_strangerParentTaskId_inSourceParams_isPreservedAsIsAfterClone
    // - it pinned the copying clone's parent-id rewrite (rewriteClonedTaskParentIds / rewriteTaskParamsIds), gone with it

    private List<Variable> variablesByExecContext(Long execContextId) {
        // pull the variable IDs the same way the service does — straight from the
        // ExecContextVariableState content — then load each Variable row.
        ExecContextImpl ec = execContextRepository.findByIdNullable(execContextId);
        if (ec == null) {
            return List.of();
        }
        // 041 Phase 21: the service reads them from the segments
        Set<Long> ids = segmentReadService.referencedVariableIds(ec.id);
        if (ids.isEmpty()) {
            return List.of();
        }
        return ids.stream()
                .map(id -> variableRepository.findById(id).orElse(null))
                .filter(java.util.Objects::nonNull)
                .toList();
    }

    /** 041 Phase 21: the graph derived from the ExecContext's segments (the whole-ExecContext graph record is gone). */
    private ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentData.Graph graphOf(Long execContextId) {
        return segmentReadService.graph(execContextId);
    }

    /** The vertex of Task {@code taskId} in {@code graph}, or null - what ExecContextGraphService.findVertexByTaskId returned. */
    private static ai.metaheuristic.ai.dispatcher.data.ExecContextData.@org.jspecify.annotations.Nullable TaskVertex findVertexByTaskId(
            ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentData.Graph graph, Long taskId) {
        final ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentData.Node n = graph.nodes().get(taskId);
        return n == null ? null : new ai.metaheuristic.ai.dispatcher.data.ExecContextData.TaskVertex(n.taskId(), n.ctx(), n.tag());
    }
}
