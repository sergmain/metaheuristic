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

package ai.metaheuristic.ai.dispatcher.long_running;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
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

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static ai.metaheuristic.ai.dispatcher.long_running.LongRunningTestSupport.resource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 078 Phase 0: {@code mh.exec-source-code} run end to end - a parent ExecContext's Task runs a child ExecContext as
 * a long-running one, and the child's outputs come back to the Task. Each case pins the golden text of the whole tree
 * ({@link LongRunningTestSupport#describeTree}).
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecSourceCodeRunTest extends PreparingSourceCode {

    @Autowired private LongRunningTestSupport support;
    @Autowired private TaskRepository taskRepository;

    // the factorial pair in the wrapper + gate form: each branch a gate mh.nop inside a plain wrapper mh.nop
    private static final String FACTORIAL_MAIN = "source_code/yaml/mh-factorial-main-1.9.yaml";
    private static final String FACTORIAL_RECURSION = "source_code/yaml/mh-factorial-recursion-1.18.yaml";

    /** The factorial pair's main with factorialOf = 0: the recursion stops at its first level. */
    private static final String FACTORIAL_OF_0_MAIN = """
            version: 3
            source:
              strictNaming: true
              uid: mh-factorial-main-of-0-078-1.0
              variables:
                globals:
                  - mh_int_0
                  - mh_int_1
                  - mh_int_zero
              processes:
                - code: mh.exec-source-code
                  name: mh.exec-source-code
                  function:
                    code: mh.exec-source-code
                    context: internal
                  inputs:
                    - name: mh_int_0
                    - name: mh_int_1
                    - name: mh_int_zero
                  outputs:
                    - name: resultOutput
                      ext: .txt
                  metas:
                    - source-code-uid: mh-factorial-recursion-1.18
            """;

    /**
     * 5! = 120 through six recursion levels. Each branch is a gate {@code mh.nop} inside a plain wrapper {@code mh.nop}:
     * in every level but the last the gate {@code mh.base} is SKIPPED by its own {@code when} and the recursion gate
     * {@code mh.nop} still runs - its wrapper is its live parent; in the last level {@code mh.base} runs
     * {@code mh.evaluation0} and {@code mh.nop} is SKIPPED. Every child keeps the root of the tree, and its parent is the
     * level above it.
     */
    private static final String FACTORIAL_OF_5 = """
            ec0 FINISHED root=- parent=-
              mh.exec-source-code@1=OK resultOutput=120
              mh.finish@1=OK
            ec1 FINISHED root=ec0 parent=ec0
              mh.base-wrapper@1=OK
              mh.base@1,2#0=SKIPPED
              mh.evaluation1@1,4,5|0#0=OK index=1
              mh.evaluation2@1,4,5|0#0=OK
              mh.exec-source-code@1,4,5|0#0=OK subResult=120
              mh.finish@1=OK
              mh.multiply:1.2@1,4,5|0#0=OK result=1
              mh.nop@1,4#0=OK
              mh.recursion-wrapper@1=OK
            ec2 FINISHED root=ec0 parent=ec1
              mh.base-wrapper@1=OK
              mh.base@1,2#0=SKIPPED
              mh.evaluation1@1,4,5|0#0=OK index=2
              mh.evaluation2@1,4,5|0#0=OK
              mh.exec-source-code@1,4,5|0#0=OK subResult=120
              mh.finish@1=OK
              mh.multiply:1.2@1,4,5|0#0=OK result=2
              mh.nop@1,4#0=OK
              mh.recursion-wrapper@1=OK
            ec3 FINISHED root=ec0 parent=ec2
              mh.base-wrapper@1=OK
              mh.base@1,2#0=SKIPPED
              mh.evaluation1@1,4,5|0#0=OK index=3
              mh.evaluation2@1,4,5|0#0=OK
              mh.exec-source-code@1,4,5|0#0=OK subResult=120
              mh.finish@1=OK
              mh.multiply:1.2@1,4,5|0#0=OK result=6
              mh.nop@1,4#0=OK
              mh.recursion-wrapper@1=OK
            ec4 FINISHED root=ec0 parent=ec3
              mh.base-wrapper@1=OK
              mh.base@1,2#0=SKIPPED
              mh.evaluation1@1,4,5|0#0=OK index=4
              mh.evaluation2@1,4,5|0#0=OK
              mh.exec-source-code@1,4,5|0#0=OK subResult=120
              mh.finish@1=OK
              mh.multiply:1.2@1,4,5|0#0=OK result=24
              mh.nop@1,4#0=OK
              mh.recursion-wrapper@1=OK
            ec5 FINISHED root=ec0 parent=ec4
              mh.base-wrapper@1=OK
              mh.base@1,2#0=SKIPPED
              mh.evaluation1@1,4,5|0#0=OK index=5
              mh.evaluation2@1,4,5|0#0=OK
              mh.exec-source-code@1,4,5|0#0=OK subResult=120
              mh.finish@1=OK
              mh.multiply:1.2@1,4,5|0#0=OK result=120
              mh.nop@1,4#0=OK
              mh.recursion-wrapper@1=OK
            ec6 FINISHED root=ec0 parent=ec5
              mh.base-wrapper@1=OK
              mh.base@1,2#0=OK
              mh.evaluation0@1,2,3|0#0=OK
              mh.finish@1=OK
              mh.nop@1,4#0=SKIPPED
              mh.recursion-wrapper@1=OK
            registrations=0""";

    /** 0! = 1: the first child's gate {@code mh.base} runs {@code mh.evaluation0}, the recursion gate {@code mh.nop} is SKIPPED by its own {@code when}. */
    private static final String FACTORIAL_OF_0_OBSERVED = """
            ec0 FINISHED root=- parent=-
              mh.exec-source-code@1=OK resultOutput=1
              mh.finish@1=OK
            ec1 FINISHED root=ec0 parent=ec0
              mh.base-wrapper@1=OK
              mh.base@1,2#0=OK
              mh.evaluation0@1,2,3|0#0=OK
              mh.finish@1=OK
              mh.nop@1,4#0=SKIPPED
              mh.recursion-wrapper@1=OK
            registrations=0""";

    /** A child declaring its outputs in the order opposite to the one its processes write them. */
    private static final String SWAP_CHILD = """
            source "test-078-run-swap-child-1.0" {
                variables {
                    <- in1, in2
                    -> second, first
                }
                s := internal mh.evaluation {
                    <- in1
                    -> second
                    meta expression = "second = in1"
                }
                f := internal mh.evaluation {
                    <- in2
                    -> first
                    meta expression = "first = in2"
                }
            }
            """;

    private static final String SWAP_PARENT = """
            source "test-078-run-swap-parent-1.0" {
                variables {
                    <- a, b
                }
                call := internal mh.exec-source-code {
                    <- a, b
                    -> p, q
                    meta source-code-uid = "test-078-run-swap-child-1.0"
                }
            }
            """;

    /** Inputs and outputs are copied by position: a -> in1 -> second -> p, b -> in2 -> first -> q. */
    private static final String OUTPUTS_BY_POSITION = """
            ec0 FINISHED root=- parent=-
              call@1=OK p=11 q=22
              mh.finish@1=OK
            ec1 FINISHED root=ec0 parent=ec0
              f@1=OK first=22
              mh.finish@1=OK
              s@1=OK second=11
            registrations=0""";

    /** A child echoing two of its three inputs; the third is nullable and never read. */
    private static final String INPUTS_CHILD = """
            source "test-078-run-inputs-child-1.0" {
                variables {
                    <- gIn, locIn, maybeIn?
                    -> o1, o2
                }
                e1 := internal mh.evaluation {
                    <- gIn
                    -> o1
                    meta expression = "o1 = gIn"
                }
                e2 := internal mh.evaluation {
                    <- locIn
                    -> o2
                    meta expression = "o2 = locIn"
                }
            }
            """;

    /** A parent passing a global, a local and a nullified variable. */
    private static final String INPUTS_PARENT = """
            source "test-078-run-inputs-parent-1.0" {
                variables {
                    global mh_078_g
                    <- loc, maybe?
                }
                call := internal mh.exec-source-code {
                    <- mh_078_g, loc, maybe?
                    -> r1, r2
                    meta source-code-uid = "test-078-run-inputs-child-1.0"
                }
            }
            """;

    private static final String INPUTS = """
            ec0 FINISHED root=- parent=-
              call@1=OK r1=301 r2=502
              mh.finish@1=OK
            ec1 FINISHED root=ec0 parent=ec0
              e1@1=OK o1=301
              e2@1=OK o2=502
              mh.finish@1=OK
            registrations=0""";

    /** A child that grafts a group run-now for each line of its input, then echoes its input. */
    private static final String GRAFT_CHILD = """
            source "test-078-run-graft-child-1.0" {
                variables {
                    <- in1
                    -> out1
                }
                group grp reset-point grpHead {
                    grpHead := internal mh.evaluation {
                        <- lineVal
                        -> echoed: ext=".txt"
                        meta expression = "echoed = lineVal"
                    }
                }
                splitter := internal mh.batch-line-splitter {
                    <- in1
                    meta number-of-lines-per-task = "1",
                         variable-for-splitting = "in1",
                         output-is-dynamic = "true",
                         output-variable = "lineVal",
                         is-array = "false"
                    sequential {
                        graft grp driver run-now
                    }
                }
                done := internal mh.evaluation {
                    <- in1
                    -> out1
                    meta expression = "out1 = in1"
                }
            }
            """;

    private static final String GRAFT_PARENT = """
            source "test-078-run-graft-parent-1.0" {
                variables {
                    <- x
                }
                call := internal mh.exec-source-code {
                    <- x
                    -> y
                    meta source-code-uid = "test-078-run-graft-child-1.0"
                }
            }
            """;

    /** One grafted head per line, laid by the child's own splitter; the parent gets the child's input back. */
    private static final String CHILD_GRAFTS_RUN_NOW = """
            ec0 FINISHED root=- parent=-
              call@1=OK y=HELLO
            WORLD
              mh.finish@1=OK
            ec1 FINISHED root=ec0 parent=ec0
              done@1=OK out1=HELLO
            WORLD
              grpHead@1,2#1=OK echoed=HELLO
              grpHead@1,2#2=OK echoed=WORLD
              mh.finish@1=OK
              splitter@1=OK
            registrations=0""";

    /** A child copying its input to its output. */
    private static final String COPY_CHILD = """
            source "test-078-run-copy-child-1.0" {
                variables {
                    <- in1
                    -> out1
                }
                copy := internal mh.evaluation {
                    <- in1
                    -> out1
                    meta expression = "out1 = in1"
                }
            }
            """;

    /** A parent splitting its input into lines, each line running the copy child. */
    private static final String FAN_OUT_PARENT = """
            source "test-078-run-fan-out-parent-1.0" {
                variables {
                    <- lines
                }
                splitter := internal mh.batch-line-splitter {
                    <- lines
                    meta number-of-lines-per-task = "1",
                         variable-for-splitting = "lines",
                         output-is-dynamic = "true",
                         output-variable = "lineVal",
                         is-array = "false"
                    sequential {
                        call := internal mh.exec-source-code {
                            <- lineVal
                            -> lineOut
                            meta source-code-uid = "test-078-run-copy-child-1.0"
                        }
                    }
                }
            }
            """;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        // every case brings its own SourceCodes (LongRunningTestSupport.sourceCode); the harness's is the smallest valid one
        return new SourceCodeUriAndLang("/source_code/yaml/for-testing-exec-source-code-correct-sub-source-code.yaml", EnumsApi.SourceCodeLang.yaml, null);
    }

    private ExecContextImpl runFactorial(String mainSource) {
        support.ensureFactorialInfra();
        support.ensureGlobalVariable("mh_int_zero", "0");
        support.sourceCode(resource(FACTORIAL_RECURSION), EnumsApi.SourceCodeLang.yaml);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(mainSource, EnumsApi.SourceCodeLang.yaml);
        final ExecContextImpl root = support.createAndStart(main, Map.of());
        setExecContextForTest(root);
        support.runTree(root.id, 300);
        return root;
    }

    @Test
    public void test_factorialOf5() {
        final ExecContextImpl root = runFactorial(resource(FACTORIAL_MAIN));
        final String actual = support.describeTree(root.id);
        System.out.println("=== factorialOf5 ===\n" + actual + "\n===");
        assertEquals(FACTORIAL_OF_5, actual, "the factorial pair with factorialOf = 5");
        // a three-level (here six-level) recursion keeps one root id - the stored column, not only the params' graph
        for (Long ecId : support.treeOf(root.id).subList(1, 7)) {
            assertEquals(root.id, support.rootExecContextIdOf(ecId), "ExecContext #" + ecId + " must keep the root of the tree");
        }
    }

    /** The {@code for-testing-exec-source-code-correct} pair's child never writes its output, so the copy is shown inline. */
    @Test
    public void test_outputsByPosition() {
        support.sourceCode(SWAP_CHILD, EnumsApi.SourceCodeLang.mhsc);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(SWAP_PARENT, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl root = support.createAndStart(main, Map.of(
                "a", new ExecContextData.VariableValue("11"), "b", new ExecContextData.VariableValue("22")));
        setExecContextForTest(root);
        support.runTree(root.id, 100);
        final String actual = support.describeTree(root.id);
        System.out.println("=== outputsByPosition ===\n" + actual + "\n===");
        assertEquals(OUTPUTS_BY_POSITION, actual, "outputs come back by position");
    }

    @Test
    public void test_inputsGlobalLocalNullified() {
        support.ensureGlobalVariable("mh_078_g", "301");
        support.sourceCode(INPUTS_CHILD, EnumsApi.SourceCodeLang.mhsc);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(INPUTS_PARENT, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl root = support.createAndStart(main, Map.of(
                "loc", new ExecContextData.VariableValue("502"), "maybe", new ExecContextData.VariableValue(null)));
        setExecContextForTest(root);
        support.runTree(root.id, 100);
        final String actual = support.describeTree(root.id);
        final Long childId = support.treeOf(root.id).get(1);
        final String childInputs = support.inputsOf(childId);
        System.out.println("=== inputs ===\n" + actual + "\n=== child inputs: " + childInputs + "\n===");
        assertEquals(INPUTS, actual, "a global, a local and a nullified input");
        assertEquals("gIn=301 locIn=502 maybeIn=<null>", childInputs, "the child's own inputs");
    }

    @Test
    public void test_childGraftsRunNow() {
        support.sourceCode(GRAFT_CHILD, EnumsApi.SourceCodeLang.mhsc);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(GRAFT_PARENT, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl root = support.createAndStart(main, Map.of("x", new ExecContextData.VariableValue("HELLO\nWORLD")));
        setExecContextForTest(root);
        support.runTree(root.id, 100);
        final String actual = support.describeTree(root.id);
        System.out.println("=== childGraftsRunNow ===\n" + actual + "\n===");
        assertEquals(CHILD_GRAFTS_RUN_NOW, actual, "a child grafting a group run-now");
        final Long childId = support.treeOf(root.id).get(1);
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(root.id), actual);
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(childId), actual);
        final List<String> echoed = taskRepository.findByExecContextIdReadOnly(childId).stream()
                .filter(t -> "grpHead".equals(t.getTaskParamsYaml().task.processCode))
                .map(t -> support.outputOf(t, "echoed"))
                .sorted()
                .toList();
        assertEquals(List.of("HELLO", "WORLD"), echoed, "one grafted head per line, each echoing its line");
        assertEquals("HELLO\nWORLD", support.outputOf(support.task(root.id, "call", "1"), "y"), actual);
        assertEquals(0, support.registrationsOf(root.id).size(), actual);
    }

    @Test
    public void test_fanOutOf20() {
        support.sourceCode(COPY_CHILD, EnumsApi.SourceCodeLang.mhsc);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(FAN_OUT_PARENT, EnumsApi.SourceCodeLang.mhsc);
        final String lines = IntStream.rangeClosed(1, 20).mapToObj(Integer::toString).collect(Collectors.joining("\n"));
        final ExecContextImpl root = support.createAndStart(main, Map.of("lines", new ExecContextData.VariableValue(lines)));
        setExecContextForTest(root);
        support.runTree(root.id, 300);
        final String actual = support.describeTree(root.id);
        System.out.println("=== fanOutOf20 ===\n" + actual + "\n===");
        final List<Long> tree = support.treeOf(root.id);
        assertEquals(21, tree.size(), "one child per line");
        assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(root.id), actual);
        for (Long childId : tree.subList(1, 21)) {
            assertEquals(EnumsApi.ExecContextState.FINISHED, support.state(childId), actual);
            assertEquals(root.id, support.rootExecContextIdOf(childId), "ExecContext #" + childId + " must keep the root");
        }
        final List<TaskImpl> calls = taskRepository.findByExecContextIdReadOnly(root.id).stream()
                .filter(t -> "call".equals(t.getTaskParamsYaml().task.processCode))
                .toList();
        assertEquals(20, calls.size(), actual);
        final List<String> outs = calls.stream()
                .peek(t -> assertEquals(EnumsApi.TaskExecState.OK, EnumsApi.TaskExecState.from(t.execState), actual))
                .map(t -> support.outputOf(t, "lineOut"))
                .sorted(java.util.Comparator.comparingInt(Integer::parseInt))
                .toList();
        assertEquals(IntStream.rangeClosed(1, 20).mapToObj(Integer::toString).toList(), outs, "each line came back from its child");
        assertEquals(0, support.registrationsOf(root.id).size(), actual);
    }

    @Test
    public void test_factorialOf0() {
        final ExecContextImpl root = runFactorial(FACTORIAL_OF_0_MAIN);
        final String actual = support.describeTree(root.id);
        System.out.println("=== factorialOf0 ===\n" + actual + "\n===");
        assertEquals(FACTORIAL_OF_0_OBSERVED, actual, "the factorial pair with factorialOf = 0");
    }
}
