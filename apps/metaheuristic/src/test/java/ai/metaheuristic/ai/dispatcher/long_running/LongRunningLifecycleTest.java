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
import ai.metaheuristic.ai.dispatcher.dispatcher_params.DispatcherParamsService;
import ai.metaheuristic.ai.dispatcher.dispatcher_params.DispatcherParamsTopLevelService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextFSM;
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
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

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
    @Autowired private ExecContextFSM execContextFSM;
    @Autowired private ExecContextCache execContextCache;
    @Autowired private DispatcherParamsService dispatcherParamsService;
    @Autowired private DispatcherParamsTopLevelService dispatcherParamsTopLevelService;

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

    /** A child that waits: its one Task runs an external Function, which no Processor runs - only the test's simulation. */
    private static final String WAIT_CHILD = """
            source "test-078-lr-wait-child-1.0" {
                variables {
                    <- in1
                    -> out1
                }
                mul := mh.test-078-wait_1.0 {
                    <- in1
                    -> out1
                }
            }
            """;

    private static final String ONE_CALL_PARENT = """
            source "test-078-lr-one-call-parent-1.0" {
                variables {
                    <- x
                }
                call := internal mh.exec-source-code {
                    <- x
                    -> y
                    meta source-code-uid = "test-078-lr-wait-child-1.0"
                }
            }
            """;

    /** The child ended ERROR without the finish event; the scheduler pass finished the parent's Task on 035.020. */
    private static final String LOST_EVENT = """
            ec0 FINISHED root=- parent=-
              call@1=ERROR y=<none>
              mh.finish@1=OK
            ec1 ERROR root=ec0 parent=ec0
              mh.finish@1=PRE_INIT
              mul@1=NONE out1=<none>
            registrations=0""";

    /**
     * Characterization: a parent STOPPED through {@code ExecContextFSM} directly while its child runs doesn't stop the
     * child; the child finishes and its result is stored in the parent's Task. Plan 078 Phase 4 passes STOPPED / STARTED
     * to the children in {@code ExecContextTopLevelService} - {@code ExecContextStopPropagatesTest}.
     */
    private static final String PARENT_STOPPED_OBSERVED = """
            ec0 STOPPED root=- parent=-
              call@1=OK y=7
              mh.finish@1=NONE
            ec1 FINISHED root=ec0 parent=ec0
              mh.finish@1=OK
              mul@1=OK out1=7
            registrations=0""";

    /**
     * Characterization: what is left of a parent deleted while its child runs, after a scheduler pass - the child is
     * deleted with its parent, the parent's Task ends with an error on 018.040 (defect 2's path), no registration is left.
     */
    private static final String PARENT_DELETED_OBSERVED = "child=gone task=ERROR_WITH_RECOVERY registrations=0";

    private record Started(ExecContextImpl root, Long childId, Long taskId) {}

    /** The one-call parent, run until its child exists, is registered, and its Task waits. */
    private Started startOneCall() {
        support.ensureExternalFunction(LongRunningTestSupport.WAIT_FUNCTION);
        support.sourceCode(WAIT_CHILD, EnumsApi.SourceCodeLang.mhsc);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(ONE_CALL_PARENT, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl root = support.createAndStart(main, Map.of("x", new ExecContextData.VariableValue("7")));
        setExecContextForTest(root);
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).until(() -> {
            pipelineRunner.runOnePass(root.id);
            return support.treeOf(root.id).size() > 1 && support.registrationsOf(root.id).size() == 1;
        });
        final Long childId = support.treeOf(root.id).get(1);
        final Long taskId = support.task(root.id, "call", "1").id;
        assertEquals(EnumsApi.TaskExecState.IN_PROGRESS, taskState(taskId), "the parent's Task waits for its child");
        return new Started(root, childId, taskId);
    }

    private EnumsApi.TaskExecState taskState(Long taskId) {
        return EnumsApi.TaskExecState.from(Objects.requireNonNull(taskRepository.findByIdReadOnly(taskId)).execState);
    }

    /** A Task that ended with an error is ERROR_WITH_RECOVERY first, ERROR once its error is final. */
    private void assertEndedWithError(Long taskId, String message) {
        final EnumsApi.TaskExecState state = taskState(taskId);
        assertTrue(state == EnumsApi.TaskExecState.ERROR_WITH_RECOVERY || state == EnumsApi.TaskExecState.ERROR, message + ", state: " + state);
    }

    /** The child ends this way without its mh.finish - so no finish event is published. */
    private void endChildWithoutEvent(ExecContextImpl root, Long childId, EnumsApi.ExecContextState state) {
        ExecContextSyncService.getWithSync(childId, () -> execContextFSM.changeExecContextStateWithTx(state, childId, root.companyId));
    }

    /** As after a restart: the in-memory DispatcherParamsYaml is dropped and read from the database again. */
    private void dropDispatcherParamsCopy() {
        final Object target = AopTestUtils.getUltimateTargetObject(dispatcherParamsService);
        ReflectionTestUtils.setField(target, "dispatcherCacheValue", null);
        ReflectionTestUtils.setField(target, "dispatcherParamsYaml", null);
    }

    private long registrationsOfTask(Long taskId) {
        return dispatcherParamsTopLevelService.getLongRunningExecContexts().stream().filter(r -> r.taskId.equals(taskId)).count();
    }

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

    /** When the finish event isn't handled, the scheduler pass finishes the Task. */
    @Test
    public void test_lostFinishEvent() {
        final Started s = startOneCall();
        endChildWithoutEvent(s.root(), s.childId(), EnumsApi.ExecContextState.ERROR);
        assertEquals(EnumsApi.TaskExecState.IN_PROGRESS, taskState(s.taskId()), "no finish event: the Task still waits");

        longRunningTopLevelService.updateStateForLongRunning();
        final TaskImpl task = Objects.requireNonNull(taskRepository.findByIdReadOnly(s.taskId()));
        System.out.println("=== lostFinishEvent === task " + taskState(s.taskId()) + ", console: " + console(task) + "\n===");
        assertEndedWithError(s.taskId(), "the scheduler pass finished the Task");
        assertTrue(console(task).contains("035.020"), console(task));
        assertEquals(0, registrationsOfTask(s.taskId()), "the registration is dropped");

        support.runTree(s.root().id, 50);
        final String actual = support.describeTree(s.root().id);
        System.out.println("=== lostFinishEvent tree ===\n" + actual + "\n===");
        assertEquals(LOST_EVENT, actual, "a child ended without the finish event");
    }

    /** After the registrations are read back from the database (a restart), the scheduler pass finishes the Task. */
    @Test
    public void test_restart() {
        final Started s = startOneCall();
        endChildWithoutEvent(s.root(), s.childId(), EnumsApi.ExecContextState.ERROR);
        dropDispatcherParamsCopy();
        assertEquals(1, registrationsOfTask(s.taskId()), "the registration is read back from the database");

        longRunningTopLevelService.updateStateForLongRunning();
        final TaskImpl task = Objects.requireNonNull(taskRepository.findByIdReadOnly(s.taskId()));
        System.out.println("=== restart === task " + taskState(s.taskId()) + ", console: " + console(task) + "\n===");
        assertEndedWithError(s.taskId(), "the scheduler pass finished the Task");
        assertTrue(console(task).contains("035.020"), console(task));
        dropDispatcherParamsCopy();
        assertEquals(0, registrationsOfTask(s.taskId()), "the dropped registration is stored too");
    }

    /** Characterization: the parent is STOPPED while its child runs. */
    @Test
    public void test_parentStoppedWhileChildRuns() {
        final Started s = startOneCall();
        ExecContextSyncService.getWithSync(s.root().id,
                () -> execContextFSM.changeExecContextStateWithTx(EnumsApi.ExecContextState.STOPPED, s.root().id, s.root().companyId));
        final boolean ended = support.runTreeAtMost(s.root().id, 12);
        final String actual = support.describeTree(s.root().id);
        System.out.println("=== parentStopped === ended " + ended + "\n" + actual + "\n===");
        assertFalse(ended, "a STOPPED root doesn't end");
        assertEquals(PARENT_STOPPED_OBSERVED, actual, "the parent STOPPED while its child runs");
    }

    /** Characterization: the parent is deleted while its child runs; no exception escapes the scheduler pass. */
    @Test
    public void test_parentDeletedWhileChildRuns() {
        final Started s = startOneCall();
        ExecContextSyncService.getWithSyncVoid(s.root().id, () -> execContextTxService.deleteExecContext(s.root().id));
        // the related ExecContexts are deleted after the commit, by an event - or not: the result is characterized
        try {
            await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(200))
                    .until(() -> execContextCache.findById(s.childId(), true) == null);
        }
        catch (org.awaitility.core.ConditionTimeoutException e) {
            System.out.println("=== parentDeleted: the child is still there after 10 s");
        }
        assertDoesNotThrow(() -> longRunningTopLevelService.updateStateForLongRunning());

        final ExecContextImpl child = execContextCache.findById(s.childId(), true);
        final TaskImpl task = taskRepository.findByIdReadOnly(s.taskId());
        final String actual = "child=" + (child == null ? "gone" : EnumsApi.ExecContextState.fromCode(child.state))
                + " task=" + (task == null ? "gone" : EnumsApi.TaskExecState.from(task.execState))
                + " registrations=" + registrationsOfTask(s.taskId());
        System.out.println("=== parentDeleted === " + actual + "\n=== console: " + (task == null ? "-" : console(task)) + "\n===");
        assertEquals(PARENT_DELETED_OBSERVED, actual, "the parent deleted while its child runs");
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
