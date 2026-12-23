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
import ai.metaheuristic.ai.SharedItEnv;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.ScheduleRun;
import ai.metaheuristic.ai.dispatcher.beans.SourceCodeImpl;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService.ExecContextCreationResult;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService.LaunchTerms;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorTopLevelService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextFSM;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTopLevelService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRunRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepositoryForTest;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeCache;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeService;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.yaml.schedule.ScheduleRunParams;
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
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService.limitOfInstances;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The terms a caller of a launch may add to the ones of the SourceCode: its own limit of active ExecContexts and a step
 * which is committed, or rolled back, together with the ExecContext.
 *
 * <p>The limit is enforced by the same check as {@code instances} of a SourceCode - see {@link SourceCodeInstancesLimitTest}
 * for it, and for why every {@code @Test} has a SourceCode of its own.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class CreateExecContextLaunchTermsTest extends PreparingSourceCode {

    private static final int PARALLEL_LAUNCHES = 8;
    private static final LaunchTerms ONE_INSTANCE = new LaunchTerms(1, id -> {});

    @Autowired private ExecContextCreatorTopLevelService execContextCreatorTopLevelServiceLocal;
    @Autowired private ExecContextTopLevelService execContextTopLevelServiceLocal;
    @Autowired private ExecContextFSM execContextFSMLocal;
    @Autowired private ExecContextCache execContextCacheLocal;
    @Autowired private ExecContextRepository execContextRepositoryLocal;
    @Autowired private TaskRepositoryForTest taskRepositoryForTestLocal;
    @Autowired private SourceCodeService sourceCodeServiceLocal;
    @Autowired private SourceCodeCache sourceCodeCacheLocal;
    @Autowired private ScheduleRunRepository scheduleRunRepositoryLocal;

    // a field: the harness asks for the source more than once, and the uid has to be the same
    private final String uid = "test-launch-terms-1.0-" + System.currentTimeMillis();

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://" + uid, EnumsApi.SourceCodeLang.mhsc, mhsc(uid, 0));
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
    public void test_limitOfInstances() {
        assertEquals(0, limitOfInstances(0, 0));
        assertEquals(2, limitOfInstances(0, 2));
        assertEquals(2, limitOfInstances(2, 0));
        assertEquals(1, limitOfInstances(1, 3));
        assertEquals(1, limitOfInstances(3, 1));
    }

    @Test
    public void test_callersLimit_startedAndStoppedHoldThePlace_finishedAndErrorDoNot() {
        final ExecContextImpl first = assertLaunched(launch(getSourceCode(), ONE_INSTANCE));
        assertRefused(getSourceCode(), ONE_INSTANCE, 1, 1);

        toState(first, EnumsApi.ExecContextState.STOPPED);
        assertRefused(getSourceCode(), ONE_INSTANCE, 1, 1);

        ExecContextSyncService.getWithSyncVoid(first.id, () -> execContextFSMLocal.toFinished(first.id));
        final ExecContextImpl second = assertLaunched(launch(getSourceCode(), ONE_INSTANCE));
        assertRefused(getSourceCode(), ONE_INSTANCE, 1, 1);

        toState(second, EnumsApi.ExecContextState.ERROR);
        assertLaunched(launch(getSourceCode(), ONE_INSTANCE));
    }

    @Test
    public void test_callersLimit_isTheCallersOnly() {
        assertLaunched(launch(getSourceCode(), ONE_INSTANCE));
        assertLaunched(launch(getSourceCode(), null));
        assertLaunched(launch(getSourceCode(), new LaunchTerms(0, id -> {})));

        assertRefused(getSourceCode(), new LaunchTerms(3, id -> {}), 3, 3);
    }

    @Test
    public void test_theSmallerLimitDecides() {
        final SourceCodeImpl two = deploy(uid + "-two", 2);
        assertLaunched(launch(two, new LaunchTerms(5, id -> {})));
        assertRefused(two, ONE_INSTANCE, 1, 1);
        assertLaunched(launch(two, new LaunchTerms(5, id -> {})));
        assertRefused(two, new LaunchTerms(5, id -> {}), 2, 2);
        assertRefused(two, null, 2, 2);
    }

    @Test
    public void test_anErrorIsNotAReachedLimit() {
        final ExecContextCreationResult result = execContextCreatorTopLevelServiceLocal.createExecContextAndStart(
                -1L, new ExecContextApiData.UserExecContext(getAccount().id, getCompany().getUniqueId()), true, null, null, null, ONE_INSTANCE);
        assertTrue(result.isErrorMessages());
        assertFalse(result.tooManyInstances);
    }

    @RepeatedTest(10)
    public void test_callersLimit_eightLaunchesAtOnce() throws Exception {
        final CountDownLatch start = new CountDownLatch(1);
        final ExecutorService pool = Executors.newFixedThreadPool(PARALLEL_LAUNCHES);
        final List<ExecContextCreationResult> results = new ArrayList<>();
        try {
            final List<Future<ExecContextCreationResult>> futures = new ArrayList<>();
            for (int i = 0; i < PARALLEL_LAUNCHES; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return launch(getSourceCode(), ONE_INSTANCE);
                }));
            }
            start.countDown();
            for (Future<ExecContextCreationResult> f : futures) {
                results.add(f.get(2, TimeUnit.MINUTES));
            }
        }
        finally {
            pool.shutdownNow();
        }
        assertEquals(1, results.stream().filter(r -> !r.isErrorMessages()).count(), "launched");
        assertEquals(PARALLEL_LAUNCHES - 1, results.stream().filter(r -> r.tooManyInstances).count(), "refused by the limit");
        assertEquals(1, execContextIds(getSourceCode()).size(), "ExecContexts in the DB");
    }

    @Test
    public void test_inTx_itsRecordIsCommittedTogetherWithTheExecContext() {
        final long marker = SharedItEnv.uniqueLong();
        final AtomicReference<Boolean> inTx = new AtomicReference<>();
        final AtomicReference<Integer> tasks = new AtomicReference<>();

        final ExecContextImpl ec = assertLaunched(launch(getSourceCode(), new LaunchTerms(1, id -> {
            inTx.set(TransactionSynchronizationManager.isActualTransactionActive());
            tasks.set(taskRepositoryForTestLocal.findByExecContextIdAsList(id).size());
            saveRun(marker, id);
        })));

        assertEquals(Boolean.TRUE, inTx.get(), "the step runs inside the creation transaction");
        assertTrue(tasks.get() > 0, "the step runs when the Tasks have been produced");
        final List<ScheduleRun> runs = runs(marker);
        assertEquals(1, runs.size());
        assertEquals(ec.id, runs.getFirst().execContextId);
        scheduleRunRepositoryLocal.deleteById(runs.getFirst().id);
    }

    @Test
    public void test_inTx_anExceptionRollsTheCreationBack() {
        final long marker = SharedItEnv.uniqueLong();
        final long tasks = taskRepositoryForTestLocal.count();
        final AtomicReference<Long> execContextId = new AtomicReference<>();

        final ExecContextCreationResult result = launch(getSourceCode(), new LaunchTerms(1, id -> {
            execContextId.set(id);
            saveRun(marker, id);
            throw new IllegalStateException("the reason of the caller");
        }));

        assertNotNull(execContextId.get(), "the ExecContext was created before the step");
        assertTrue(result.getErrorMessagesAsStr().contains("the reason of the caller"), result.getErrorMessagesAsStr());
        assertFalse(result.tooManyInstances);
        assertNull(result.execContext);
        assertNull(execContextCacheLocal.findById(execContextId.get(), true), "no ExecContext");
        assertEquals(List.of(), execContextIds(getSourceCode()));
        assertEquals(tasks, taskRepositoryForTestLocal.count(), "no Task");
        assertEquals(List.of(), runs(marker), "nothing of what the step has written");

        assertLaunched(launch(getSourceCode(), ONE_INSTANCE));
    }

    // the record of the step: a run of a schedule which doesn't exist, marker is unique for the JVM
    private void saveRun(long marker, long execContextId) {
        final ScheduleRun r = new ScheduleRun();
        r.scheduleId = marker;
        r.kind = ScheduleEnums.RunKind.MANUAL.name();
        r.scheduledOn = 1L;
        r.state = ScheduleEnums.RunState.FINISHED.name();
        r.execContextId = execContextId;
        r.createdOn = 1L;
        r.updateParams(new ScheduleRunParams());
        scheduleRunRepositoryLocal.save(r);
    }

    private List<ScheduleRun> runs(long marker) {
        return scheduleRunRepositoryLocal.findByScheduleId(PageRequest.of(0, 10), marker).getContent();
    }

    private SourceCodeImpl deploy(String sourceCodeUid, int instances) {
        final SourceCodeApiData.SourceCodeResult r = sourceCodeServiceLocal.createSourceCode(
                mhsc(sourceCodeUid, instances), EnumsApi.SourceCodeLang.mhsc, getCompany().getUniqueId());
        assertFalse(r.isErrorMessages(), r.getErrorMessagesAsStr());
        return Objects.requireNonNull(sourceCodeCacheLocal.findById(r.id));
    }

    private ExecContextCreationResult launch(SourceCodeImpl sourceCode, @Nullable LaunchTerms terms) {
        return execContextCreatorTopLevelServiceLocal.createExecContextAndStart(
                sourceCode.id, new ExecContextApiData.UserExecContext(getAccount().id, getCompany().getUniqueId()), true, null,
                new ExecContextData.ExecContextCreationInfo("by CreateExecContextLaunchTermsTest"), null, terms);
    }

    private ExecContextImpl assertLaunched(ExecContextCreationResult result) {
        assertFalse(result.isErrorMessages(), result.getErrorMessagesAsStr());
        assertFalse(result.tooManyInstances);
        assertEquals(EnumsApi.ExecContextState.STARTED.code,
                Objects.requireNonNull(execContextCacheLocal.findById(result.execContext.id, true)).state);
        return result.execContext;
    }

    private void assertRefused(SourceCodeImpl sourceCode, @Nullable LaunchTerms terms, int max, int count) {
        final List<Long> execContextIds = execContextIds(sourceCode);
        final long tasks = taskRepositoryForTestLocal.count();

        final ExecContextCreationResult result = launch(sourceCode, terms);

        assertTrue(result.tooManyInstances);
        assertEquals(List.of("563.105 Too many instances of SourceCode '" + sourceCode.uid + "', max allowed: " + max + ", current count: " + count),
                result.getErrorMessagesAsList());
        assertNull(result.execContext);
        assertEquals(execContextIds, execContextIds(sourceCode), "a refused launch creates no ExecContext");
        assertEquals(tasks, taskRepositoryForTestLocal.count(), "a refused launch creates no Task");
    }

    private List<Long> execContextIds(SourceCodeImpl sourceCode) {
        return execContextRepositoryLocal.findIdsBySourceCodeId(sourceCode.id).stream().sorted().toList();
    }

    private void toState(ExecContextImpl ec, EnumsApi.ExecContextState state) {
        execContextTopLevelServiceLocal.execContextTargetState(ec.id, state, ec.companyId);
    }
}
