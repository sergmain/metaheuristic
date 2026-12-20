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
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskResetService;
import ai.metaheuristic.ai.dispatcher.task.TaskResetStepwiseService;
import ai.metaheuristic.ai.dispatcher.long_running.LongRunningTestSupport;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.api.EnumsApi;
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
 * DSL v4 (plan 078 Phase 2): a graft with {@code repeat until <condition> max <n>} grafts its group again, round by
 * round, while the condition over the last round's outputs is false and fewer than n rounds ran.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecContextGraftRepeatTest extends PreparingSourceCode {

    @Autowired private LongRunningTestSupport support;
    @Autowired private VariableRepository variableRepository;
    @Autowired private TaskRepository taskRepository;
    @Autowired private TaskResetService taskResetService;
    @Autowired private TaskResetStepwiseService taskResetStepwiseService;

    private static final String GATE = "mh.graft.inc.5:repeat";

    /** Three rounds of the counter, each at its own line ctx and ending with its gate; then mh.finish. */
    private static final String UNTIL_3 = """
            ec0 FINISHED root=- parent=-
              mh.finish@1=OK
              mh.graft.inc.5:repeat@1,2#1=OK
              mh.graft.inc.5:repeat@1,2#2=OK
              mh.graft.inc.5:repeat@1,2#3=OK
              seed@1=OK items=x
              seedN@1=OK n=0
              splitter@1=OK
              step@1,2#1=OK n=1
              step@1,2#2=OK n=2
              step@1,2#3=OK n=3
            registrations=0""";

    private static final String MAX_4 = """
            ec0 FINISHED root=- parent=-
              mh.finish@1=OK
              mh.graft.inc.5:repeat@1,2#1=OK
              mh.graft.inc.5:repeat@1,2#2=OK
              mh.graft.inc.5:repeat@1,2#3=OK
              mh.graft.inc.5:repeat@1,2#4=OK
              seed@1=OK items=x
              seedN@1=OK n=0
              splitter@1=OK
              step@1,2#1=OK n=1
              step@1,2#2=OK n=2
              step@1,2#3=OK n=3
              step@1,2#4=OK n=4
            registrations=0""";

    /** Round 2's step divides by zero: its gate never runs, no round 3; the Tasks after the graft still run. */
    private static final String DEAD_ROUND = """
            ec0 FINISHED root=- parent=-
              mh.finish@1=OK
              mh.graft.inc.5:repeat@1,2#1=OK
              mh.graft.inc.5:repeat@1,2#2=SKIPPED
              seed@1=OK items=x
              seedN@1=OK n=0
              splitter@1=OK
              step@1,2#1=OK n=1
              step@1,2#2=ERROR n=<none>
            registrations=0""";

    /** mh.finish, the join of every round line, completed after every gate - it waited for the last round. */
    private void assertJoinAfterEveryRound(Long execContextId) {
        final List<TaskImpl> tasks = taskRepository.findByExecContextIdReadOnly(execContextId);
        final TaskImpl finish = tasks.stream().filter(t -> "mh.finish".equals(t.getTaskParamsYaml().task.processCode)).findFirst().orElseThrow();
        for (TaskImpl t : tasks) {
            if (GATE.equals(t.getTaskParamsYaml().task.processCode) && t.completedOn != null) {
                assertTrue(finish.completedOn >= t.completedOn, "mh.finish completed at " + finish.completedOn
                        + ", before gate Task #" + t.id + " at " + t.completedOn);
            }
        }
    }

    /** Every variable of the ExecContext with this name: {@code name@ctx=value}, by id. */
    private String valuesNamed(Long execContextId, String name) {
        return variableRepository.findByExecContextIdAndNames(execContextId, List.of(name)).stream()
                .sorted(Comparator.comparing(v -> v.id))
                .map(v -> v.name + "@" + v.taskContextId + "=" + support.valueOf(v.id))
                .collect(Collectors.joining("\n"));
    }

    /** Every variable of the ExecContext with this name: {@code name@ctx #id=value}, by id. */
    private String variablesNamed(Long execContextId, String name) {
        return variableRepository.findByExecContextIdAndNames(execContextId, List.of(name)).stream()
                .sorted(Comparator.comparing(v -> v.id))
                .map(v -> v.name + "@" + v.taskContextId + " #" + v.id + "=" + support.valueOf(v.id))
                .collect(Collectors.joining("\n"));
    }

    /** A counter group whose input and output share the name {@code n}, grafted once - no repeat. */
    private static final String CARRIED_NAME_ONCE = """
            source "test-078-repeat-carried-once-1.0" {
                seedN := internal mh.evaluation {
                    -> n: ext=".txt"
                    meta expression = "n = 0"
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
                        graft inc bind (n) driver run-now
                    }
                }
            }
            """;

    /** A counter grafted once, its input {@code prev} bound from {@code start = 5}. */
    private static final String CARRIED_NAME_BOUND = """
            source "test-078-repeat-bound-start-1.0" {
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

    /**
     * The counter grafted round by round, its rounds under a one-line splitter; {@code %s} is the repeat. A Variable is
     * immutable: the round's input {@code prev} and its output {@code n} differ, {@code carry (n -> prev)} binds round n's
     * {@code n} to round n + 1's {@code prev}; round 1's {@code prev} is bound from the enclosing {@code n}.
     */
    private static final String COUNTER = """
            source "test-078-repeat-counter-%s-1.0" {
                seedN := internal mh.evaluation {
                    -> n: ext=".txt"
                    meta expression = "n = 0"
                }
                seed := internal mh.evaluation {
                    -> items: ext=".txt"
                    meta expression = "items = 'x'"
                }
                group inc (<- prev) (-> n) reset-point step {
                    step := internal mh.evaluation {
                        <- prev
                        -> n: ext=".txt"
                        meta expression = "%s"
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
                        graft inc bind (n) driver run-now %s
                    }
                }
            }
            """;

    private ExecContextImpl runCounter(String name, String repeat) {
        return runCounter(name, repeat, "n = prev + 1");
    }

    private ExecContextImpl runCounter(String name, String repeat, String step) {
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(
                COUNTER.formatted(name, step, repeat), EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl root = support.createAndStart(main, Map.of());
        setExecContextForTest(root);
        final boolean ended = support.runTreeAtMost(root.id, 60);
        System.out.println("=== " + name + " === ended " + ended + "\n" + support.describeTree(root.id) + "\n=== n:\n" + variablesNamed(root.id, "n") + "\n===");
        assertTrue(ended, support.describeTree(root.id));
        return root;
    }

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/source_code/yaml/for-testing-exec-source-code-correct-sub-source-code.yaml", EnumsApi.SourceCodeLang.yaml, null);
    }

    /**
     * A group input and output of one name, grafted once: the graft's binding is a Variable created before the step, so the
     * step's output can't be it (171.865) - the step ends with an error and the binding keeps its value. Was (experiment
     * E1): the step took the binding as its output and wrote it.
     */
    @Test
    public void test_inputAndOutputOfOneName() {
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(CARRIED_NAME_ONCE, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl root = support.createAndStart(main, Map.of());
        setExecContextForTest(root);
        final boolean ended = support.runTreeAtMost(root.id, 30);
        final String actual = support.describeTree(root.id);
        System.out.println("=== E1 carriedNameOnce === ended " + ended + "\n" + actual + "\n=== n:\n" + variablesNamed(root.id, "n") + "\n===");
        assertTrue(ended, actual);
        assertTrue(actual.contains("step@1,2#1=ERROR"), actual);
        assertEquals("n@1=0\nn@1,2#1=0", valuesNamed(root.id, "n"), "the binding keeps the bound 0");
    }

    /** {@code until n >= 3 max 10}: three rounds, each at its own ctx, and only then the Tasks after the graft. */
    @Test
    public void test_untilThreeRounds() {
        final ExecContextImpl root = runCounter("until3", "repeat until n >= 3 max 10 carry (n -> prev)");
        assertEquals(UNTIL_3, support.describeTree(root.id));
        assertJoinAfterEveryRound(root.id);
    }

    /** {@code until false max 4}: four rounds. */
    @Test
    public void test_untilFalseMaxFour() {
        final ExecContextImpl root = runCounter("max4", "repeat until false max 4 carry (n -> prev)");
        assertEquals(MAX_4, support.describeTree(root.id));
        assertJoinAfterEveryRound(root.id);
    }

    /** A round ending dead ends the repeat as a graft ends: its gate never runs, the Tasks after the graft run. */
    @Test
    public void test_deadRoundEndsTheRepeat() {
        final ExecContextImpl root = runCounter("dead", "repeat until n >= 3 max 10 carry (n -> prev)", "n = prev + 1 + 0 / (1 - prev)");
        assertEquals(DEAD_ROUND, support.describeTree(root.id));
    }

    /**
     * Decision 7: a reset reaching a round that has a later round is refused - by both reset services - and nothing is
     * reset: a Task of round 1, the gate of round 2, the repeat's target, a Task above the repeat.
     */
    @Test
    public void test_resetReachingAnEarlierRoundIsRefused() {
        final ExecContextImpl root = runCounter("refused", "repeat until n >= 3 max 10 carry (n -> prev)");
        final List<Long> refused = List.of(
                support.task(root.id, "step", "1,2#1").id,
                support.task(root.id, GATE, "1,2#2").id,
                support.task(root.id, "splitter", "1").id,
                support.task(root.id, "seedN", "1").id);
        for (Long taskId : refused) {
            final IllegalStateException stepwise = assertThrows(IllegalStateException.class,
                    () -> taskResetStepwiseService.resetTaskAndExecContext(root.id, taskId));
            assertTrue(stepwise.getMessage().contains("01.836.300"), stepwise.getMessage());
            final IllegalStateException plain = assertThrows(IllegalStateException.class,
                    () -> taskResetService.resetTaskAndExecContext(root.id, taskId));
            assertTrue(plain.getMessage().contains("01.836.300"), plain.getMessage());
        }
        assertEquals(UNTIL_3, support.describeTree(root.id), "nothing was reset");
    }

    /** A reset of the last round's gate is allowed: the gate evaluates {@code until} again and the repeat ends again. */
    @Test
    public void test_resetOfTheLastRoundsGate() {
        final ExecContextImpl root = runCounter("lastGate", "repeat until n >= 3 max 10 carry (n -> prev)");
        taskResetStepwiseService.resetTaskAndExecContext(root.id, support.task(root.id, GATE, "1,2#3").id);
        final boolean ended = support.runTreeAtMost(root.id, 60);
        final String actual = support.describeTree(root.id);
        System.out.println("=== lastGate === ended " + ended + "\n" + actual + "\n===");
        assertTrue(ended, actual);
        assertEquals(UNTIL_3, actual);
        assertJoinAfterEveryRound(root.id);
    }

    /**
     * A reset of the last round's step: it abandons its own output {@code n}; its input {@code prev}, round 2's {@code n}
     * carried, is untouched - the step makes n=3 again and the gate ends the repeat again.
     */
    @Test
    public void test_resetOfTheLastRoundsStep() {
        final ExecContextImpl root = runCounter("lastStep", "repeat until n >= 3 max 10 carry (n -> prev)");
        taskResetStepwiseService.resetTaskAndExecContext(root.id, support.task(root.id, "step", "1,2#3").id);
        final boolean ended = support.runTreeAtMost(root.id, 60);
        final String actual = support.describeTree(root.id);
        System.out.println("=== lastStep === ended " + ended + "\n" + actual + "\n=== n:\n" + valuesNamed(root.id, "n") + "\n===");
        assertTrue(ended, actual);
        assertEquals(UNTIL_3, actual);
        assertEquals("n@1=0\nn@1,2#1=1\nn@1,2#2=2\nn@1,2#3=3", valuesNamed(root.id, "n"));
        assertJoinAfterEveryRound(root.id);
    }

    /** The plain reset service: the last round's step runs again from its untouched input. */
    @Test
    public void test_plainResetOfTheLastRoundsStep() {
        final ExecContextImpl root = runCounter("lastStepPlain", "repeat until n >= 3 max 10 carry (n -> prev)");
        taskResetService.resetTaskAndExecContext(root.id, support.task(root.id, "step", "1,2#3").id);
        final boolean ended = support.runTreeAtMost(root.id, 60);
        final String actual = support.describeTree(root.id);
        System.out.println("=== lastStepPlain === ended " + ended + "\n" + actual + "\n=== n:\n" + valuesNamed(root.id, "n") + "\n===");
        assertTrue(ended, actual);
        assertEquals(UNTIL_3, actual);
        assertEquals("n@1=0\nn@1,2#1=1\nn@1,2#2=2\nn@1,2#3=3", valuesNamed(root.id, "n"));
    }

    /** A step reset twice runs from its untouched input both times. */
    @Test
    public void test_resetTwice() {
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(CARRIED_NAME_BOUND, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl root = support.createAndStart(main, Map.of());
        setExecContextForTest(root);
        assertTrue(support.runTreeAtMost(root.id, 30));
        for (int i = 0; i < 2; i++) {
            taskResetStepwiseService.resetTaskAndExecContext(root.id, support.task(root.id, "step", "1,2#1").id);
            assertTrue(support.runTreeAtMost(root.id, 30), support.describeTree(root.id));
            assertEquals(RESET_STEP, support.describeTree(root.id), "reset #" + (i + 1));
        }
        assertEquals("n@1,2#1=6", valuesNamed(root.id, "n"));
        assertEquals("prev@1,2#1=5", valuesNamed(root.id, "prev"), "the binding is untouched");
    }

    /**
     * A grafted step reset and run again: the reset abandons the step's own output {@code n}; its input {@code prev}, the
     * graft's binding, was created before it and is untouched.
     */
    private static final String RESET_STEP = """
            ec0 FINISHED root=- parent=-
              mh.finish@1=OK
              seed@1=OK items=x
              seedS@1=OK start=5
              splitter@1=OK
              step@1,2#1=OK n=6
            registrations=0""";

    /** A grafted step reset and run again. */
    @Test
    public void test_resetOfAGraftedStep() {
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(CARRIED_NAME_BOUND, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl root = support.createAndStart(main, Map.of());
        setExecContextForTest(root);
        assertTrue(support.runTreeAtMost(root.id, 30));
        assertTrue(support.describeTree(root.id).contains("step@1,2#1=OK n=6"), support.describeTree(root.id));

        taskResetStepwiseService.resetTaskAndExecContext(root.id, support.task(root.id, "step", "1,2#1").id);
        final boolean ended = support.runTreeAtMost(root.id, 30);
        final String actual = support.describeTree(root.id);
        System.out.println("=== resetStep === ended " + ended + "\n" + actual + "\n=== n:\n" + valuesNamed(root.id, "n") + "\n===");
        assertTrue(ended, actual);
        assertEquals(RESET_STEP, actual, "the step reset and run again");
        assertEquals("prev@1,2#1=5", valuesNamed(root.id, "prev"), "the binding is untouched");
    }

    /** A value bound from another name reaches the group input. */
    @Test
    public void test_boundValueReachesTheGroupInput() {
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(CARRIED_NAME_BOUND, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl root = support.createAndStart(main, Map.of());
        setExecContextForTest(root);
        final boolean ended = support.runTreeAtMost(root.id, 30);
        final String actual = support.describeTree(root.id);
        System.out.println("=== E1b carriedNameBound === ended " + ended + "\n" + actual + "\n=== n:\n" + variablesNamed(root.id, "n") + "\n===");
        assertTrue(ended, actual);
        assertTrue(actual.contains("step@1,2#1=OK n=6"), actual);
    }
}
