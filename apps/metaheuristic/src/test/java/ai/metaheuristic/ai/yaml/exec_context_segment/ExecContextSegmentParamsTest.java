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
import ai.metaheuristic.commons.exceptions.ParamsProcessingException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * JSON params of an ExecContext segment (041-EXEC-CONTEXT-SEGMENTS-PLAN, Phase 3): what is written is what is read
 * back - structure, task states, tries, variable-state entries - and the stored form is versioned JSON.
 *
 * <p>076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 9: the head is version 3 - the tries only. The structure, the states and
 * the variable-state entries are still what a V1 / V2 text holds and what its own util reads back; reading such a text
 * through the chain fails closed with {@code 01.960.060} unless all three are empty (decision 2.2.5). The entries'
 * {@code ref} / {@code anchor} stored form is the graph record's now.
 */
@Execution(ExecutionMode.CONCURRENT)
public class ExecContextSegmentParamsTest {

    private static final ExecContextSegmentParamsUtilsV1 UTILS_V1 = new ExecContextSegmentParamsUtilsV1();
    private static final ExecContextSegmentParamsUtilsV2 UTILS_V2 = new ExecContextSegmentParamsUtilsV2();

    /** 076 Phase 9: the head params - the tries only. */
    private static ExecContextSegmentParams sample() {
        ExecContextSegmentParams p = new ExecContextSegmentParams();
        p.triesWasMade.put(4L, 1);
        p.triesWasMade.put(5L, 3);
        return p;
    }

    private static ExecContextSegmentParamsV2.VertexV2 vertexV2(Long taskId, @Nullable String tag) {
        ExecContextSegmentParamsV2.VertexV2 v = new ExecContextSegmentParamsV2.VertexV2();
        v.taskId = taskId;
        v.tag = tag;
        return v;
    }

    /** 076 Phase 9: the former sample - structure, states, tries, variable-state entries - as a V2 text holds them. */
    private static ExecContextSegmentParamsV2 sampleV2() {
        ExecContextSegmentParamsV2 p = new ExecContextSegmentParamsV2();

        ExecContextSegmentParamsV2.LineV2 root = new ExecContextSegmentParamsV2.LineV2();
        root.ctx = "1";
        root.forkTaskId = null;
        root.tasks.add(vertexV2(1L, null));
        root.tasks.add(vertexV2(2L, null));
        root.tasks.add(vertexV2(3L, "terminal"));
        p.lines.add(root);

        ExecContextSegmentParamsV2.LineV2 line = new ExecContextSegmentParamsV2.LineV2();
        line.ctx = "1,2#1";
        line.forkTaskId = 2L;
        line.tasks.add(vertexV2(4L, null));
        line.tasks.add(vertexV2(5L, null));
        p.lines.add(line);

        p.states.put(1L, EnumsApi.TaskExecState.OK);
        p.states.put(4L, EnumsApi.TaskExecState.SKIPPED);
        p.triesWasMade.put(4L, 1);

        ExecContextApiData.VariableState vs = new ExecContextApiData.VariableState();
        vs.taskId = 4L;
        vs.execContextId = 42L;
        vs.taskContextId = "1,2#1";
        vs.process = "lineHead";
        vs.functionCode = "mh.nop";
        p.variableStates.add(vs);
        return p;
    }

    private static ExecContextSegmentParamsV2 roundTripV2(ExecContextSegmentParamsV2 p) {
        return UTILS_V2.to(UTILS_V2.toString(p));
    }

    private static void assertFailsClosed(String json) {
        ParamsProcessingException e = assertThrows(ParamsProcessingException.class, () -> ExecContextSegmentParamsUtils.BASE_UTILS.to(json),
                "a V1 / V2 text with a non-empty lines, states or variableStates must not upgrade: " + json);
        assertNotNull(e.getMessage());
        assertTrue(e.getMessage().startsWith("01.960.060"), e.getMessage());
    }

