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

package ai.metaheuristic.commons.graph.source_code_graph;

import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.SourceCodeGraph;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.exceptions.SourceCodeGraphException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DSL v3 (072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN, Phase 3): the process attribute {@code anchor ID}.
 */
@Execution(ExecutionMode.CONCURRENT)
public class SourceCodeGraphLanguageMhscAnchorTest {

    private static SourceCodeGraph parse(String mhsc) {
        return SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, mhsc);
    }

    private static ExecContextParams.Process process(SourceCodeGraph scg, String code) {
        return scg.processes.stream().filter(p -> code.equals(p.processCode)).findFirst()
                .orElseThrow(() -> new AssertionError("no process " + code));
    }

    @Test
    public void test_blockForm_compilesToProcessAnchor() {
        SourceCodeGraph scg = parse("""
                source "anchor-block-1.0" {
                    x := internal mh.nop { anchor entry }
                    y := internal mh.nop { }
                }
                """);
        assertEquals("entry", process(scg, "x").anchor);
        assertNull(process(scg, "y").anchor, "a process without 'anchor' carries none");
    }

    @Test
    public void test_oneLinerForm_parses() {
        // the anchor mark ends the function's idRef; the one-liner's attributes themselves are not read by the visitor
        // today (processElement() is never null), which is outside this plan
        SourceCodeGraph scg = parse("""
                source "anchor-inline-1.0" {
                    x := internal mh.nop anchor reset
                }
                """);
        assertEquals("mh.nop", process(scg, "x").function.code, "the anchor mark is not a part of the function's code");
    }

    @Test
    public void test_anchorWithOtherAttributes() {
        SourceCodeGraph scg = parse("""
                source "anchor-attrs-1.0" {
                    x := some-func {
                        tag terminal
                        anchor reset
                        tries 2
                        <- in1
                        -> out1
                    }
                }
                """);
        ExecContextParams.Process x = process(scg, "x");
        assertEquals("reset", x.anchor);
        assertEquals("terminal", x.tag);
        assertEquals(2, x.triesAfterError);
        assertEquals("in1", x.inputs.getFirst().name);
        assertEquals("out1", x.outputs.getFirst().name);
    }

    @Test
    public void test_anchorAfterAVariableList_endsTheVariable() {
        SourceCodeGraph scg = parse("""
                source "anchor-after-vars-1.0" {
                    x := some-func {
                        <- in1
                        -> out1
                        anchor reset
                    }
                }
                """);
        ExecContextParams.Process x = process(scg, "x");
        assertEquals("reset", x.anchor);
        assertEquals(1, x.outputs.size());
        assertEquals("out1", x.outputs.getFirst().name, "the anchor mark is not a part of the output's name");
    }

    @Test
    public void test_anchorAsVariableName_stillParses() {
        SourceCodeGraph scg = parse("""
                source "anchor-ident-1.0" {
                    p1 := some-func {
                        <- anchor
                        -> out1
                    }
                }
                """);
        ExecContextParams.Process p1 = process(scg, "p1");
        assertEquals("anchor", p1.inputs.getFirst().name);
        assertNull(p1.anchor);
    }

    @Test
    public void test_duplicateAnchorOnOneLine_isRefused() {
        SourceCodeGraphException e = assertThrows(SourceCodeGraphException.class, () -> parse("""
                source "anchor-dup-1.0" {
                    a := internal mh.nop { anchor reset }
                    b := internal mh.nop { anchor reset }
                }
                """));
        assertTrue(e.getMessage().contains("01.564.540"), e.getMessage());
    }

    @Test
    public void test_duplicateAnchorInOneSequentialBlock_isRefused() {
        SourceCodeGraphException e = assertThrows(SourceCodeGraphException.class, () -> parse("""
                source "anchor-dup-seq-1.0" {
                    s := internal mh.nop {
                        sequential {
                            a := internal mh.nop { anchor reset }
                            b := internal mh.nop { anchor reset }
                        }
                    }
                }
                """));
        assertTrue(e.getMessage().contains("01.564.540"), e.getMessage());
    }

    @Test
    public void test_sameAnchorOnDifferentLines_isAccepted() {
        SourceCodeGraph scg = parse("""
                source "anchor-lines-1.0" {
                    top := internal mh.nop { anchor reset }
                    s := internal mh.nop {
                        parallel {
                            a := internal mh.nop { anchor reset }
                            b := internal mh.nop { anchor reset }
                        }
                    }
                }
                """);
        assertEquals("reset", process(scg, "top").anchor);
        assertEquals("reset", process(scg, "a").anchor);
        assertEquals("reset", process(scg, "b").anchor);
        assertNotEquals(process(scg, "a").internalContextId, process(scg, "b").internalContextId);
    }

    @Test
    public void test_groupResetPoint_marksNoAnchor() {
        SourceCodeGraph scg = parse("""
                source "anchor-group-none-1.0" {
                    group g (<- inA) (-> outB) reset-point head {
                        head := internal mh.nop { }
                        tail := internal mh.nop { }
                    }
                    start := internal mh.nop { }
                }
                """);
        assertEquals(1, scg.groups.size());
        ExecContextParams.Group g = scg.groups.getFirst();
        assertEquals("head", g.resetPointProcessCode);
        for (ExecContextParams.Process p : g.body) {
            assertNull(p.anchor, "a group's reset-point implies no anchor, process " + p.processCode);
        }
    }

    @Test
    public void test_groupBodyProcess_carriesItsExplicitAnchor() {
        SourceCodeGraph scg = parse("""
                source "anchor-group-explicit-1.0" {
                    group g (<- inA) (-> outB) reset-point head {
                        head := internal mh.nop { anchor reset }
                        tail := internal mh.nop { }
                    }
                    start := internal mh.nop { }
                }
                """);
        ExecContextParams.Group g = scg.groups.getFirst();
        ExecContextParams.Process head = g.body.stream().filter(p -> "head".equals(p.processCode)).findFirst().orElseThrow();
        ExecContextParams.Process tail = g.body.stream().filter(p -> "tail".equals(p.processCode)).findFirst().orElseThrow();
        assertEquals("reset", head.anchor);
        assertNull(tail.anchor);
    }

    @Test
    public void test_duplicateAnchorInGroupBody_isRefused() {
        SourceCodeGraphException e = assertThrows(SourceCodeGraphException.class, () -> parse("""
                source "anchor-group-dup-1.0" {
                    group g (<- inA) (-> outB) reset-point head {
                        head := internal mh.nop { anchor reset }
                        tail := internal mh.nop { anchor reset }
                    }
                    start := internal mh.nop { }
                }
                """));
        assertTrue(e.getMessage().contains("01.564.540"), e.getMessage());
    }
}
