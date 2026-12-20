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
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTxService;
import ai.metaheuristic.ai.dispatcher.repositories.SourceCodeRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeTxService;
import ai.metaheuristic.ai.preparing.MhInternalTaskPipelineRunner;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.OperationStatusRest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.awaitility.Awaitility.await;

import static ai.metaheuristic.ai.dispatcher.long_running.LongRunningTestSupport.resource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 078 Phase 0: how a long-running child ExecContext ends - failures, a deleted child, a lost finish event, a
 * restart, a parent stopped or deleted while its child runs.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class LongRunningLifecycleTest extends PreparingSourceCode {

    @Autowired private LongRunningTestSupport support;
    @Autowired private MhInternalTaskPipelineRunner pipelineRunner;
    @Autowired private LongRunningTopLevelService longRunningTopLevelService;
    @Autowired private ExecContextTxService execContextTxService;
    @Autowired private TaskRepository taskRepository;
    @Autowired private SourceCodeTxService sourceCodeTxService;
    @Autowired private SourceCodeRepository sourceCodeRepository;

    /** The pair whose child declares var-output-1 and never writes it - its only process is mh.nop. */
    private static final String CORRECT_PAIR_MAIN = "source_code/yaml/for-testing-exec-source-code-correct.yaml";
    private static final String CORRECT_PAIR_CHILD = "source_code/yaml/for-testing-exec-source-code-correct-sub-source-code.yaml";

    /**
     * Defect 5 (decision 2.2.6): a child that didn't set every output it declares ends ERROR at its own mh.finish, and the
     * parent's Task ends ERROR on 035.020 - the parent no longer finds the gap itself when it copies the output.
     */
    private static final String MISSING_OUTPUT = """
            ec0 FINISHED root=- parent=-
              mh.exec-source-code@1=ERROR var-output-1=<none>
              mh.finish@1=OK
            ec1 ERROR root=ec0 parent=ec0
              mh.finish@1=OK
              mh.nop@1=OK
            registrations=0""";

    /** A child that copies its one input to its one output. */
    private static final String COPY_CHILD = """
            source "test-078-lr-copy-child-1.0" {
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

    /** A second child of the same shape - the test deletes it after the parent was created. */
    private static final String COPY_CHILD_B = """
            source "test-078-lr-copy-child-b-1.0" {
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

    /**
     * A parent calling two children, one after the other. In yaml: only the yaml validation checks that the SourceCode of
     * an mh.exec-source-code exists (178.260) - the mhsc one doesn't.
     */
    private static final String TWO_CALLS_PARENT = """
            version: 3
            source:
              uid: test-078-lr-two-calls-parent-yaml-1.0
              variables:
                inputs:
                  - name: x
              processes:
                - code: call
                  name: call
                  function:
                    code: mh.exec-source-code
                    context: internal
                  inputs:
                    - name: x
                  outputs:
                    - name: y
                  metas:
                    - source-code-uid: test-078-lr-copy-child-1.0
                - code: call2
                  name: call2
                  function:
                    code: mh.exec-source-code
                    context: internal
                  inputs:
                    - name: y
                  outputs:
                    - name: w
                  metas:
                    - source-code-uid: test-078-lr-copy-child-b-1.0
            """;

    /**
     * Defect 3: the second child's SourceCode is gone, so the PARENT's SourceCode no longer validates. The first child's
     * Tasks are produced from the child's own SourceCode - it runs - and only the second call fails, on 508.040. Was: the
     * parent's SourceCode was validated for the first child, which got no Task, was started anyway, and the parent's Task
     * waited for it for ever.
     */
    private static final String PARENT_INCONSISTENT = """
            ec0 FINISHED root=- parent=-
              call2@1=ERROR w=<none>
              call@1=OK y=7
              mh.finish@1=OK
            ec1 FINISHED root=ec0 parent=ec0
              copy@1=OK out1=7
              mh.finish@1=OK
            registrations=0""";

    /** A parent passing an `array` input - mh.exec-source-code can't copy it (508.075), after it created the child. */
    private static final String ARRAY_INPUT_PARENT = """
            source "test-078-lr-array-parent-1.0" {
                variables {
                    <- x
                }
                call := internal mh.exec-source-code {
                    <- x: array
                    -> y
                    meta source-code-uid = "test-078-lr-copy-child-1.0"
                }
            }
            """;

    /**
     * Defect 4: the input fails to copy after the child was created - the parent's Task ends ERROR (508.075, kept), and the
     * child, which got no Task, ends ERROR instead of staying behind.
     */
    private static final String ARRAY_INPUT = """
            ec0 FINISHED root=- parent=-
              call@1=ERROR y=<none>
              mh.finish@1=OK
            ec1 ERROR root=ec0 parent=ec0
            registrations=0""";

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/" + CORRECT_PAIR_CHILD, EnumsApi.SourceCodeLang.yaml, null);
    }

    /** The root of the correct pair, created and started - nothing run yet. */
    private ExecContextImpl startCorrectPair() {
        support.sourceCode(resource(CORRECT_PAIR_CHILD), EnumsApi.SourceCodeLang.yaml);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(resource(CORRECT_PAIR_MAIN), EnumsApi.SourceCodeLang.yaml);
        final ExecContextImpl root = support.createAndStart(main, Map.of("var-input-1", new ExecContextData.VariableValue("in-1")));
        setExecContextForTest(root);
        return root;
    }

    private static String console(TaskImpl task) {
        return Objects.requireNonNullElse(task.functionExecResults, "");
    }

    /** Defect 5: a child ends FINISHED without its declared outputs; the parent sees the gap only as 992.120. */
    @Test
    public void test_childMissingDeclaredOutput() {
        final ExecContextImpl root = startCorrectPair();
        support.runTree(root.id, 100);
        final String actual = support.describeTree(root.id);
        System.out.println("=== missingOutput ===\n" + actual + "\n===");
        final TaskImpl task = support.task(root.id, "mh.exec-source-code", "1");
        System.out.println("=== missingOutput console ===\n" + console(task) + "\n===");
        assertEquals(MISSING_OUTPUT, actual, "the correct pair: the child never writes var-output-1");
        assertTrue(console(task).contains("035.020"), console(task));
    }

    /** Defect 4: an `array` input fails after the child exists. */
    @Test
    public void test_arrayInput() {
        support.sourceCode(COPY_CHILD, EnumsApi.SourceCodeLang.mhsc);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(ARRAY_INPUT_PARENT, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl root = support.createAndStart(main, Map.of("x", new ExecContextData.VariableValue("7")));
        setExecContextForTest(root);
        support.runTree(root.id, 100);
        final String actual = support.describeTree(root.id);
        final TaskImpl task = support.task(root.id, "call", "1");
        System.out.println("=== arrayInput ===\n" + actual + "\n=== console\n" + console(task) + "\n===");
        assertEquals(ARRAY_INPUT, actual, "an array input of mh.exec-source-code");
        assertTrue(console(task).contains("508.075"), console(task));
    }

    /** Defect 3: the parent's SourceCode no longer validates when its first child is created. */
    @Test
    public void test_parentSourceCodeInconsistent() {
        support.sourceCode(COPY_CHILD, EnumsApi.SourceCodeLang.mhsc);
        final PreparingData.PreparingSourceCodeData childB = support.sourceCode(COPY_CHILD_B, EnumsApi.SourceCodeLang.mhsc);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(TWO_CALLS_PARENT, EnumsApi.SourceCodeLang.yaml);
        final ExecContextImpl root = support.createAndStart(main, Map.of("x", new ExecContextData.VariableValue("7")));
        setExecContextForTest(root);
        final Long childBId = Objects.requireNonNull(childB.sourceCode).id;
        final OperationStatusRest deleted = sourceCodeTxService.deleteSourceCodeById(childBId, false);
        assertEquals(EnumsApi.OperationStatus.OK, deleted.status, "the second child's SourceCode must be deleted: " + deleted.getErrorMessagesAsStr());
        assertNull(sourceCodeRepository.findIdByUid("test-078-lr-copy-child-b-1.0"), "the second child's SourceCode is gone");

        final boolean ended = support.runTreeAtMost(root.id, 12);
        final String actual = support.describeTree(root.id);
        System.out.println("=== parentInconsistent === ended " + ended + "\n" + actual + "\n=== console call2\n"
                + console(support.task(root.id, "call2", "1")) + "\n===");
        assertTrue(ended, "the tree ends");
        assertEquals(PARENT_INCONSISTENT, actual, "the parent's SourceCode no longer validates");
        assertTrue(console(support.task(root.id, "call2", "1")).contains("508.040"), "the second call fails on its missing SourceCode");
    }

    /** Defect 2: the child is deleted while the parent's Task waits for it. */
    @Test
    public void test_deletedChild() {
        final ExecContextImpl root = startCorrectPair();
        // passes until mh.exec-source-code has created the child, registered it and left its Task IN_PROGRESS - the Task
        // reaches NONE only after its variables were initialized, asynchronously
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).until(() -> {
            pipelineRunner.runOnePass(root.id);
            return support.treeOf(root.id).size() > 1;
        });
        final List<Long> tree = support.treeOf(root.id);
        assertEquals(2, tree.size(), "one child must have been created");
        final Long childId = tree.get(1);
        assertEquals(1, support.registrationsOf(root.id).size(), "the child must be registered as long-running");
        final Long taskId = support.task(root.id, "mh.exec-source-code", "1").id;

        ExecContextSyncService.getWithSyncVoid(childId, () -> execContextTxService.deleteExecContext(childId));
        longRunningTopLevelService.updateStateForLongRunning();

        final TaskImpl task = Objects.requireNonNull(taskRepository.findByIdReadOnly(taskId));
        final EnumsApi.TaskExecState state = EnumsApi.TaskExecState.from(task.execState);
        System.out.println("=== deletedChild === task " + state + ", registrations " + support.registrationsOf(root.id).size()
                + ", console: " + console(task) + "\n===");
        assertTrue(state == EnumsApi.TaskExecState.ERROR_WITH_RECOVERY || state == EnumsApi.TaskExecState.ERROR,
                "the Task of a deleted child ends with an error, state: " + state);
        assertTrue(console(task).contains("018.040"), console(task));
        assertEquals(List.of(), support.registrationsOf(root.id), "the registration of the deleted child is dropped");
    }
}
