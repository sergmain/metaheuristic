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
import ai.metaheuristic.commons.exceptions.SourceCodeGraphException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 078 Phase 3: DSL v4 {@code successors { on "<outcome>" -> "<source-code uid>" [by person] }} - a source-level
 * list of (outcome, source code uid, by person).
 */
@Execution(ExecutionMode.CONCURRENT)
public class MhscSuccessorsParseTest {

    private static final String MISSION_THREAD = """
            source "test-successors-1.0" {
                variables {
                    -> outcome
                }
                successors {
                    on "VERIFIED"   -> "nrvv-whole-line-1.0"
                    on "UNRESOLVED" -> "nrvv-requirement-repair-1.0" by person
                }
                decide := internal mh.nop {
                    -> outcome
                }
            }
            """;

    @Test
    public void test_successorsBlock_parsed() {
        final SourceCodeGraph g = SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, MISSION_THREAD);
        assertEquals(List.of(
                        new SourceCodeGraph.Successor("VERIFIED", "nrvv-whole-line-1.0", false),
                        new SourceCodeGraph.Successor("UNRESOLVED", "nrvv-requirement-repair-1.0", true)),
                g.successors);
    }

    @Test
    public void test_successorsBlock_anywhereAmongSourceElements() {
        final String src = """
                source "test-successors-last-1.0" {
                    decide := internal mh.nop {
                    }
                    successors {
                        on "DONE" -> "next-1.0"
                    }
                }
                """;
        final SourceCodeGraph g = SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, src);
        assertEquals(List.of(new SourceCodeGraph.Successor("DONE", "next-1.0", false)), g.successors);
        assertTrue(g.processes.stream().anyMatch(p -> "decide".equals(p.processCode)));
    }

    @Test
    public void test_emptyBlock_and_noBlock_giveNoSuccessor() {
        final String empty = """
                source "test-successors-empty-1.0" {
                    successors {
                    }
                    decide := internal mh.nop {
                    }
                }
                """;
        assertEquals(List.of(), SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, empty).successors);
        final String none = empty.replace("successors {\n                    }\n", "");
        assertEquals(List.of(), SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, none).successors);
    }

    @Test
    public void test_duplicateOutcome_refused() {
        final String src = MISSION_THREAD.replace("on \"UNRESOLVED\"", "on \"VERIFIED\"");
        final SourceCodeGraphException e = assertThrows(SourceCodeGraphException.class,
                () -> SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, src));
        assertTrue(e.getMessage().contains("01.564.600"), e.getMessage());
        assertTrue(e.getMessage().contains("'VERIFIED'"), e.getMessage());
    }

    @Test
    public void test_blankUid_refused() {
        final String src = MISSION_THREAD.replace("\"nrvv-whole-line-1.0\"", "\"\"");
        final SourceCodeGraphException e = assertThrows(SourceCodeGraphException.class,
                () -> SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, src));
        assertTrue(e.getMessage().contains("01.564.590"), e.getMessage());
    }

    @Test
    public void test_successorsByPerson_usableAsIdentifiers() {
        // the new keywords stay usable as variable names, as every keyword is
        final String src = """
                source "test-successors-keywords-1.0" {
                    variables {
                        <- successors, by, person
                    }
                    step := internal mh.nop {
                        <- successors, by, person
                    }
                }
                """;
        final SourceCodeGraph g = SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, src);
        assertEquals(List.of("successors", "by", "person"), g.variables.inputs.stream().map(v -> v.name).toList());
        assertEquals(List.of(), g.successors);
    }
}
