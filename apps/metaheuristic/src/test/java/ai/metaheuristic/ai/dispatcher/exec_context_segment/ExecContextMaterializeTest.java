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

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextJoin;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegment;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCloneService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTaskResettingService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextJoinRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskResetService;
import ai.metaheuristic.ai.dispatcher.variable.VariableSyncService;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeInitService;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentParams;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.commons.CommonConsts;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN Phase 12: in a copy by reference ({@link ExecContextCloneService#cloneByReference}),
 * a reference Task becomes real when MH writes it ({@link ExecContextMaterializeTxService}) - and is never written in
 * place.
 *
 * <p>Every test checks that the source ExecContext's Task, Variable, segment and join records are byte-identical before
 * and after. The reset test resets from the top-level anchor {@code entry}: every Task it re-runs reads only the copy's
 * own Variables (its ExecContext-level input {@code items} and what the re-run produces), so it needs no reader of a
 * referenced Variable - those go through the entries in Phase 13.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecContextMaterializeTest extends PreparingSourceCode {

    /** One output-producing Task and one that reads it. */
    private static final SegmentFixtureShapes.Shape OUTPUT = new SegmentFixtureShapes.Shape("materialize-output", """
            source "materialize-output-1.0" {
                variables {
                    inline mst {
                        val = "first"
                    }
                }
                produce := internal mh.string-as-variable {
                    meta mapping = "mapping: [{key: mst, name: val, output: produced}]"
                    -> produced: ext=".txt"
                    timeout 60
                }
                consume := internal mh.nop {
                    <- produced
                    timeout 60
                }
            }
            """, null);

    @Autowired private PreparingSourceCodeInitService preparingSourceCodeInitService;
    @Autowired private ExecContextBaselineSupport support;
    @Autowired private ExecContextCloneService cloneService;
    @Autowired private ExecContextAnchorService anchorService;
    @Autowired private ExecContextSegmentReadService segmentReadService;
    @Autowired private ExecContextSegmentRepository segmentRepository;
    @Autowired private ExecContextJoinRepository joinRepository;
    @Autowired private TaskRepository taskRepository;
    @Autowired private VariableRepository variableRepository;
    @Autowired private TaskResetService taskResetService;
    @Autowired private ExecContextTaskResettingService execContextTaskResettingService;
    @Autowired private VariableTxService variableTxService;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://clone-by-reference-s6-anchored", EnumsApi.SourceCodeLang.mhsc,
                ExecContextCloneByReferenceTest.S6_ANCHORED.mhsc());
    }

    private Long runToFinished(SegmentFixtureShapes.Shape shape) {
        final PreparingData.PreparingSourceCodeData data =
                preparingSourceCodeInitService.beforePreparingSourceCode(shape.mhsc(), EnumsApi.SourceCodeLang.mhsc);
        final ExecContextBaselineSupport.StepRun run = support.runStepByStep(() -> {
            final ExecContextImpl ec = support.createAndStart(data, shape.items());
            setExecContextForTest(ec);
            return ec.id;
        }, 100);
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(run.execContextId()), "FIXTURE: the source must reach FINISHED");
        return run.execContextId();
    }

    /** Every record of the ExecContext as text: segments, join records, Variables, Tasks - for byte-identity. */
    private List<String> records(Long ecId) {
        final List<String> out = new ArrayList<>();
        final List<ExecContextSegment> segs = new ArrayList<>();
        segmentRepository.findAllById(segmentRepository.findIdsByExecContextId(ecId)).forEach(segs::add);
        segs.sort(Comparator.comparing(s -> s.id));
        segs.forEach(s -> out.add("segment " + s.id + " " + s.lineCtxId + " fork=" + s.forkTaskId + " hash=" + s.structureHash + " " + s.getParams()));
        for (Long id : joinRepository.findIdsByExecContextId(ecId)) {
            final ExecContextJoin j = joinRepository.findById(id).orElseThrow();
            out.add("join " + j.id + " " + j.joinTaskId + " " + j.linesRegistered + "/" + j.linesFinished + "/" + j.linesDead + " " + j.closed);
        }
        variables(ecId).forEach(v -> out.add("variable " + v.id + " " + v.name + "@" + v.taskContextId + " blob=" + v.variableBlobId
                + " inited=" + v.inited + " nullified=" + v.nullified + " " + v.getParams()));
        taskRepository.findByExecContextIdReadOnly(ecId).stream().sorted(Comparator.comparing(t -> t.id))
                .forEach(t -> out.add("task " + t.id + " state=" + t.execState + " completed=" + t.completed + " " + t.getParams()));
        return out;
    }

    private List<Variable> variables(Long ecId) {
        final List<Variable> out = new ArrayList<>();
        variableRepository.findAllById(variableRepository.findAllByExecContextId(PageRequest.of(0, 10_000), ecId)).forEach(out::add);
        out.sort(Comparator.comparing(v -> v.id));
        return out;
    }

    private Long taskOf(Long ecId, String processCode) {
        return support.rows(ecId).stream().filter(r -> processCode.equals(r.processCode())).map(ExecContextBaselineSupport.TaskRow::id)
                .findFirst().orElseThrow(() -> new AssertionError("no Task of " + processCode + " in ExecContext #" + ecId));
    }

    /** processCode@ctx of every Task of {@code ecId}, by id. */
    private Map<Long, String> keys(Long ecId) {
        final Map<Long, String> m = new HashMap<>();
        support.rows(ecId).forEach(r -> m.put(r.id(), r.key()));
        return m;
    }

    private Map<Long, ExecContextSegmentParams.Vertex> vertices(Long ecId) {
        final Map<Long, ExecContextSegmentParams.Vertex> m = new HashMap<>();
        for (Long id : segmentRepository.findIdsByExecContextId(ecId)) {
            segmentRepository.findById(id).orElseThrow().getExecContextSegmentParams().lines
                    .forEach(line -> line.tasks.forEach(v -> m.put(v.taskId, v)));
        }
        return m;
    }

    private ExecContextApiData.@Nullable VariableState entryOf(Long ecId, Long taskId) {
        for (Long id : segmentRepository.findIdsByExecContextId(ecId)) {
            for (ExecContextApiData.VariableState e : segmentRepository.findById(id).orElseThrow().getExecContextSegmentParams().variableStates) {
                if (taskId.equals(e.taskId)) {
                    return e;
                }
            }
        }
        return null;
    }

    private static String messages(Throwable th) {
        final StringBuilder sb = new StringBuilder();
        for (Throwable t = th; t != null; t = t.getCause()) {
            sb.append(t.getClass().getSimpleName()).append(": ").append(t.getMessage()).append(" | ");
        }
        return sb.toString();
    }

    @Test
    public void test_resetFromAnchorInACopy_makesRealTheResetTaskAndItsDescendants_runsToFinished() {
        final Long sourceId = runToFinished(ExecContextCloneByReferenceTest.S6_ANCHORED);
        final List<String> sourceBefore = records(sourceId);
        final Map<Long, String> sourceKeys = keys(sourceId);

        final Long copyId = cloneService.cloneByReference(sourceId).clonedExecContextId();
        final ExecContextAnchor entry = new ExecContextAnchor(CommonConsts.TOP_LEVEL_CONTEXT_ID, "entry");
        final Long startRef = anchorService.resolveTaskId(copyId, entry);
        assertNotNull(startRef);
        final Set<Long> resetSet = new TreeSet<>();
        resetSet.add(startRef);
        segmentReadService.descendants(copyId, startRef).forEach(v -> resetSet.add(v.taskId));
        final List<String> expectedKeys = resetSet.stream().map(sourceKeys::get).sorted().toList();

        final AtomicReference<List<String>> keysAfterReset = new AtomicReference<>();
        final AtomicReference<Map<Long, ExecContextSegmentParams.Vertex>> verticesAfterReset = new AtomicReference<>();
        final ExecContextBaselineSupport.StepRun run = support.runStepByStep(() -> {
            taskResetService.resetFromAnchor(copyId, entry);
            keysAfterReset.set(support.rows(copyId).stream().map(ExecContextBaselineSupport.TaskRow::key).sorted().toList());
            verticesAfterReset.set(vertices(copyId));
            return copyId;
        }, 100);

        // exactly the reset Task and its descendants became real
        assertEquals(expectedKeys, keysAfterReset.get(),
                "right after the reset the copy's own Task records are the reset Task and its descendants");
        assertTrue(verticesAfterReset.get().keySet().stream().noneMatch(resetSet::contains),
                "no entry of the copy names a Task of the reset set any more");
        assertTrue(verticesAfterReset.get().values().stream().filter(v -> v.ref).map(v -> v.taskId).noneMatch(resetSet::contains),
                "none of them is still a reference");
        final Long startReal = anchorService.resolveTaskId(copyId, entry);
        assertNotNull(startReal);
        assertNotEquals(startRef, startReal, "the anchor resolves to the real start now - the same anchor, a new id");
        assertEquals(copyId, Objects.requireNonNull(taskRepository.findByIdReadOnly(startReal)).execContextId);

        // the copy runs to FINISHED
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(copyId),
                "the copy runs to FINISHED, steps:\n" + ExecContextBaselineSupport.describeSteps(run.steps()));
        assertEquals(1, run.steps().stream().flatMap(List::stream).filter("start@1"::equals).count(), "start ran in the copy");
        assertEquals(1, run.steps().stream().flatMap(List::stream).filter("post@1"::equals).count(), "post ran in the copy");

        // the source is untouched
        assertEquals(sourceBefore, records(sourceId), "the source's Task, Variable, segment and join records are byte-identical");
    }

    @Test
    public void test_writingAReferenceTaskDirectly_isRefused() {
        final Long sourceId = runToFinished(ExecContextCloneByReferenceTest.S6_ANCHORED);
        final List<String> sourceBefore = records(sourceId);
        final Long copyId = cloneService.cloneByReference(sourceId).clonedExecContextId();
        final Long postRef = taskOf(sourceId, "post");
        assertTrue(vertices(copyId).get(postRef).ref, "FIXTURE: post is a reference in the copy");

        final Throwable th = assertThrows(Throwable.class, () -> ExecContextSyncService.getWithSyncVoid(copyId,
                () -> execContextTaskResettingService.resetTaskWithTx(copyId, postRef)));
        assertTrue(messages(th).contains("01.965.010"), "refused by the guard of 2.2.10, got: " + messages(th));

        assertTrue(taskRepository.findByExecContextIdReadOnly(copyId).isEmpty(), "nothing became real");
        assertEquals(sourceBefore, records(sourceId), "the owner's records are byte-identical");
    }

    @Test
    public void test_overwritingAReferenceTasksOutput_makesTheTaskReal_stateUnchanged() {
        final Long sourceId = runToFinished(OUTPUT);
        final List<String> sourceBefore = records(sourceId);
        final Variable produced = variables(sourceId).stream().filter(v -> "produced".equals(v.name)).findFirst().orElseThrow();
        assertTrue(produced.inited, "FIXTURE: produce ran");
        final Long produceRef = taskOf(sourceId, "produce");
        final Long consumeRef = taskOf(sourceId, "consume");
        final TaskImpl produceOwner = Objects.requireNonNull(taskRepository.findByIdReadOnly(produceRef));

        final Long copyId = cloneService.cloneByReference(sourceId).clonedExecContextId();
        assertTrue(variables(copyId).isEmpty(), "FIXTURE: 'produced' is a Task's output - the copy owns no Variable");

        // what RG does to a Variable of its STAGE (RgObjectiveApplyService.overwriteVariableInClone): reset it, then store
        final byte[] bytes = "second".getBytes(StandardCharsets.UTF_8);
        ExecContextSyncService.getWithSyncVoid(copyId, () -> VariableSyncService.getWithSyncVoid(produced.id,
                () -> variableTxService.resetVariableTx(copyId, produced.id)));
        ExecContextSyncService.getWithSyncVoid(copyId, () -> VariableSyncService.getWithSyncVoid(produced.id,
                () -> variableTxService.storeVariable(new ByteArrayInputStream(bytes), bytes.length, copyId, produceRef, produced.id)));

        // produce became real, with its state
        final List<TaskImpl> own = taskRepository.findByExecContextIdReadOnly(copyId);
        assertEquals(1, own.size(), "only produce became real");
        final TaskImpl produceReal = own.getFirst();
        assertEquals("produce", produceReal.getTaskParamsYaml().task.processCode);
        assertEquals(produceOwner.execState, produceReal.execState, "its state is unchanged");
        final Map<Long, ExecContextSegmentParams.Vertex> v = vertices(copyId);
        assertFalse(v.get(produceReal.id).ref);
        assertFalse(v.containsKey(produceRef), "the entry was renamed");
        assertTrue(v.get(consumeRef).ref, "consume stays a reference");

        // the write went to the copy's Variable; the owner's is untouched
        final List<Variable> copyVars = variables(copyId);
        assertEquals(1, copyVars.size(), "the copy owns the copy of 'produced'");
        final Variable mine = copyVars.getFirst();
        assertEquals("produced", mine.name);
        assertTrue(mine.inited, "stored");
        assertNotEquals(produced.variableBlobId, mine.variableBlobId, "a new blob - the shared one is not written");
        assertEquals(mine.id, produceReal.getTaskParamsYaml().task.outputs.getFirst().id, "the real Task's output is the copy");
        final ExecContextApiData.VariableState produceEntry = Objects.requireNonNull(entryOf(copyId, produceReal.id));
        assertEquals(copyId, produceEntry.execContextId);
        assertEquals(mine.id, Objects.requireNonNull(produceEntry.outputs).getFirst().id);
        final ExecContextApiData.VariableState consumeEntry = Objects.requireNonNull(entryOf(copyId, consumeRef));
        assertEquals(mine.id, Objects.requireNonNull(consumeEntry.inputs).getFirst().id, "consume, a reference, now reads the copy");

        assertEquals(sourceBefore, records(sourceId), "the owner's records are byte-identical");
    }
}
