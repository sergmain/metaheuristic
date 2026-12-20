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
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextFSM;
import ai.metaheuristic.ai.dispatcher.dispatcher_params.DispatcherParamsService;
import ai.metaheuristic.ai.dispatcher.dispatcher_params.DispatcherParamsTopLevelService;
import ai.metaheuristic.ai.dispatcher.event.events.FinishLongRunningExecContextEvent;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.internal_functions.exec_source_code.ExecSourceCodeTopLevelService;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskFinishingTxService;
import ai.metaheuristic.ai.dispatcher.task.TaskSyncService;
import ai.metaheuristic.ai.preparing.MhInternalTaskPipelineRunner;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.yaml.dispatcher.DispatcherParamsYaml;
import ai.metaheuristic.api.EnumsApi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static ai.metaheuristic.ai.dispatcher.long_running.LongRunningTestSupport.resource;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 078 Phase 0: what runs beside the end of a long-running child ExecContext - the reconciliation, the finish
 * event, the scheduler pass.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class LongRunningConcurrencyTest extends PreparingSourceCode {

    @Autowired private LongRunningTestSupport support;
    @Autowired private MhInternalTaskPipelineRunner pipelineRunner;
    @Autowired private TaskFinishingTxService taskFinishingTxService;
    @Autowired private ExecContextFSM execContextFSM;
    @Autowired private TaskRepository taskRepository;
    @Autowired private ExecSourceCodeTopLevelService execSourceCodeTopLevelService;
    @Autowired private LongRunningTopLevelService longRunningTopLevelService;
    @Autowired private DispatcherParamsService dispatcherParamsService;
    @Autowired private DispatcherParamsTopLevelService dispatcherParamsTopLevelService;
    @Autowired private ApplicationEventPublisher eventPublisher;

    private static final String CORRECT_PAIR_MAIN = "source_code/yaml/for-testing-exec-source-code-correct.yaml";
    private static final String CORRECT_PAIR_CHILD = "source_code/yaml/for-testing-exec-source-code-correct-sub-source-code.yaml";

    /** A child copying its input to its output. */
    private static final String COPY_CHILD = """
            source "test-078-cc-copy-child-1.0" {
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

    private static final String ONE_CALL_PARENT = """
            source "test-078-cc-one-call-parent-1.0" {
                variables {
                    <- x
                }
                call := internal mh.exec-source-code {
                    <- x
                    -> y
                    meta source-code-uid = "test-078-cc-copy-child-1.0"
                }
            }
            """;

    /** A child that waits: its one Task runs an external Function no Processor runs. */
    private static final String WAIT_CHILD = """
            source "test-078-cc-wait-child-1.0" {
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

    /** A parent splitting its input into lines, each line starting a waiting child. */
    private static final String FAN_OUT_PARENT = """
            source "test-078-cc-fan-out-parent-1.0" {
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
                            meta source-code-uid = "test-078-cc-wait-child-1.0"
                        }
                    }
                }
            }
            """;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/" + CORRECT_PAIR_CHILD, EnumsApi.SourceCodeLang.yaml, null);
    }

    /** The root of the correct pair, run until mh.exec-source-code has started the child - its Task IN_PROGRESS. */
    private ExecContextImpl rootWithRunningChild() {
        support.sourceCode(resource(CORRECT_PAIR_CHILD), EnumsApi.SourceCodeLang.yaml);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(resource(CORRECT_PAIR_MAIN), EnumsApi.SourceCodeLang.yaml);
        final ExecContextImpl root = support.createAndStart(main, Map.of("var-input-1", new ExecContextData.VariableValue("in-1")));
        setExecContextForTest(root);
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).until(() -> {
            pipelineRunner.runOnePass(root.id);
            return support.treeOf(root.id).size() > 1;
        });
        return root;
    }

    /**
     * Defect 7: the finish event and the scheduler pass each read the registration before either drops it, so both
     * finish the Task, one after the other under the Task's lock. The second finds the Task no longer IN_PROGRESS and
     * leaves it as it is: finished once, its outputs stored once. Was: the second stored the outputs again - an inited
     * Variable can't be written again (171.100) - and turned the Task, OK already, into an error (035.040, in the log
     * only).
     */
    @Test
    public void test_finishedTwice() {
        support.sourceCode(COPY_CHILD, EnumsApi.SourceCodeLang.mhsc);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(ONE_CALL_PARENT, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl root = support.createAndStart(main, Map.of("x", new ExecContextData.VariableValue("7")));
        setExecContextForTest(root);
        support.runTree(root.id, 100);
        final Long childId = support.treeOf(root.id).get(1);
        final TaskImpl before = support.task(root.id, "call", "1");
        assertEquals(EnumsApi.TaskExecState.OK, EnumsApi.TaskExecState.from(before.execState), "the first finish");
        assertEquals("7", support.outputOf(before, "y"));

        // the registration the second path read before the first one dropped it
        final DispatcherParamsYaml.LongRunningExecContext registration = new DispatcherParamsYaml.LongRunningExecContext(before.id, childId);
        execSourceCodeTopLevelService.finishLongRunningTask(registration, EnumsApi.ExecContextState.FINISHED);

        final TaskImpl after = Objects.requireNonNull(taskRepository.findByIdReadOnly(before.id));
        final EnumsApi.TaskExecState state = EnumsApi.TaskExecState.from(after.execState);
        final String console = Objects.requireNonNullElse(after.functionExecResults, "");
        System.out.println("=== finishedTwice === task " + state + ", y=" + support.outputOf(after, "y") + ", console: " + console + "\n===");
        assertEquals(EnumsApi.TaskExecState.OK, state, "the second finish leaves the OK Task as it is");
        assertEquals("7", support.outputOf(after, "y"), "the output keeps the first finish's value");
        assertEquals(Objects.requireNonNullElse(before.functionExecResults, ""), console, "the Task's result is the first finish's");
    }

    /**
     * 50 children end at the same moment - each by its own thread, its finish event handled asynchronously, beside four
     * scheduler passes. Every registration is added and dropped by rewriting one YAML row
     * ({@code DispatcherParamsService.updateParams}): none may be lost or left, in memory or in the database.
     */
    @Test
    public void test_fiftyChildrenFinishTogether() throws Exception {
        final int n = 50;
        support.ensureExternalFunction(LongRunningTestSupport.WAIT_FUNCTION);
        support.sourceCode(WAIT_CHILD, EnumsApi.SourceCodeLang.mhsc);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(FAN_OUT_PARENT, EnumsApi.SourceCodeLang.mhsc);
        final String lines = IntStream.rangeClosed(1, n).mapToObj(Integer::toString).collect(Collectors.joining("\n"));
        final ExecContextImpl root = support.createAndStart(main, Map.of("lines", new ExecContextData.VariableValue(lines)));
        setExecContextForTest(root);
        await().atMost(Duration.ofSeconds(120)).pollInterval(Duration.ofMillis(200)).until(() -> {
            pipelineRunner.runOnePass(root.id);
            return support.registrationsOf(root.id).size() == n;
        });
        final List<Long> children = support.treeOf(root.id).subList(1, n + 1);
        final List<Long> taskIds = taskRepository.findByExecContextIdReadOnly(root.id).stream()
                .filter(t -> "call".equals(t.getTaskParamsYaml().task.processCode))
                .map(t -> t.id)
                .toList();
        assertEquals(n, taskIds.size());

        final CountDownLatch start = new CountDownLatch(1);
        final ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            final List<Future<?>> futures = new ArrayList<>();
            for (Long childId : children) {
                futures.add(pool.submit(() -> {
                    start.await();
                    // the child ends ERROR (no output needed), then its finish event goes to the async listener
                    ExecContextSyncService.getWithSync(childId,
                            () -> execContextFSM.changeExecContextStateWithTx(EnumsApi.ExecContextState.ERROR, childId, root.companyId));
                    eventPublisher.publishEvent(new FinishLongRunningExecContextEvent(childId));
                    return null;
                }));
            }
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    longRunningTopLevelService.updateStateForLongRunning();
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        }
        finally {
            pool.shutdown();
        }

        // the async listeners may still be running
        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(200)).until(() -> {
            longRunningTopLevelService.updateStateForLongRunning();
            return support.registrationsOf(root.id).isEmpty();
        });
        final List<EnumsApi.TaskExecState> states = taskIds.stream()
                .map(id -> EnumsApi.TaskExecState.from(Objects.requireNonNull(taskRepository.findByIdReadOnly(id)).execState))
                .toList();
        System.out.println("=== fiftyChildren === states " + states.stream().collect(Collectors.groupingBy(s -> s, Collectors.counting())) + "\n===");
        for (EnumsApi.TaskExecState state : states) {
            assertTrue(state == EnumsApi.TaskExecState.ERROR_WITH_RECOVERY || state == EnumsApi.TaskExecState.ERROR,
                    "every Task ended with its child's error, states: " + states);
        }
        // as after a restart: what is stored in the database
        final Object target = AopTestUtils.getUltimateTargetObject(dispatcherParamsService);
        ReflectionTestUtils.setField(target, "dispatcherCacheValue", null);
        ReflectionTestUtils.setField(target, "dispatcherParamsYaml", null);
        final List<Long> left = dispatcherParamsTopLevelService.getLongRunningExecContexts().stream()
                .map(r -> r.execContextId).filter(children::contains).toList();
        assertEquals(List.of(), left, "no registration is left in the database");
    }

    /**
     * Defect 6: the reconciliation reads the Tasks' states, then each IN_PROGRESS Task's record; a Task whose record says
     * resultReceived and completed is put in taskIsOkIds. A long-running Task finished with an error between the two
     * reads - its record says both - is set OK by finishReconciliation, which doesn't look at the state again.
     */
    @Test
    public void test_staleReconciliationStatus_erroredTask() {
        final ExecContextImpl root = rootWithRunningChild();
        final Long taskId = support.task(root.id, "mh.exec-source-code", "1").id;
        assertEquals(EnumsApi.TaskExecState.IN_PROGRESS,
                EnumsApi.TaskExecState.from(Objects.requireNonNull(taskRepository.findByIdReadOnly(taskId)).execState));

        // the status a reconciliation computed while the Task was IN_PROGRESS and its record already said finished
        final ExecContextData.ReconciliationStatus status = new ExecContextData.ReconciliationStatus(root.id);
        status.taskIsOkIds.add(taskId);

        TaskSyncService.getWithSyncVoid(taskId, () -> taskFinishingTxService.finishWithErrorWithTx(taskId, "078 the child ended with an error"));
        ExecContextSyncService.getWithSyncVoid(root.id, () -> execContextFSM.updateExecContextStatus(root.id, status));

        final TaskImpl task = Objects.requireNonNull(taskRepository.findByIdReadOnly(taskId));
        final EnumsApi.TaskExecState state = EnumsApi.TaskExecState.from(task.execState);
        System.out.println("=== staleReconciliation === task " + state + "\n===");
        assertEquals(EnumsApi.TaskExecState.ERROR_WITH_RECOVERY, state, "a stale status must not turn the errored Task OK");
    }
}
