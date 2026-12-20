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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 078 Phase 1: DSL v4 {@code repeat until <condition> max <n>} on a graft - parsed into
 * {@link ExecContextParams.Graft#repeatUntil} (SpEL, as {@code when} is) and {@link ExecContextParams.Graft#repeatMax}.
 */
@Execution(ExecutionMode.CONCURRENT)
public class MhscRepeatGraftParseTest {

    private static final String COUNTER = """
            source "test-repeat-graft-1.0" {
                variables {
                    <- n
                }
                group counter (<- n) (-> n) reset-point step {
                    step := internal mh.evaluation {
                        <- n
                        -> n
                        meta expression = "n = n + 1"
                    }
                }
                wrapper := internal mh.nop {
                    sequential {
                        graft counter bind (n -> n) driver run-now repeat until n >= 3 max 10
                    }
                }
            }
            """;

    private static ExecContextParams.Graft onlyGraft(SourceCodeGraph g) {
        final List<ExecContextParams.Graft> grafts = g.processes.stream()
                .filter(p -> p.graft != null)
                .map(p -> p.graft)
                .toList();
        assertEquals(1, grafts.size(), "exactly one graft node expected");
        return grafts.getFirst();
    }

    @Test
    public void test_repeatedGraft_parsedIntoUntilAndMax() {
        final SourceCodeGraph g = SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, COUNTER);
        final ExecContextParams.Graft graft = onlyGraft(g);
        assertEquals("counter", graft.groupName);
        assertEquals(List.of("n"), graft.inputBindings);
        assertEquals(List.of("n"), graft.outputBindings);
        assertEquals("run-now", graft.driver);
        assertEquals("n >= 3", graft.repeatUntil);
        assertEquals(10, graft.repeatMax);
    }

    @Test
    public void test_untilWithStringAndNotEqual_transpiledAsWhenIs() {
        final String src = """
                source "test-repeat-graft-verdict-1.0" {
                    group round (<- round) (-> round, verdict) reset-point judge {
                        judge := internal mh.nop {
                            <- round
                            -> round, verdict
                        }
                    }
                    wrapper := internal mh.nop {
                        sequential {
                            graft round bind (round -> round, verdict) driver run-now repeat until verdict != "REPAIR" max 10
                        }
                    }
                }
                """;
        final ExecContextParams.Graft graft = onlyGraft(SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, src));
        assertEquals("verdict != \"REPAIR\"", graft.repeatUntil);
        assertEquals(10, graft.repeatMax);
    }

    @Test
    public void test_untilFalse_readsNoVariable_isAllowed() {
        final String src = COUNTER.replace("test-repeat-graft-1.0", "test-repeat-graft-false-1.0")
                .replace("repeat until n >= 3 max 10", "repeat until false max 4");
        final ExecContextParams.Graft graft = onlyGraft(SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, src));
        assertEquals("false", graft.repeatUntil);
        assertEquals(4, graft.repeatMax);
    }

    @Test
    public void test_graftWithoutRepeat_hasNoUntilAndNoMax() {
        final String src = COUNTER.replace(" repeat until n >= 3 max 10", "");
        final ExecContextParams.Graft graft = onlyGraft(SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, src));
        assertNull(graft.repeatUntil);
        assertNull(graft.repeatMax);
    }

    @Test
    public void test_maxZero_refused() {
        final String src = COUNTER.replace("max 10", "max 0");
        final SourceCodeGraphException e = assertThrows(SourceCodeGraphException.class,
                () -> SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, src));
        assertTrue(e.getMessage().contains("01.564.560"), e.getMessage());
    }

    @Test
    public void test_untilReadingNoOutputOfTheGroup_refused() {
        final String src = COUNTER.replace("repeat until n >= 3", "repeat until other >= 3");
        final SourceCodeGraphException e = assertThrows(SourceCodeGraphException.class,
                () -> SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, src));
        assertTrue(e.getMessage().contains("01.564.580"), e.getMessage());
        assertTrue(e.getMessage().contains("'other'"), e.getMessage());
    }

    @Test
    public void test_repeatedGraftOfUndeclaredGroup_refused() {
        final String src = COUNTER.replace("graft counter bind", "graft missing bind");
        final SourceCodeGraphException e = assertThrows(SourceCodeGraphException.class,
                () -> SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, src));
        assertTrue(e.getMessage().contains("01.564.570"), e.getMessage());
    }

    @Test
    public void test_repeatUntilMax_usableAsIdentifiers() {
        // the new keywords stay usable as variable names, as every keyword is
        final String src = """
                source "test-repeat-keywords-as-ids-1.0" {
                    variables {
                        <- repeat, until, max
                        -> out
                    }
                    step := internal mh.nop {
                        <- repeat, until, max
                        -> out
                        when max > 1
                    }
                }
                """;
        final SourceCodeGraph g = SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, src);
        assertEquals(List.of("repeat", "until", "max"), g.variables.inputs.stream().map(v -> v.name).toList());
        assertEquals("max > 1", g.processes.stream().filter(p -> "step".equals(p.processCode)).findFirst().orElseThrow().condition);
    }

    /** Every .mhsc of MH's test resources still parses - a source without `repeat` is untouched by DSL v4. */
    @Test
    public void test_everyMhscOfTheTestResources_parses() throws IOException {
        final List<Path> roots = List.of(Path.of("src/test/resources"), Path.of("../metaheuristic/src/test/resources"));
        final List<Path> files = new ArrayList<>();
        for (Path root : roots) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> s = Files.walk(root)) {
                s.filter(p -> p.toString().endsWith(".mhsc")).forEach(files::add);
            }
        }
        assertFalse(files.isEmpty(), "no .mhsc found under " + roots);
        final List<String> failed = new ArrayList<>();
        for (Path f : files) {
            try {
                SourceCodeGraphFactory.parse(EnumsApi.SourceCodeLang.mhsc, Files.readString(f, StandardCharsets.UTF_8));
            }
            catch (SourceCodeGraphException e) {
                // a fixture that is meant to be refused names its own error, not a syntax error at a new keyword
                if (e.getMessage().contains("564.200")) {
                    failed.add(f + ": " + e.getMessage());
                }
            }
        }
        assertEquals(List.of(), failed, "syntax errors in existing .mhsc");
    }
}
