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

package ai.metaheuristic.ai.dispatcher.task;

import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.event.events.InitVariablesEvent;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.exceptions.TaskCreationException;
import ai.metaheuristic.ai.exceptions.VariableImmutabilityException;
import ai.metaheuristic.commons.exceptions.CommonRollbackException;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.utils.ContextUtils;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import ai.metaheuristic.commons.utils.threads.MultiTenantedQueue;
import ai.metaheuristic.api.EnumsApi;
import jakarta.annotation.PreDestroy;
import org.jspecify.annotations.Nullable;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Semaphore;

/**
 * @author Sergio Lissner
 * Date: 6/10/2023
 * Time: 9:07 PM
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor
public class TaskVariableInitService {

    private final TaskVariableInitTxService taskVariableInitTxService;
    private final TaskFinishingTxService taskFinishingTxService;
    private final TaskRepository taskRepository;
    private final ExecContextCache execContextCache;
    private final ExecContextSegmentReadService execContextSegmentReadService;

    private final MultiTenantedQueue<Long, InitVariablesEvent> threadedPool =
            new MultiTenantedQueue<>(10, Duration.ZERO, true, "InitVariablesEvent-", this::intiVariables);

    // 75 is 75% of the size of the db connection pool. That pool size is configured in Hikari in application.properties
    // (spring.datasource.hikari.maximum-pool-size). An initialization holds a connection for its reads and for its
    // transaction, and threadedPool runs a thread per Task with no cap of its own - a wide ExecContext took the whole
    // pool (ExecContext 16404)
    // 2026-12-24 (ExecContext 16404 again): with one fair semaphore of 75 an external Task's init waited behind thousands of
    // internal ones - a splitter's children queue theirs first and the permits go in order - while the Processor had nothing
    // to run. Each init is classed first (one short read of the Task, CLASSIFY_PERMITS at a time) and then takes a permit of
    // its own kind: external Tasks have EXTERNAL_PERMITS of their own. The three together stay at 75. External Tasks have the
    // most: each is work a Processor waits for, an internal one mostly only feeds the next (16404: 12,826 initialized
    // internal Tasks waited to run while the external ones waited for their inits)
    private static final int CLASSIFY_PERMITS = 10;
    private static final int EXTERNAL_PERMITS = 45;
    private static final int INTERNAL_PERMITS = 20;
    private final Semaphore classifying = new Semaphore(CLASSIFY_PERMITS, true);
    private final Semaphore externalInits = new Semaphore(EXTERNAL_PERMITS, true);
    private final Semaphore internalInits = new Semaphore(INTERNAL_PERMITS, true);

    @PreDestroy
    public void onDestroy() {
        threadedPool.shutdown();
    }

    @Async
    @EventListener
    public void handleEvent(InitVariablesEvent event) {
        try {
            threadedPool.putToQueue(event);
        } catch (Throwable th) {
            log.error("Error", th);
        }
    }

    public void intiVariables(InitVariablesEvent event) {
        // the permit is taken before the lock of the Task: a worker waiting for a permit holds no lock
        final Semaphore permits = isExternal(event.taskId) ? externalInits : internalInits;
        permits.acquireUninterruptibly();
        try {
            intiVariablesWithinCap(event);
        } finally {
            permits.release();
        }
    }

    /** Whether Task {@code taskId} runs an external Function - read CLASSIFY_PERMITS at a time; false for one not read. */
    private boolean isExternal(Long taskId) {
        classifying.acquireUninterruptibly();
        try {
            final TaskImpl task = taskRepository.findByIdReadOnly(taskId);
            return task != null && task.getTaskParamsYaml().task.context == EnumsApi.FunctionExecContext.external;
        }
        catch (Throwable th) {
            log.warn("179.400 task #{}: its kind wasn't read, it is initialized as an internal one: {}", taskId, th.getMessage());
            return false;
        }
        finally {
            classifying.release();
        }
    }

    private void intiVariablesWithinCap(InitVariablesEvent event) {
        try {
            TaskSyncService.getWithSyncVoid(event.taskId, () -> {
                // the context of the write is read here, before its transaction (SPRING-TX-RULES sec 1): the ExecContext's
                // params, the Task's state, the ctxs of its parents' lines and its next state. The Task's lock doesn't keep
                // the Task as read here: a writer can take that lock inside its own transaction and release it before its
                // commit (ExecContextGraftTxService.markLineSkippedTx) - the transaction checks the state again
                final ExecContextImpl ec = execContextCache.findById(event.execContextId, true);
                if (ec==null) {
                    return;
                }
                final TaskImpl task = taskRepository.findByIdReadOnly(event.taskId);
                if (task==null || task.execState!=EnumsApi.TaskExecState.INIT.value) {
                    return;
                }
                final TaskParamsYaml paramsYaml = task.getTaskParamsYaml();
                if (paramsYaml.task.init==null) {
                    return;
                }
                final List<String> allParentTaskContextIds = getAllParentTaskContextIds(task, paramsYaml.task.init.parentTaskIds, paramsYaml.task.taskContextId);
                taskVariableInitTxService.intiVariables(event, ec.getExecContextParamsYaml(), allParentTaskContextIds, paramsYaml.task.init.nextState);
            });
        } catch (CommonRollbackException e) {
            //
        } catch (VariableImmutabilityException e) {
            final String es = S.f("179.300 Variable immutability violation for task #%s: %s", event.taskId, e.getMessage());
            log.error(es);
            try {
                TaskSyncService.getWithSyncVoid(event.taskId,
                        () -> taskFinishingTxService.finishWithErrorWithTx(event.taskId, es, EnumsApi.TaskExecState.ERROR));
            } catch (Throwable th) {
                log.error("179.310 Failed to set task #{} to ERROR state after immutability violation", event.taskId, th);
            }
        } catch (TaskCreationException e) {
            log.error("179.320 Failed to init input variables for task #{}: {}", event.taskId, e.getMessage());
            try {
                TaskSyncService.getWithSyncVoid(event.taskId,
                        () -> taskFinishingTxService.finishWithErrorWithTx(event.taskId, e.getMessage()));
            } catch (Throwable th) {
                log.error("179.330 Failed to set task #{} to ERROR_WITH_RECOVERY state after input-variable init error", event.taskId, th);
            }
        }
    }

    @Nullable
    private List<String> getAllParentTaskContextIds(TaskImpl task, List<Long> parentTaskIds, String taskContextId) {
        // 041 Phase 10: the ancestors come from the segments - every line of the ExecContext (a paged read), as the whole
        // graph did: a join's ancestors span every line resolving into it. O(N) per initialization, as the graph walk was.
        // 076-ANALYSIS-SEGMENT-READS § 4.2: computed by ExecContextSegmentReadService.parentLineCtxs.
        // for every parent: its line's ctx ("179.240" when no line holds it) and the ctx of every ancestor's line
        final ExecContextSegmentReadService.ParentLineCtxs scope =
                execContextSegmentReadService.parentLineCtxs(task.execContextId, task.id, taskContextId, parentTaskIds);
        if (scope==null) {
            log.error("01.179.200 no segment for ExecContext #{}", task.execContextId);
            return null;
        }
        if (scope.missingParent()!=null) {
            throw new RuntimeException("179.240 vertex wasn't found for task #" + task.id);
        }
        Set<String> set = new HashSet<>(scope.ctxs());
        set.add(taskContextId);

        List<String> list = ContextUtils.sortSetAsTaskContextId(set);
        return list;
    }

    @Nullable
    ExecContextImpl resolveExecContext(Long taskId) {
        final Long execContextId = taskRepository.getExecContextId(taskId);
        if (execContextId==null) {
            return null;
        }
        return execContextCache.findById(execContextId, true);
    }

}