    @Test
    public void test_roundTrip_keepsStructure() {
        // 076 Phase 9: the head writes no structure
        String json = ExecContextSegmentParamsUtils.BASE_UTILS.toString(sample());
        assertFalse(json.contains("\"lines\""), "the segment's lines live in its graph record: " + json);

        // the structure a V2 text holds survives its own util's round trip
        ExecContextSegmentParamsV2 back = roundTripV2(sampleV2());
        assertNotNull(back);
        assertEquals(2, back.lines.size());

        ExecContextSegmentParamsV2.LineV2 root = back.lines.get(0);
        assertEquals("1", root.ctx);
        assertNull(root.forkTaskId, "the root chain has no fork");
        assertEquals(List.of(1L, 2L, 3L), root.tasks.stream().map(v -> v.taskId).toList(), "chain order must survive");
        assertNull(root.tasks.get(0).tag);
        assertEquals("terminal", root.tasks.get(2).tag);

        ExecContextSegmentParamsV2.LineV2 line = back.lines.get(1);
        assertEquals("1,2#1", line.ctx);
        assertEquals(2L, line.forkTaskId);
        assertEquals(List.of(4L, 5L), line.tasks.stream().map(v -> v.taskId).toList());
    }

    @Test
    public void test_roundTrip_keepsStatesAndTries() {
        // 076 Phase 9: the head keeps the tries, and writes no states
        String json = ExecContextSegmentParamsUtils.BASE_UTILS.toString(sample());
        assertFalse(json.contains("\"states\""), "the segment's states live in its task-state record: " + json);
        ExecContextSegmentParams head = ExecContextSegmentParamsUtils.BASE_UTILS.to(json);
        assertNotNull(head);
        assertEquals(Map.of(4L, 1, 5L, 3), head.triesWasMade);

        ExecContextSegmentParamsV2 back = roundTripV2(sampleV2());
        assertNotNull(back);
        assertEquals(2, back.states.size());
        assertEquals(EnumsApi.TaskExecState.OK, back.states.get(1L));
        assertEquals(EnumsApi.TaskExecState.SKIPPED, back.states.get(4L));
        assertEquals(1, back.triesWasMade.get(4L));
    }

    @Test
    public void test_roundTrip_keepsVariableStates() {
        // 076 Phase 9: the head writes no variable-state entry
        String json = ExecContextSegmentParamsUtils.BASE_UTILS.toString(sample());
        assertFalse(json.contains("\"variableStates\""), "the segment's entries live in its variable-state record: " + json);

        ExecContextSegmentParamsV2 back = roundTripV2(sampleV2());
        assertNotNull(back);
        assertEquals(1, back.variableStates.size());
        ExecContextApiData.VariableState vs = back.variableStates.getFirst();
        assertEquals(4L, vs.taskId);
        assertEquals(42L, vs.execContextId);
        assertEquals("1,2#1", vs.taskContextId);
        assertEquals("lineHead", vs.process);
        assertEquals("mh.nop", vs.functionCode);
    }

    @Test
    public void test_emptyParams_roundTrip() {
        ExecContextSegmentParams back = ExecContextSegmentParamsUtils.BASE_UTILS.to(
                ExecContextSegmentParamsUtils.BASE_UTILS.toString(new ExecContextSegmentParams()));
        assertNotNull(back);
        assertEquals(3, back.version);
        assertTrue(back.triesWasMade.isEmpty());
    }

    @Test
    public void test_storedFormIsJsonWithVersionFirst() {
        String json = ExecContextSegmentParamsUtils.BASE_UTILS.toString(sample());
        // before plan 072 Phase 2: assertTrue(json.startsWith("{\"version\":1"), "the stored form must be JSON starting with the version, was: " + json);
        // before plan 076 Phase 9: assertTrue(json.startsWith("{\"version\":2"), "the stored form must be JSON starting with the version, was: " + json);
        assertTrue(json.startsWith("{\"version\":3"), "the stored form must be JSON starting with the version, was: " + json);
    }

