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

package ai.metaheuristic.ai.yaml.exec_context_segment;

import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.commons.json.versioning_json.BaseJsonUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 2 of 076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN: the params of the three part records - graph, task state, variable
 * state - round-trip through their JSON utils, and a segment's {@code lines} value moves into a graph record verbatim
 * (decision 2.2.4): taken from a V1 segment (no {@code ref} / {@code anchor}, with {@code registered}) it parses with
 * {@code ref} false and {@code anchor} null; taken from a V2 segment it keeps both.
 */
@Execution(ExecutionMode.CONCURRENT)
public class ExecContextSegmentPartsParamsTest {

    private static String withLinesOf(String segmentJson) {
        JsonNode lines = BaseJsonUtils.getMapper().readTree(segmentJson).get("lines");
        assertNotNull(lines, "the segment JSON must carry lines");
        return "{\"version\":1,\"lines\":" + lines + "}";
    }

    @Test
    public void test_graph_roundTrip() {
        ExecContextSegmentGraphParams p = new ExecContextSegmentGraphParams();
        ExecContextSegmentGraphParams.Line root = new ExecContextSegmentGraphParams.Line("1", null);
        root.tasks.add(new ExecContextSegmentGraphParams.Vertex(1L, null));
        root.tasks.add(new ExecContextSegmentGraphParams.Vertex(2L, "terminal", true, "A1"));
        p.lines.add(root);
        p.lines.add(new ExecContextSegmentGraphParams.Line("1,2#3", 2L));

        String json = ExecContextSegmentGraphParamsUtils.BASE_UTILS.toString(p);
        assertTrue(json.startsWith("{\"version\":1"), json);
        assertFalse(json.contains("registered"), "a graph record carries no registered flag (decision 2.3.3): " + json);

        ExecContextSegmentGraphParams read = ExecContextSegmentGraphParamsUtils.BASE_UTILS.to(json);
        assertEquals(2, read.lines.size());
        assertEquals("1", read.lines.get(0).ctx);
        assertNull(read.lines.get(0).forkTaskId);
        assertEquals(List.of(1L, 2L), read.lines.get(0).tasks.stream().map(v -> v.taskId).toList());
        assertNull(read.lines.get(0).tasks.get(0).tag);
        assertFalse(read.lines.get(0).tasks.get(0).ref);
        assertNull(read.lines.get(0).tasks.get(0).anchor);
        assertEquals("terminal", read.lines.get(0).tasks.get(1).tag);
        assertTrue(read.lines.get(0).tasks.get(1).ref);
        assertEquals("A1", read.lines.get(0).tasks.get(1).anchor);
        assertEquals("1,2#3", read.lines.get(1).ctx);
        assertEquals(2L, read.lines.get(1).forkTaskId);
        assertTrue(read.lines.get(1).tasks.isEmpty());
    }

    @Test
    public void test_graph_fromLinesOfV1Segment_refFalseAnchorNull() {
        ExecContextSegmentParamsV1 v1 = new ExecContextSegmentParamsV1();
        ExecContextSegmentParamsV1.LineV1 line = new ExecContextSegmentParamsV1.LineV1();
        line.ctx = "1,2#1";
        line.forkTaskId = 7L;
        line.registered = true;
        ExecContextSegmentParamsV1.VertexV1 a = new ExecContextSegmentParamsV1.VertexV1();
        a.taskId = 11L;
        ExecContextSegmentParamsV1.VertexV1 b = new ExecContextSegmentParamsV1.VertexV1();
        b.taskId = 12L;
        b.tag = "terminal";
        line.tasks.add(a);
        line.tasks.add(b);
        v1.lines.add(line);
        v1.states.put(11L, EnumsApi.TaskExecState.OK);

        String segmentJson = new ExecContextSegmentParamsUtilsV1().toString(v1);
        ExecContextSegmentGraphParams g = ExecContextSegmentGraphParamsUtils.BASE_UTILS.to(withLinesOf(segmentJson));

        assertEquals(1, g.lines.size());
        ExecContextSegmentGraphParams.Line l = g.lines.getFirst();
        assertEquals("1,2#1", l.ctx);
        assertEquals(7L, l.forkTaskId);
        assertEquals(List.of(11L, 12L), l.tasks.stream().map(v -> v.taskId).toList());
        assertNull(l.tasks.get(0).tag);
        assertEquals("terminal", l.tasks.get(1).tag);
        for (ExecContextSegmentGraphParams.Vertex v : l.tasks) {
            assertFalse(v.ref, "a V1 entry is a real Task");
            assertNull(v.anchor, "a V1 entry carries no anchor");
        }
    }

