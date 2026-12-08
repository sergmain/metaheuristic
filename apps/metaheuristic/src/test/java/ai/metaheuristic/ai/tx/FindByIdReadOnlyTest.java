/*
 * Metaheuristic, Copyright (C) 2017-2025, Innovation platforms, LLC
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

package ai.metaheuristic.ai.tx;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskTxService;
import ai.metaheuristic.ai.dispatcher.test.tx.TxTestingService;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeService;
import ai.metaheuristic.api.EnumsApi;
import jakarta.persistence.Cache;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The read-only lookups that run in their own rollback-only transaction: {@link TaskTxService#findByIdReadOnly} and
 * {@link ExecContextCache#findById(Long, boolean)} with {@code detached=true}.
 *
 * <ul>
 *     <li>without a caller's transaction they return the record (or null);</li>
 *     <li>joined to a caller's transaction they mark it rollback-only - the contract that keeps them out of code running
 *     in a transaction, where {@code repository.findById} / {@link ExecContextCache#findById(Long)} is used instead;</li>
 *     <li>a read-only caller's transaction is committed too, unless the caller marks it rollback-only first - then
 *     {@code findById(id, true)} inside it ends in a plain rollback;</li>
 *     <li>they read through the second-level cache ({@code EntityManager.find}) and the rollback leaves the loaded entity
 *     in it, while the JPQL {@code findByIdReadOnly} / {@code findByIdNullable} run their SQL.</li>
 * </ul>
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class FindByIdReadOnlyTest extends PreparingSourceCode {

    private static final long MARKER = 4242L;

    @Autowired private TxTestingService txTestingService;
    @Autowired private TaskTxService taskTxService;
    @Autowired private TaskRepository taskRepository;
    @Autowired private ExecContextCache execContextCache;
    @Autowired private ExecContextRepository execContextRepository;
    @Autowired private PreparingSourceCodeService preparingSourceCodeService;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private DataSource dataSource;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/source_code/yaml/default-source-code-for-testing.yaml", EnumsApi.SourceCodeLang.yaml, null);
    }

    private ExecContextImpl createExecContext() {
        ExecContextCreatorService.ExecContextCreationResult r = preparingSourceCodeService.createExecContextForTest(preparingSourceCodeData);
        assertNotNull(r.execContext, "SETUP: ExecContext wasn't created");
        setExecContextForTest(r.execContext);
        return r.execContext;
    }

    private TaskImpl createTask() {
        final ExecContextImpl ec = createExecContext();
        TaskImpl task = txTestingService.create(ec.id, "BBB");
        assertNotNull(task.id, "SETUP: Task wasn't created");
        return task;
    }

    // ---- Task

    @Test
    public void test_task_withoutTx_returnsTaskOrNull() {
        final TaskImpl task = createTask();

        final TaskImpl found = taskTxService.findByIdReadOnly(task.id);

        assertNotNull(found, "Task #" + task.id + " must be found");
        assertEquals(task.id, found.id);
        assertEquals("BBB", found.getParams());
        assertNull(taskTxService.findByIdReadOnly(Long.MAX_VALUE), "a missing Task must be null");
    }

    @Test
    public void test_task_insideCallersTx_marksCallersTxRollbackOnly() {
        final TaskImpl task = createTask();
        final TransactionTemplate tt = new TransactionTemplate(transactionManager);

        assertThrows(UnexpectedRollbackException.class,
                () -> tt.executeWithoutResult(status -> taskTxService.findByIdReadOnly(task.id)),
                "joined to the caller's transaction, findByIdReadOnly must mark it rollback-only");

        // positive control: inside a transaction the repository's findById is the lookup to use, and the caller commits
        assertDoesNotThrow(() -> tt.executeWithoutResult(status -> assertTrue(taskRepository.findById(task.id).isPresent())));
    }

    /**
     * A Task created in a caller's still-open transaction already has its id ({@code IDENTITY}: the INSERT runs at save),
     * but another transaction does not see it before the commit - the shape of {@code registerLines} -> {@code ctxOf}
     * right after {@code createTasksForSubProcesses}, where a {@code REQUIRES_NEW} lookup would find nothing.
     */
    @Test
    public void test_task_createdInCallersTx_notVisibleToRequiresNew() {
        final ExecContextImpl ec = createExecContext();
        final TransactionTemplate tt = new TransactionTemplate(transactionManager);
        final TransactionTemplate requiresNew = new TransactionTemplate(transactionManager);
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        requiresNew.setReadOnly(true);

        tt.executeWithoutResult(status -> {
            final TaskImpl task = txTestingService.create(ec.id, "BBB");
            assertNotNull(task.id, "IDENTITY: the Task has its id before the commit");

            assertTrue(taskRepository.findById(task.id).isPresent(), "the caller's own transaction sees the Task");
            assertNull(requiresNew.execute(s -> taskRepository.findById(task.id).orElse(null)),
                    "a REQUIRES_NEW transaction does not see the Task its caller has not committed yet");
        });
    }

    @Test
    public void test_task_readsThroughSecondLevelCache() {
        final TaskImpl task = createTask();
        final Cache cache = entityManagerFactory.getCache();
        cache.evict(TaskImpl.class, task.id);
        assertFalse(cache.contains(TaskImpl.class, task.id), "SETUP: Task #" + task.id + " must be out of the L2 cache");

        assertNotNull(taskTxService.findByIdReadOnly(task.id));
        assertTrue(cache.contains(TaskImpl.class, task.id),
                "the rollback of findByIdReadOnly's transaction must leave the loaded Task in the L2 cache");

        // a write which bypasses Hibernate - the L2 cache keeps the previous state of the record
        new JdbcTemplate(dataSource).update("update MH_TASK set COMPLETED_ON=? where ID=?", MARKER, task.id);
        try {
            assertNotEquals(MARKER, Objects.requireNonNull(taskTxService.findByIdReadOnly(task.id)).completedOn,
                    "TaskTxService.findByIdReadOnly must be answered by the L2 cache");
            assertEquals(MARKER, Objects.requireNonNull(taskRepository.findByIdReadOnly(task.id)).completedOn,
                    "the JPQL TaskRepository.findByIdReadOnly must run its SQL");
        }
        finally {
            cache.evict(TaskImpl.class, task.id);
        }
    }

    // ---- ExecContext

    @Test
    public void test_execContext_withoutTx_returnsExecContextOrNull() {
        final ExecContextImpl ec = createExecContext();

        final ExecContextImpl found = execContextCache.findById(ec.id, true);

        assertNotNull(found, "ExecContext #" + ec.id + " must be found");
        assertEquals(ec.id, found.id);
        assertNull(execContextCache.findById(Long.MAX_VALUE, true), "a missing ExecContext must be null");
    }

    @Test
    public void test_execContext_insideCallersTx_marksCallersTxRollbackOnly() {
        final ExecContextImpl ec = createExecContext();
        final TransactionTemplate tt = new TransactionTemplate(transactionManager);

        assertThrows(UnexpectedRollbackException.class,
                () -> tt.executeWithoutResult(status -> execContextCache.findById(ec.id, true)),
                "joined to the caller's transaction, findById(id, true) must mark it rollback-only");

        // positive control: inside a transaction findById(id) is the lookup to use, and the caller commits
        assertDoesNotThrow(() -> tt.executeWithoutResult(status -> assertNotNull(execContextCache.findById(ec.id))));
    }

    @Test
    public void test_execContext_insideReadOnlyTx_rollbackOnlyFirstMakesDetachedSafe() {
        final ExecContextImpl ec = createExecContext();
        final TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setReadOnly(true);

        // a read-only transaction is committed like any other - readOnly=true alone doesn't protect it
        assertThrows(UnexpectedRollbackException.class,
                () -> tt.executeWithoutResult(status -> execContextCache.findById(ec.id, true)),
                "a read-only caller's transaction is committed, so findById(id, true) inside it must make the commit throw");

        // the shape of getExecContextExtended / getBatchOriginFile: the read-only transaction marks itself rollback-only
        // first, then reads with findById(id, true)
        assertDoesNotThrow(() -> tt.executeWithoutResult(status -> {
            status.setRollbackOnly();
            assertNotNull(execContextCache.findById(ec.id, true));
        }), "a read-only transaction already marked rollback-only must end in a plain rollback");
    }

    @Test
    public void test_execContext_readsThroughSecondLevelCache() {
        final ExecContextImpl ec = createExecContext();
        final Cache cache = entityManagerFactory.getCache();
        cache.evict(ExecContextImpl.class, ec.id);
        assertFalse(cache.contains(ExecContextImpl.class, ec.id), "SETUP: ExecContext #" + ec.id + " must be out of the L2 cache");

        assertNotNull(execContextCache.findById(ec.id, true));
        assertTrue(cache.contains(ExecContextImpl.class, ec.id),
                "the rollback of findById(id, true)'s transaction must leave the loaded ExecContext in the L2 cache");

        // a write which bypasses Hibernate - the L2 cache keeps the previous state of the record
        new JdbcTemplate(dataSource).update("update MH_EXEC_CONTEXT set COMPLETED_ON=? where ID=?", MARKER, ec.id);
        try {
            assertNotEquals(MARKER, Objects.requireNonNull(execContextCache.findById(ec.id, true)).completedOn,
                    "ExecContextCache.findById(id, true) must be answered by the L2 cache");
            assertEquals(MARKER, Objects.requireNonNull(execContextRepository.findByIdNullable(ec.id)).completedOn,
                    "the JPQL ExecContextRepository.findByIdNullable must run its SQL");
        }
        finally {
            cache.evict(ExecContextImpl.class, ec.id);
        }
    }
}
