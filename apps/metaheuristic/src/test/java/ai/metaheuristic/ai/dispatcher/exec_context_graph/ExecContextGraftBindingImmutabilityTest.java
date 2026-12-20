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

package ai.metaheuristic.ai.dispatcher.exec_context_graph;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCloneService;
import ai.metaheuristic.ai.dispatcher.task.TaskResetService;
import ai.metaheuristic.ai.dispatcher.long_running.LongRunningTestSupport;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 078 Phase 2, defect 8: a Variable is immutable. A graft writes its bindings at the line ctx before the line's Tasks
 * exist; a Task's output must be a Variable made for that Task, never one created before it - such a Variable is an input,
 * and an input is never written and never abandoned.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecContextGraftBindingImmutabilityTest extends PreparingSourceCode {

    @Autowired private LongRunningTestSupport support;
    @Autowired private VariableRepository variableRepository;
    @Autowired private ExecContextCloneService cloneService;
    @Autowired private TaskResetService taskResetService;

    /** The group's input {@code prev} and output {@code n} differ; the graft binds {@code prev} from {@code start = 5}. */
    private static final String RENAMED = """
            source "test-078-binding-immutable-renamed-1.0" {
                seedS := internal mh.evaluation {
                    -> start: ext=".txt"
                    meta expression = "start = 5"
                }
                seed := internal mh.evaluation {
                    -> items: ext=".txt"
                    meta expression = "items = 'x'"
                }
                group inc (<- prev) (-> n) reset-point step {
                    step := internal mh.evaluation {
                        <- prev
                        -> n: ext=".txt"
                        meta expression = "n = prev + 1"
                    }
                }
                splitter := internal mh.batch-line-splitter {
                    <- items
                    meta number-of-lines-per-task = "1",
                         variable-for-splitting = "items",
                         output-is-dynamic = "true",
                         output-variable = "lineVal",
                         is-array = "false"
                    sequential {
                        graft inc bind (start) driver run-now
                    }
                }
            }
            """;

    /** The group's input and output share the name {@code n}; the graft binds {@code n} from {@code start = 5}. */
    private static final String SHARED_NAME = """
            source "test-078-binding-immutable-shared-name-1.0" {
                seedS := internal mh.evaluation {
                    -> start: ext=".txt"
                    meta expression = "start = 5"
                }
                seed := internal mh.evaluation {
                    -> items: ext=".txt"
                    meta expression = "items = 'x'"
                }
                group inc (<- n) (-> n) reset-point step {
                    step := internal mh.evaluation {
                        <- n
                        -> n: ext=".txt"
                        meta expression = "n = n + 1"
                    }
                }
                splitter := internal mh.batch-line-splitter {
                    <- items
                    meta number-of-lines-per-task = "1",
                         variable-for-splitting = "items",
                         output-is-dynamic = "true",
                         output-variable = "lineVal",
                         is-array = "false"
                    sequential {
                        graft inc bind (start) driver run-now
                    }
                }
            }
            """;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/source_code/yaml/for-testing-exec-source-code-correct-sub-source-code.yaml", EnumsApi.SourceCodeLang.yaml, null);
    }

    /** Every variable of the ExecContext with this name: {@code name@ctx=value}, by id. */
    private String valuesNamed(Long execContextId, String name) {
        return variableRepository.findByExecContextIdAndNames(execContextId, List.of(name)).stream()
                .sorted(Comparator.comparing(v -> v.id))
                .map(v -> v.name + "@" + v.taskContextId + "=" + support.valueOf(v.id))
                .collect(Collectors.joining("\n"));
    }

    /**
     * RG: no Variable of a committed snapshot is abandoned - the ExecContext is cloned and the clone is reset. A reset of the
     * grafted step in a copy by reference makes the step real in the copy (its own Task and output records) and runs it
     * again: it reads the source's {@code prev} by reference and makes {@code n=6} in its own record; the source's records
     * are untouched.
     */
    @Test
    public void test_resetOfAGraftedStepInACopy() {
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(RENAMED, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl root = support.createAndStart(main, Map.of());
        setExecContextForTest(root);
        assertTrue(support.runTreeAtMost(root.id, 30), support.describeTree(root.id));
        final String source = support.describeTree(root.id) + "\n" + valuesNamed(root.id, "n") + "\n" + valuesNamed(root.id, "prev");
        assertTrue(source.contains("step@1,2#1=OK n=6"), source);

        final Long copyId = cloneService.cloneByReference(root.id).clonedExecContextId();
        final Long stepRef = support.task(root.id, "step", "1,2#1").id;
        taskResetService.resetTaskAndExecContext(copyId, stepRef);
        final boolean ended = support.runTreeAtMost(copyId, 30);
        final String copy = support.describeTree(copyId) + "\n" + valuesNamed(copyId, "n") + "\n" + valuesNamed(copyId, "prev");
        System.out.println("=== source ===\n" + source + "\n=== copy #" + copyId + " === ended " + ended + "\n" + copy + "\n===");
        assertTrue(ended, copy);
        assertTrue(copy.startsWith("ec0 FINISHED"), copy);
        assertTrue(copy.contains("step@1,2#1=OK n=6"), "the copy's own step ran again: " + copy);
        assertTrue(copy.endsWith("n@1,2#1=6\n"), "the copy's own n; prev stays the source's record: " + copy);
        assertEquals(source, support.describeTree(root.id) + "\n" + valuesNamed(root.id, "n") + "\n" + valuesNamed(root.id, "prev"),
                "the source is untouched");
    }

    /**
     * The step's output {@code n} would be the graft's binding {@code n} - a Variable created before the step, its input.
     * Was (Green-1): the step took the binding as its output and wrote it, the bound 5 replaced by 6. Now the step ends
     * with an error and the binding keeps its 5.
     */
    @Test
    public void test_outputOfTheBoundName() {
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(SHARED_NAME, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl root = support.createAndStart(main, Map.of());
        setExecContextForTest(root);
        final boolean ended = support.runTreeAtMost(root.id, 30);
        final String actual = support.describeTree(root.id);
        System.out.println("=== sharedName === ended " + ended + "\n" + actual + "\n=== n:\n" + valuesNamed(root.id, "n") + "\n===");
        assertTrue(ended, actual);

        final TaskImpl step = support.task(root.id, "step", "1,2#1");
        final EnumsApi.TaskExecState state = EnumsApi.TaskExecState.from(step.execState);
        assertTrue(state == EnumsApi.TaskExecState.ERROR || state == EnumsApi.TaskExecState.ERROR_WITH_RECOVERY,
                "the step ends with an error, state: " + state);
        assertEquals("n@1,2#1=5", valuesNamed(root.id, "n"), "the binding keeps the bound 5");
    }
}