    @Test
    public void test_graph_fromLinesOfV2Segment_refAndAnchorKept() {
        // 076 Phase 9: the head is V3 (the tries only) - a V2 segment text is written by the V2 util
        ExecContextSegmentParamsV2 p = new ExecContextSegmentParamsV2();
        ExecContextSegmentParamsV2.LineV2 line = new ExecContextSegmentParamsV2.LineV2();
        line.ctx = "1,2#4";
        line.forkTaskId = 9L;
        line.registered = true;
        ExecContextSegmentParamsV2.VertexV2 a = new ExecContextSegmentParamsV2.VertexV2();
        a.taskId = 41L;
        a.ref = true;
        ExecContextSegmentParamsV2.VertexV2 b = new ExecContextSegmentParamsV2.VertexV2();
        b.taskId = 42L;
        b.tag = "terminal";
        b.anchor = "END";
        line.tasks.add(a);
        line.tasks.add(b);
        p.lines.add(line);

        String segmentJson = new ExecContextSegmentParamsUtilsV2().toString(p);
        ExecContextSegmentGraphParams g = ExecContextSegmentGraphParamsUtils.BASE_UTILS.to(withLinesOf(segmentJson));

        ExecContextSegmentGraphParams.Line l = g.lines.getFirst();
        assertEquals("1,2#4", l.ctx);
        assertEquals(9L, l.forkTaskId);
        assertTrue(l.tasks.get(0).ref);
        assertNull(l.tasks.get(0).anchor);
        assertFalse(l.tasks.get(1).ref);
        assertEquals("END", l.tasks.get(1).anchor);
        assertEquals("terminal", l.tasks.get(1).tag);
    }

    @Test
    public void test_taskState_roundTrip() {
        ExecContextSegmentTaskStateParams p = new ExecContextSegmentTaskStateParams();
        p.states.put(11L, EnumsApi.TaskExecState.OK);
        p.states.put(12L, EnumsApi.TaskExecState.SKIPPED);
        p.registeredLines.add("1,2#1");
        p.registeredLines.add("1,2#5");

        String json = ExecContextSegmentTaskStateParamsUtils.BASE_UTILS.toString(p);
        assertTrue(json.startsWith("{\"version\":1"), json);

        ExecContextSegmentTaskStateParams read = ExecContextSegmentTaskStateParamsUtils.BASE_UTILS.to(json);
        assertEquals(2, read.states.size());
        assertEquals(EnumsApi.TaskExecState.OK, read.states.get(11L));
        assertEquals(EnumsApi.TaskExecState.SKIPPED, read.states.get(12L));
        assertEquals(Set.of("1,2#1", "1,2#5"), read.registeredLines);
    }

    @Test
    public void test_taskState_statesOfV1Segment_readVerbatim_noRegisteredLines() {
        ExecContextSegmentParamsV1 v1 = new ExecContextSegmentParamsV1();
        v1.states.put(11L, EnumsApi.TaskExecState.OK);
        v1.states.put(12L, EnumsApi.TaskExecState.ERROR);
        JsonNode states = BaseJsonUtils.getMapper().readTree(new ExecContextSegmentParamsUtilsV1().toString(v1)).get("states");

        ExecContextSegmentTaskStateParams read = ExecContextSegmentTaskStateParamsUtils.BASE_UTILS.to(
                "{\"version\":1,\"states\":" + states + "}");
        assertEquals(EnumsApi.TaskExecState.OK, read.states.get(11L));
        assertEquals(EnumsApi.TaskExecState.ERROR, read.states.get(12L));
        assertTrue(read.registeredLines.isEmpty(), "absent registeredLines reads as none");
    }

    @Test
    public void test_variableState_roundTrip() {
        ExecContextApiData.VariableState vs = new ExecContextApiData.VariableState();
        vs.taskId = 11L;
        vs.execContextId = 5L;
        vs.taskContextId = "1,2#1";
        vs.process = "p1";
        vs.functionCode = "mh.nop";
        ExecContextApiData.VariableInfo out = new ExecContextApiData.VariableInfo(21L, "v1", EnumsApi.VariableContext.local, "txt");
        out.inited = true;
        vs.outputs = List.of(out);

        ExecContextSegmentVariableStateParams p = new ExecContextSegmentVariableStateParams();
        p.variableStates.add(vs);

        String json = ExecContextSegmentVariableStateParamsUtils.BASE_UTILS.toString(p);
        assertTrue(json.startsWith("{\"version\":1"), json);

        ExecContextSegmentVariableStateParams read = ExecContextSegmentVariableStateParamsUtils.BASE_UTILS.to(json);
        assertEquals(1, read.variableStates.size());
        ExecContextApiData.VariableState r = read.variableStates.getFirst();
        assertEquals(11L, r.taskId);
        assertEquals(5L, r.execContextId);
        assertEquals("1,2#1", r.taskContextId);
        assertEquals("p1", r.process);
        assertEquals("mh.nop", r.functionCode);
        assertNotNull(r.outputs);
        assertEquals(1, r.outputs.size());
        assertEquals(21L, r.outputs.getFirst().id);
        assertEquals("v1", r.outputs.getFirst().name);
        assertTrue(r.outputs.getFirst().inited);
        assertEquals("txt", r.outputs.getFirst().ext);
    }

    @Test
    public void test_variableState_empty_roundTrip() {
        String json = ExecContextSegmentVariableStateParamsUtils.BASE_UTILS.toString(new ExecContextSegmentVariableStateParams());
        assertTrue(ExecContextSegmentVariableStateParamsUtils.BASE_UTILS.to(json).variableStates.isEmpty());
    }
}