    @Test
    public void test_readsHandWrittenV1() {
        String json = """
                {"version":1,"lines":[{"ctx":"1","forkTaskId":null,"tasks":[{"taskId":7,"tag":"terminal"}]},\
                {"ctx":"1,3#2","forkTaskId":7,"tasks":[{"taskId":8,"tag":null}]}],\
                "states":{"7":"OK","8":"NONE"},"triesWasMade":{"8":2},"variableStates":[]}""";
        // 076 Phase 9: V1 still reads into V2 with all it holds ...
        ExecContextSegmentParamsV2 p = UTILS_V1.upgradeTo(UTILS_V1.to(json));
        assertNotNull(p);
        assertEquals(2, p.lines.size());
        assertEquals("terminal", p.lines.get(0).tasks.getFirst().tag);
        assertEquals(7L, p.lines.get(1).forkTaskId);
        assertEquals(8L, p.lines.get(1).tasks.getFirst().taskId);
        assertEquals(EnumsApi.TaskExecState.OK, p.states.get(7L));
        assertEquals(EnumsApi.TaskExecState.NONE, p.states.get(8L));
        assertEquals(2, p.triesWasMade.get(8L));
        // ... and the chain refuses it: its lines and states would be lost (decision 2.2.5)
        assertFailsClosed(json);
    }

    // 072 Phase 2: a V1 entry reads as a real Task with no anchor
    @Test
    public void test_readsHandWrittenV1_asV2WithNoRefAndNoAnchor() {
        String json = """
                {"version":1,"lines":[{"ctx":"1","forkTaskId":null,"tasks":[{"taskId":7,"tag":"terminal"}]},\
                {"ctx":"1,3#2","forkTaskId":7,"tasks":[{"taskId":8,"tag":null},{"taskId":9,"tag":null}]}],\
                "states":{},"triesWasMade":{},"variableStates":[]}""";
        // 076 Phase 9: V1 -> V2 by the V1 util; the chain goes on to V3 and refuses the lines
        ExecContextSegmentParamsV2 p = UTILS_V1.upgradeTo(UTILS_V1.to(json));
        assertNotNull(p);
        assertEquals(2, p.version);
        for (ExecContextSegmentParamsV2.LineV2 line : p.lines) {
            for (ExecContextSegmentParamsV2.VertexV2 v : line.tasks) {
                assertFalse(v.ref, "a V1 entry is never a reference, Task #" + v.taskId);
                assertNull(v.anchor, "a V1 entry carries no anchor, Task #" + v.taskId);
            }
        }
        assertEquals(List.of(8L, 9L), p.lines.get(1).tasks.stream().map(v -> v.taskId).toList());
        assertFailsClosed(json);
    }

    @Test
    public void test_roundTrip_keepsRefAndAnchor() {
        // 076 Phase 9: ref / anchor are what a V2 text holds; its own util keeps them
        ExecContextSegmentParamsV2 p = sampleV2();
        p.lines.get(1).tasks.get(0).ref = true;
        p.lines.get(1).tasks.get(0).anchor = "reset";
        p.lines.get(1).tasks.get(1).ref = true;

        ExecContextSegmentParamsV2 back = roundTripV2(p);
        assertNotNull(back);
        ExecContextSegmentParamsV2.VertexV2 v4 = back.lines.get(1).tasks.get(0);
        ExecContextSegmentParamsV2.VertexV2 v5 = back.lines.get(1).tasks.get(1);
        assertTrue(v4.ref);
        assertEquals("reset", v4.anchor);
        assertTrue(v5.ref);
        assertNull(v5.anchor);
        for (ExecContextSegmentParamsV2.VertexV2 v : back.lines.get(0).tasks) {
            assertFalse(v.ref, "Task #" + v.taskId);
            assertNull(v.anchor, "Task #" + v.taskId);
        }
    }

    @Test
    public void test_storedForm_writesRefAndAnchorOnlyWhenSet() {
        // 076 Phase 9: the entries are written in the graph record now - its stored form is the one that omits them
        ExecContextSegmentGraphParams p = new ExecContextSegmentGraphParams();
        ExecContextSegmentGraphParams.Line root = new ExecContextSegmentGraphParams.Line("1", null);
        root.tasks.add(new ExecContextSegmentGraphParams.Vertex(1L, null));
        root.tasks.add(new ExecContextSegmentGraphParams.Vertex(2L, null, true, "reset"));
        p.lines.add(root);

        String json = ExecContextSegmentGraphParamsUtils.BASE_UTILS.toString(p);
        // a real entry with no anchor writes neither field - only Task #2 carries them
        assertFalse(json.contains("\"ref\":false"), json);
        assertEquals(1, json.split("\"ref\"", -1).length - 1, json);
        assertEquals(1, json.split("\"anchor\"", -1).length - 1, json);
        assertTrue(json.contains("\"ref\":true"), json);
        assertTrue(json.contains("\"anchor\":\"reset\""), json);
    }

