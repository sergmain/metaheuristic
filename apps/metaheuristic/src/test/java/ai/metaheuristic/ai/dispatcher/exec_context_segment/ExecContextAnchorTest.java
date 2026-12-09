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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN, Phase 4: the anchor value, its text form, and resolution over a segment's
 * params.
 */
@Execution(ExecutionMode.CONCURRENT)
public class ExecContextAnchorTest {

    /** Root line 1: 10, 11(anchor reset), 12; line 1,2#3 forked from 11: 20(anchor reset), 21; line 1,2#4: 30, 31. */
    // 076 Phase 4: the entries of a segment's graph record
    private static ExecContextSegmentGraphParams params() {
        ExecContextSegmentGraphParams p = new ExecContextSegmentGraphParams();
        ExecContextSegmentGraphParams.Line root = new ExecContextSegmentGraphParams.Line("1", null);
        root.tasks.add(new ExecContextSegmentGraphParams.Vertex(10L, null));
        root.tasks.add(new ExecContextSegmentGraphParams.Vertex(11L, null, false, "reset"));
        root.tasks.add(new ExecContextSegmentGraphParams.Vertex(12L, "terminal"));
        p.lines.add(root);
        ExecContextSegmentGraphParams.Line l3 = new ExecContextSegmentGraphParams.Line("1,2#3", 11L);
        l3.tasks.add(new ExecContextSegmentGraphParams.Vertex(20L, null, true, "reset"));
        l3.tasks.add(new ExecContextSegmentGraphParams.Vertex(21L, null, true, null));
        p.lines.add(l3);
        ExecContextSegmentGraphParams.Line l4 = new ExecContextSegmentGraphParams.Line("1,2#4", 11L);
        l4.tasks.add(new ExecContextSegmentGraphParams.Vertex(30L, null));
        l4.tasks.add(new ExecContextSegmentGraphParams.Vertex(31L, null));
        p.lines.add(l4);
        return p;
    }

    @Test
    public void test_asText() {
        assertEquals("reset@1,2#3", new ExecContextAnchor("1,2#3", "reset").asText());
        assertEquals("reset@1,2#3", new ExecContextAnchor("1,2#3", "reset").toString());
    }

    @Test
    public void test_parse_roundTrips() {
        for (ExecContextAnchor a : new ExecContextAnchor[]{
                new ExecContextAnchor("1", "entry"),
                new ExecContextAnchor("1,2#3", "reset"),
                new ExecContextAnchor("1,5|7,9#2", "reset_point-2")}) {
            assertEquals(a, ExecContextAnchor.parse(a.asText()));
        }
        ExecContextAnchor a = ExecContextAnchor.parse("reset@1,2#3");
        assertEquals("reset", a.name());
        assertEquals("1,2#3", a.lineCtxId());
    }

    @Test
    public void test_parse_refusesWhatIsNotAnAnchor() {
        for (String s : new String[]{"reset", "@1,2", "reset@", "", "a@b@c"}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ExecContextAnchor.parse(s), s);
            assertTrue(e.getMessage().startsWith("01.962."), e.getMessage());
        }
    }

    @Test
    public void test_constructor_refusesBlankAndSeparator() {
        assertThrows(IllegalArgumentException.class, () -> new ExecContextAnchor("", "reset"));
        assertThrows(IllegalArgumentException.class, () -> new ExecContextAnchor("1", " "));
        assertThrows(IllegalArgumentException.class, () -> new ExecContextAnchor("1", "re@set"));
    }

    @Test
    public void test_resolveTaskId_findsTheEntryOfItsLine() {
        ExecContextSegmentGraphParams p = params();
        assertEquals(11L, ExecContextAnchorService.resolveTaskId(p, new ExecContextAnchor("1", "reset")));
        assertEquals(20L, ExecContextAnchorService.resolveTaskId(p, new ExecContextAnchor("1,2#3", "reset")),
                "a reference entry resolves to the Task id it holds");
    }

    @Test
    public void test_resolveTaskId_nullWhenNoEntryCarriesIt() {
        ExecContextSegmentGraphParams p = params();
        assertNull(ExecContextAnchorService.resolveTaskId(p, new ExecContextAnchor("1,2#4", "reset")), "the line carries no anchor");
        assertNull(ExecContextAnchorService.resolveTaskId(p, new ExecContextAnchor("1,2#3", "entry")), "another name");
        assertNull(ExecContextAnchorService.resolveTaskId(p, new ExecContextAnchor("1,2#9", "reset")), "no such line");
    }

    @Test
    public void test_anchorOf() {
        ExecContextSegmentGraphParams p = params();
        assertEquals(new ExecContextAnchor("1", "reset"), ExecContextAnchorService.anchorOf(p, 11L, "1"));
        assertEquals(new ExecContextAnchor("1,2#3", "reset"), ExecContextAnchorService.anchorOf(p, 20L, "1,2#3"));
        assertNull(ExecContextAnchorService.anchorOf(p, 21L, "1,2#3"), "the entry carries no anchor");
        assertNull(ExecContextAnchorService.anchorOf(p, 20L, "1,2#4"), "the Task is not on that line");
    }

    @Test
    public void test_cloneKeepsAnchorsAndRefs() {
        final SegmentContent source = SegmentContent.empty();
        source.graph().lines.addAll(params().lines);
        ExecContextSegmentGraphParams copy = SegmentClone.remap(source, Map.of(10L, 110L, 11L, 111L, 12L, 112L), Map.of(), 99L).graph();
        assertEquals(111L, ExecContextAnchorService.resolveTaskId(copy, new ExecContextAnchor("1", "reset")),
                "the anchor is the same value in the copy and resolves to the copy's Task");
        assertEquals(20L, ExecContextAnchorService.resolveTaskId(copy, new ExecContextAnchor("1,2#3", "reset")),
                "a reference stays a reference to its owner's Task");
        assertTrue(copy.lines.get(1).tasks.get(0).ref);
        assertFalse(copy.lines.get(0).tasks.get(1).ref);
        assertEquals(111L, copy.lines.get(1).forkTaskId);
    }
}
