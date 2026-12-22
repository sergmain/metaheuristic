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

package ai.metaheuristic.ai.exec_context;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.SourceCodeImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorTopLevelService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextFSM;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTopLevelService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepositoryForTest;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeCache;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeService;
import ai.metaheuristic.ai.dispatcher.task.TaskResetService;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.data.source_code.SourceCodeApiData;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The option {@code instances} of a SourceCode: how many ExecContexts of it may be in progress at the same time.
 *
 * <p>Every {@code @Test} deploys SourceCodes of its own, with a timestamp in the uid. A SourceCode is immutable, so
 * another {@code instances} is another SourceCode; and the harness ends a {@code @Test} by stopping what is STARTED,
 * while a STOPPED ExecContext still holds a place - with a shared uid one {@code @Test} would refuse the launch of the
 * next one.
 *
 * <p>The only process of these SourceCodes calls the external function-01:1.1 of the harness, which nothing executes,
 * so an ExecContext stays STARTED until the {@code @Test} ends it. A code with a ':' can't be written in a .mhsc as an
 * identifier, it is given by a {@code def} constant.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class SourceCodeInstancesLimitTest extends PreparingSourceCode {

    private static final int PARALLEL_LAUNCHES = 8;

    @Autowired private ExecContextCreatorTopLevelService execContextCreatorTopLevelServiceLocal;
    @Autowired private ExecContextTopLevelService execContextTopLevelServiceLocal;
    @Autowired private ExecContextFSM execContextFSMLocal;
    @Autowired private ExecContextCache execContextCacheLocal;
    @Autowired private ExecContextRepository execContextRepositoryLocal;
    @Autowired private TaskRepositoryForTest taskRepositoryForTestLocal;
    @Autowired private TaskResetService taskResetServiceLocal;
    @Autowired private SourceCodeService sourceCodeServiceLocal;
    @Autowired private SourceCodeCache sourceCodeCacheLocal;

    // a field, not a call inside the method: the harness calls getSourceCodeAndLang() again when it produces Tasks, and both
    // calls have to give the same uid. JUnit makes a new instance of the class for every @Test, so every @Test gets its own
    // timestamp
    private final String uid = "test-instances-limit-1.0-" + System.currentTimeMillis();

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://" + uid, EnumsApi.SourceCodeLang.mhsc, mhsc(uid, 1));
    }

    private static String mhsc(String uid, int instances) {
        return """
                source "%s" %s {
                    def f = "function-01:1.1"
                    step := ${f} {
                    }
                }
                """.formatted(uid, instances == 0 ? "" : "(instances = " + instances + ")");
    }

    @Test
    public void test_01_nothingActive_isLaunched() {
        final ExecContextCreatorService.ExecContextCreationResult result = launch(getSourceCode(), null);

        assertLaunched(result, "instances = 1, nothing is active");
        assertEquals(1, execContextIds(getSourceCode()).size());
    }

    @Test
    public void test_02_previousIsStarted_isRefused() {
        assertLaunched(launch(getSourceCode(), null), "the first launch");

        assertRefused(getSourceCode(), 1, 1, null);
    }

    @Test
    public void test_03_previousIsStopped_isRefused() {
        final ExecContextImpl first = assertLaunched(launch(getSourceCode(), null), "the first launch");
        toState(first, EnumsApi.ExecContextState.STOPPED);

        assertRefused(getSourceCode(), 1, 1, null);
    }

    @Test
    public void test_04_previousIsFinishedOrError_isLaunched() {
        final ExecContextImpl first = assertLaunched(launch(getSourceCode(), null), "the first launch");
        toFinished(first);

        final ExecContextImpl second = assertLaunched(launch(getSourceCode(), null), "the previous one is FINISHED");
        toState(second, EnumsApi.ExecContextState.ERROR);

        assertLaunched(launch(getSourceCode(), null), "the previous one is ERROR");
        assertEquals(3, execContextIds(getSourceCode()).size());
    }

    @Test
    public void test_05_twoInstances_theThirdIsRefused() {
        final SourceCodeImpl two = deploy(uid + "-two", 2);
        assertLaunched(launch(two, null), "the first launch");
        assertLaunched(launch(two, null), "instances = 2, one is active");

        assertRefused(two, 2, 2, null);
    }

    @Test
    public void test_06_noInstances_theSecondIsLaunched() {
        final SourceCodeImpl unlimited = deploy(uid + "-unlimited", 0);
        assertLaunched(launch(unlimited, null), "the first launch");
        assertLaunched(launch(unlimited, null), "no instances, one is active");

        assertEquals(2, execContextIds(unlimited).size());
    }

    @Test
    public void test_07_anotherSourceCodeIsActive_isLaunched() {
        final SourceCodeImpl other = deploy(uid + "-other", 1);
        assertLaunched(launch(other, null), "an ExecContext of another SourceCode");

        assertLaunched(launch(getSourceCode(), null), "instances = 1, an ExecContext of another SourceCode is active");
    }

    @Test
    public void test_08_childIsStarted_launchOfATopOne() {
        final ExecContextImpl root = assertLaunched(launch(deploy(uid + "-root", 0), null), "the root of the child");
        assertLaunched(launch(getSourceCode(), new ExecContextData.RootAndParent(root.id, root.id)), "the child, nothing else is active");

        assertLaunched(launch(getSourceCode(), null), "instances = 1, only a child ExecContext of it is active");
    }

    @Test
    public void test_09_topOneIsStarted_launchOfAChild() {
        final ExecContextImpl top = assertLaunched(launch(getSourceCode(), null), "the top one");

        assertLaunched(launch(getSourceCode(), new ExecContextData.RootAndParent(top.id, top.id)), "instances = 1, a child of the active top one");
    }

    @Test
    public void test_10_finishedOneIsStartedAgain_theNextLaunchIsRefused() {
        final ExecContextImpl first = assertLaunched(launch(getSourceCode(), null), "the first launch");
        toFinished(first);
        final ExecContextImpl second = assertLaunched(launch(getSourceCode(), null), "the first one is FINISHED");

        final TaskImpl task = taskRepositoryForTestLocal.findByExecContextIdAsList(first.id).stream()
                .filter(t -> "step".equals(t.getTaskParamsYaml().task.processCode))
                .findFirst().orElseThrow();
        taskResetServiceLocal.resetTaskAndExecContext(first.id, task.id);

        assertEquals(EnumsApi.ExecContextState.STARTED.code, stateOf(first.id),
                "the limit is asked at a launch only: the reset starts the FINISHED ExecContext again");
        assertEquals(EnumsApi.ExecContextState.STARTED.code, stateOf(second.id));

        assertRefused(getSourceCode(), 1, 2, null);
    }

    @RepeatedTest(10)
    public void test_11_eightLaunchesAtOnce_oneInstance() throws Exception {
        assertLaunchedAtOnce(getSourceCode(), 1);
    }

    @RepeatedTest(10)
    public void test_12_eightLaunchesAtOnce_threeInstances() throws Exception {
        assertLaunchedAtOnce(deploy(uid + "-three", 3), 3);
    }

    /** How many children are launched is controlled by the top ExecContext, not by the limit of the SourceCode. */
    @Test
    public void test_13_twoChildrenAtOnce_areLaunched_aSecondTopOneIsRefused() throws Exception {
        final ExecContextImpl top = assertLaunched(launch(getSourceCode(), null), "the top one");

        final List<ExecContextCreatorService.ExecContextCreationResult> children =
                launchAtOnce(getSourceCode(), 2, new ExecContextData.RootAndParent(top.id, top.id));
        for (ExecContextCreatorService.ExecContextCreationResult child : children) {
            assertEquals(top.id, assertLaunched(child, "a child of the same SourceCode").rootExecContextId);
        }

        assertRefused(getSourceCode(), 1, 1, null);
    }

    private void assertLaunchedAtOnce(SourceCodeImpl sourceCode, int expected) throws Exception {
        final List<ExecContextCreatorService.ExecContextCreationResult> results = launchAtOnce(sourceCode, PARALLEL_LAUNCHES, null);

        assertEquals(expected, results.stream().filter(r -> !r.isErrorMessages()).count(), "launched");
        assertEquals(PARALLEL_LAUNCHES - expected, results.stream().filter(r -> r.getErrorMessagesAsStr().contains("563.105")).count(),
                "refused by the limit, errors: " + results.stream().map(r -> r.getErrorMessagesAsStr()).toList());
        assertEquals(expected, execContextIds(sourceCode).size(), "ExecContexts in the DB");
    }

    private List<ExecContextCreatorService.ExecContextCreationResult> launchAtOnce(
            SourceCodeImpl sourceCode, int launches, ExecContextData.@Nullable RootAndParent rootAndParent) throws Exception {

        final CountDownLatch start = new CountDownLatch(1);
        final ExecutorService pool = Executors.newFixedThreadPool(launches);
        try {
            final List<Future<ExecContextCreatorService.ExecContextCreationResult>> futures = new ArrayList<>();
            for (int i = 0; i < launches; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return launch(sourceCode, rootAndParent);
                }));
            }
            start.countDown();
            final List<ExecContextCreatorService.ExecContextCreationResult> results = new ArrayList<>();
            for (Future<ExecContextCreatorService.ExecContextCreationResult> f : futures) {
                results.add(f.get(2, TimeUnit.MINUTES));
            }
            return results;
        }
        finally {
            pool.shutdownNow();
        }
    }

    private SourceCodeImpl deploy(String sourceCodeUid, int instances) {
        final SourceCodeApiData.SourceCodeResult r = sourceCodeServiceLocal.createSourceCode(
                mhsc(sourceCodeUid, instances), EnumsApi.SourceCodeLang.mhsc, getCompany().getUniqueId());
        assertFalse(r.isErrorMessages(), r.getErrorMessagesAsStr());
        return Objects.requireNonNull(sourceCodeCacheLocal.findById(r.id));
    }

    private ExecContextCreatorService.ExecContextCreationResult launch(
            SourceCodeImpl sourceCode, ExecContextData.@Nullable RootAndParent rootAndParent) {

        return execContextCreatorTopLevelServiceLocal.createExecContextAndStart(
                sourceCode.id, new ExecContextApiData.UserExecContext(getAccount().id, getCompany().getUniqueId()), true, rootAndParent,
                new ExecContextData.ExecContextCreationInfo("by SourceCodeInstancesLimitTest"));
    }

    private ExecContextImpl assertLaunched(ExecContextCreatorService.ExecContextCreationResult result, String what) {
        assertFalse(result.isErrorMessages(), what + " - must be launched, errors: " + result.getErrorMessagesAsStr());
        assertNotNull(result.execContext, what + " - the ExecContext must exist");
        assertEquals(EnumsApi.ExecContextState.STARTED.code, stateOf(result.execContext.id), what + " - the ExecContext must be STARTED");
        return result.execContext;
    }

    private void assertRefused(SourceCodeImpl sourceCode, int max, int count, ExecContextData.@Nullable RootAndParent rootAndParent) {
        final List<Long> execContextIds = execContextIds(sourceCode);
        final long tasks = taskRepositoryForTestLocal.count();

        final ExecContextCreatorService.ExecContextCreationResult result = launch(sourceCode, rootAndParent);

        final String expected = "563.105 Too many instances of SourceCode '" + sourceCode.uid + "', max allowed: " + max + ", current count: " + count;
        assertEquals(List.of(expected), result.getErrorMessagesAsList(), "the error message");
        assertEquals(List.of(expected), result.getInfoMessagesAsList(), "the info message");
        assertNull(result.execContext, "a refused launch returns no ExecContext");
        assertEquals(execContextIds, execContextIds(sourceCode), "a refused launch creates no ExecContext");
        assertEquals(tasks, taskRepositoryForTestLocal.count(), "a refused launch creates no Task");
    }

    private List<Long> execContextIds(SourceCodeImpl sourceCode) {
        return execContextRepositoryLocal.findIdsBySourceCodeId(sourceCode.id).stream().sorted().toList();
    }

    private int stateOf(Long execContextId) {
        return Objects.requireNonNull(execContextCacheLocal.findById(execContextId, true)).state;
    }

    private void toState(ExecContextImpl ec, EnumsApi.ExecContextState state) {
        execContextTopLevelServiceLocal.execContextTargetState(ec.id, state, ec.companyId);
        assertEquals(state.code, stateOf(ec.id), "FIXTURE: the state of the ExecContext");
    }

    private void toFinished(ExecContextImpl ec) {
        ExecContextSyncService.getWithSyncVoid(ec.id, () -> execContextFSMLocal.toFinished(ec.id));
        assertEquals(EnumsApi.ExecContextState.FINISHED.code, stateOf(ec.id), "FIXTURE: the state of the ExecContext");
    }
}
