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

import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN Phase 12, Spring-less: {@link SegmentClone#materialized} - a segment's params
 * after some references became real - and {@link ExecContextMaterializeTxService#rewrite} - a real Task's params.
 *
 * <p>The copy is ExecContext #9; its references name the owner #5's Tasks 10 (head), 11 (anchored {@code reset}), 12
 * (tail, not made real) and Variables 100 (11's output, read by 12) and 200 (the copy's own ExecContext-level input).
 *
 * <p>076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phases 4 - 6: the segment's content is a {@link SegmentContent}.
 */
@Execution(ExecutionMode.CONCURRENT)
class SegmentCloneMaterializedTest {

    private static final Long COPY = 9L;
    private static final Long OWNER = 5L;

    private static ExecContextApiData.VariableInfo vi(Long id, String name) {
        return new ExecContextApiData.VariableInfo(id, name, EnumsApi.VariableContext.local, ".txt");
    }

    private static ExecContextApiData.VariableState entry(Long taskId, List<ExecContextApiData.VariableInfo> in, List<ExecContextApiData.VariableInfo> out) {
        final ExecContextApiData.VariableState e = new ExecContextApiData.VariableState();
        e.taskId = taskId;
        e.execContextId = OWNER;
        e.taskContextId = "1,2#1";
        e.process = "p" + taskId;
        e.functionCode = "mh.nop";
        e.inputs = in;
        e.outputs = out;
        return e;
    }

    private static SegmentContent copySegment() {
        final SegmentContent p = SegmentContent.empty();
        final ExecContextSegmentGraphParams.Line line = new ExecContextSegmentGraphParams.Line("1,2#1", 10L);
        p.taskState().registeredLines.add("1,2#1");
        line.tasks.add(new ExecContextSegmentGraphParams.Vertex(10L, null, true, null));
        line.tasks.add(new ExecContextSegmentGraphParams.Vertex(11L, null, true, "reset"));
        line.tasks.add(new ExecContextSegmentGraphParams.Vertex(12L, "terminal", true, null));
        p.graph().lines.add(line);
        p.taskState().states.put(10L, EnumsApi.TaskExecState.OK);
        p.taskState().states.put(11L, EnumsApi.TaskExecState.OK);
        p.taskState().states.put(12L, EnumsApi.TaskExecState.OK);
        p.triesWasMade().put(11L, 2);
        p.variableState().variableStates.add(entry(11L, List.of(vi(200L, "items")), List.of(vi(100L, "mid"))));
        p.variableState().variableStates.add(entry(12L, List.of(vi(100L, "mid")), List.of()));
        return p;
    }

    @Test
    void test_materialized_renamesTheRealTasks_keepsTheRestReferences() {
        final SegmentContent p = SegmentClone.materialized(copySegment(), Map.of(10L, 70L, 11L, 71L), Map.of(100L, 300L), COPY);

        final ExecContextSegmentGraphParams.Line line = p.graph().lines.getFirst();
        assertEquals(70L, line.forkTaskId, "a fork on a renamed Task follows it");
        assertTrue(p.taskState().registeredLines.contains(line.ctx));
        assertEquals(List.of(
                        new ExecContextSegmentGraphParams.Vertex(70L, null, false, null),
                        new ExecContextSegmentGraphParams.Vertex(71L, null, false, "reset"),
                        new ExecContextSegmentGraphParams.Vertex(12L, "terminal", true, null)),
                line.tasks, "renamed entries are real, the anchor stays; the rest stays a reference");
        assertEquals(Map.of(70L, EnumsApi.TaskExecState.OK, 71L, EnumsApi.TaskExecState.OK, 12L, EnumsApi.TaskExecState.OK), p.taskState().states);
        assertEquals(Map.of(71L, 2), p.triesWasMade());

        final ExecContextApiData.VariableState e11 = p.variableState().variableStates.get(0);
        assertEquals(71L, e11.taskId);
        assertEquals(COPY, e11.execContextId, "the entry of a renamed Task is this ExecContext's");
        assertEquals(200L, e11.inputs.getFirst().id, "an id in no map stays");
        assertEquals(300L, e11.outputs.getFirst().id, "the output follows its copy");

        final ExecContextApiData.VariableState e12 = p.variableState().variableStates.get(1);
        assertEquals(12L, e12.taskId);
        assertEquals(OWNER, e12.execContextId, "a reference's entry keeps its owner");
        assertEquals(300L, e12.inputs.getFirst().id, "a reference that reads a copied output reads the copy");
    }

    @Test
    void test_materialized_doesNotTouchTheSource() {
        final SegmentContent source = copySegment();
        SegmentClone.materialized(source, Map.of(10L, 70L), Map.of(100L, 300L), COPY);
        assertEquals(10L, source.graph().lines.getFirst().tasks.getFirst().taskId);
        assertTrue(source.graph().lines.getFirst().tasks.getFirst().ref);
        assertEquals(100L, source.variableState().variableStates.getFirst().outputs.getFirst().id);
    }

    @Test
    void test_materialized_withEmptyMaps_isTheSameParams() {
        final SegmentContent source = copySegment();
        final SegmentContent p = SegmentClone.materialized(source, Map.of(), Map.of(), COPY);
        assertEquals(source.graph().lines, p.graph().lines);
        assertEquals(source.taskState().states, p.taskState().states);
        assertEquals(source.taskState().registeredLines, p.taskState().registeredLines);
        assertEquals(source.triesWasMade(), p.triesWasMade());
        assertEquals(OWNER, p.variableState().variableStates.getFirst().execContextId);
    }

    private static TaskParamsYaml tpy(Long in1, Long out1, List<Long> parents) {
        final TaskParamsYaml tpy = new TaskParamsYaml();
        final TaskParamsYaml.InputVariable a = new TaskParamsYaml.InputVariable();
        a.id = in1;
        a.name = "items";
        a.context = EnumsApi.VariableContext.local;
        tpy.task.inputs.add(a);
        final TaskParamsYaml.InputVariable g = new TaskParamsYaml.InputVariable();
        g.id = 100L;
        g.name = "aGlobal";
        g.context = EnumsApi.VariableContext.global;
        tpy.task.inputs.add(g);
        final TaskParamsYaml.OutputVariable o = new TaskParamsYaml.OutputVariable();
        o.id = out1;
        o.name = "mid";
        o.context = EnumsApi.VariableContext.local;
        tpy.task.outputs.add(o);
        tpy.task.init = new TaskParamsYaml.Init(parents, EnumsApi.TaskExecState.NONE);
        return tpy;
    }

    @Test
    void test_rewrite_inputsThroughTheEntryThenTheMap_outputsAndParentsThroughTheMaps_globalsKept() {
        // the owner's record reads items #150 (the owner's input); the copy's entry names the copy's own items #200
        final TaskParamsYaml t = tpy(150L, 100L, List.of(10L, 8L));
        final boolean changed = ExecContextMaterializeTxService.rewrite(t, Map.of(10L, 70L), Map.of(100L, 300L), Map.of("items", 200L));

        assertTrue(changed);
        assertEquals(200L, t.task.inputs.get(0).id, "an input is the one the Task's entry in this ExecContext names");
        assertEquals(100L, t.task.inputs.get(1).id, "a global input is never remapped");
        assertEquals(300L, t.task.outputs.getFirst().id, "the output is its copy");
        assertNotNull(t.task.init);
        assertEquals(List.of(70L, 8L), t.task.init.parentTaskIds, "a renamed parent follows; a parent outside the set stays");
    }

    @Test
    void test_rewrite_nothingToChange_returnsFalse() {
        final TaskParamsYaml t = tpy(150L, 100L, List.of(8L));
        assertFalse(ExecContextMaterializeTxService.rewrite(t, Map.of(10L, 70L), Map.of(999L, 998L), Map.of()));
        assertEquals(150L, t.task.inputs.getFirst().id);
        assertEquals(List.of(8L), t.task.init.parentTaskIds);
    }
}