    @Test
    public void test_readsHandWrittenV2() {
        String json = """
                {"version":2,"lines":[{"ctx":"1","forkTaskId":null,"tasks":[{"taskId":7,"tag":null,"ref":true,"anchor":"reset"},\
                {"taskId":8,"tag":"terminal"}]}],"states":{"7":"OK"},"triesWasMade":{},"variableStates":[]}""";
        // 076 Phase 9: the V2 util reads it ...
        ExecContextSegmentParamsV2 p = UTILS_V2.to(json);
        assertNotNull(p);
        ExecContextSegmentParamsV2.VertexV2 v7 = p.lines.getFirst().tasks.get(0);
        ExecContextSegmentParamsV2.VertexV2 v8 = p.lines.getFirst().tasks.get(1);
        assertTrue(v7.ref);
        assertEquals("reset", v7.anchor);
        assertFalse(v8.ref);
        assertNull(v8.anchor);
        assertEquals("terminal", v8.tag);
        assertEquals(EnumsApi.TaskExecState.OK, p.states.get(7L));
        // ... and the chain refuses it
        assertFailsClosed(json);
    }

    // 076 Phase 9: V3 - the tries only

    @Test
    public void test_readsHandWrittenV3() {
        ExecContextSegmentParams p = ExecContextSegmentParamsUtils.BASE_UTILS.to("{\"version\":3,\"triesWasMade\":{\"8\":2,\"9\":1}}");
        assertNotNull(p);
        assertEquals(3, p.version);
        assertEquals(Map.of(8L, 2, 9L, 1), p.triesWasMade);
    }

    @Test
    public void test_v3_roundTrip_isTheSameText() {
        String json = ExecContextSegmentParamsUtils.BASE_UTILS.toString(sample());
        assertEquals(json, ExecContextSegmentParamsUtils.BASE_UTILS.toString(ExecContextSegmentParamsUtils.BASE_UTILS.to(json)));
    }

    @Test
    public void test_v2WithAllThreePartsEmpty_upgradesToV3WithItsTries() {
        ExecContextSegmentParams p = ExecContextSegmentParamsUtils.BASE_UTILS.to(
                "{\"version\":2,\"lines\":[],\"states\":{},\"triesWasMade\":{\"8\":2,\"9\":1},\"variableStates\":[]}");
        assertNotNull(p);
        assertEquals(3, p.version);
        assertEquals(Map.of(8L, 2, 9L, 1), p.triesWasMade);
    }

    @Test
    public void test_v1WithAllThreePartsEmpty_upgradesToV3WithItsTries() {
        ExecContextSegmentParams p = ExecContextSegmentParamsUtils.BASE_UTILS.to(
                "{\"version\":1,\"lines\":[],\"states\":{},\"triesWasMade\":{\"8\":4},\"variableStates\":[]}");
        assertNotNull(p);
        assertEquals(3, p.version);
        assertEquals(Map.of(8L, 4), p.triesWasMade);
    }

    @Test
    public void test_v2WithLines_failsClosed() {
        assertFailsClosed("""
                {"version":2,"lines":[{"ctx":"1","forkTaskId":null,"tasks":[{"taskId":7,"tag":null}]}],\
                "states":{},"triesWasMade":{"7":1},"variableStates":[]}""");
    }

    @Test
    public void test_v2WithStates_failsClosed() {
        assertFailsClosed("""
                {"version":2,"lines":[],"states":{"7":"OK"},"triesWasMade":{"7":1},"variableStates":[]}""");
    }

    @Test
    public void test_v2WithVariableStates_failsClosed() {
        assertFailsClosed("""
                {"version":2,"lines":[],"states":{},"triesWasMade":{},\
                "variableStates":[{"taskId":7,"execContextId":42,"taskContextId":"1","process":"p","functionCode":"mh.nop"}]}""");
    }
}
