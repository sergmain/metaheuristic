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

import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.api.data.task.TaskApiData;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class TaskTxService {

    private final TaskRepository taskRepository;
    private final ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextReferenceReadService referenceReadService;

    /**
     * 072 Phase 12 (2.2.10) - {@link #save(TaskImpl)} on behalf of ExecContext {@code writingExecContextId}: a record of
     * another ExecContext - a reference in {@code writingExecContextId} - is refused ({@code 01.965.010}).
     */
    public TaskImpl save(TaskImpl task, Long writingExecContextId) {
        if (task.id != null) {
            ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextMaterializeTxService.checkOwnRecord(writingExecContextId, task);
        }
        return save(task);
    }

    public TaskImpl save(TaskImpl task) {
        TxUtils.checkTxExists();

        task.setUpdatedOn( System.currentTimeMillis() );

        if (task.id==null) {
            final TaskImpl t = taskRepository.save(task);
            return t;
        }
        TaskSyncService.checkWriteLockPresent(task.id);
        return task;
    }

    /**
     * A Task for code which runs without a transaction (the caller asserts it with {@code TxUtils.checkTxNotExists()}, or it
     * is an entry point with no transaction: a REST or MCP handler, a scheduler, a queue thread). The read runs in its own
     * read-only transaction which always ends in rollback. {@code findById} goes through {@code EntityManager.find}, so the
     * TaskImpl second-level cache region is used - the JPQL {@link TaskRepository#findByIdReadOnly} runs its SQL every time.
     * The returned Task is detached.
     *
     * <p>Inside a caller's transaction use {@code taskRepository.findById(id)}: joined to the caller's transaction, this
     * method would mark it rollback-only - the caller's writes are rolled back and its commit throws
     * {@code UnexpectedRollbackException}.
     */
    @Nullable
    @Transactional(readOnly = true)
    public TaskImpl findByIdReadOnly(Long taskId) {
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        // 2026-12-07 experiment - the JPQL read of MH_TASK instead of the L2 cache. Was:
        // return taskRepository.findById(taskId).orElse(null);
        return taskRepository.findByIdReadOnly(taskId);
    }

    @Transactional(readOnly = true)
    public Map<Long, TaskApiData.TaskState> getExecStateOfTasks(Long execContextId) {
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        long mills = System.currentTimeMillis();
        List<Long> ids = taskRepository.findAllTaskIdsByExecContextId(execContextId);
        Map<Long, TaskApiData.TaskState> states = new HashMap<>(ids.size() + 1);
        if (ids.isEmpty()) {
            return states;
        }
        // 2026-12-06: read in chunks of ids (idChunks). Was: try (Stream<TaskImpl> stream = taskRepository.findByIds(ids)) {
        for (List<Long> chunk : idChunks(ids)) {
        try (Stream<TaskImpl> stream = taskRepository.findByIds(chunk)) {
            stream.forEach(t-> {
                // 072 Phase 13: the state built by toState(t), shared with getExecStateOfTasksThroughEntries
                TaskApiData.TaskState taskState = toState(t);
                states.put(taskState.taskId(), taskState);
                log.info("540.045 task #{}, execState={}, taskContextId='{}', processCode='{}'", t.id, t.execState, taskState.taskContextId(), taskState.processCode());
            });
        }
        }
        log.info("540.040 getExecStateOfTasks() with {} tasks was finished for {} mills", ids.size(), System.currentTimeMillis()-mills);
        return states;
    }

    /**
     * 072 Phase 13 - the state of every Task {@code execContextId} shows: its own records, as {@link #getExecStateOfTasks},
     * and in a copy by reference the records its reference entries name (another ExecContext's, terminal and read-only).
     * For a view of the ExecContext; reconciliation keeps {@link #getExecStateOfTasks} - it compares against the own records.
     */
    @Transactional(readOnly = true)
    public Map<Long, TaskApiData.TaskState> getExecStateOfTasksThroughEntries(Long execContextId) {
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        // 072 Phase 13 CT Green-1: was
        // return getExecStateOfTasks(execContextId);
        final Map<Long, TaskApiData.TaskState> states = getExecStateOfTasks(execContextId);
        final List<Long> references = referenceReadService.referenceTaskIds(execContextId).stream()
                .filter(id -> !states.containsKey(id)).toList();
        if (references.isEmpty()) {
            return states;
        }
        // 2026-12-06: in chunks of ids, as getExecStateOfTasks. Was: try (Stream<TaskImpl> stream = taskRepository.findByIds(references)) {
        for (List<Long> chunk : idChunks(references)) {
        try (Stream<TaskImpl> stream = taskRepository.findByIds(chunk)) {
            stream.forEach(t -> states.put(t.id, toState(t)));
        }
        }
        return states;
    }

    /**
     * The ids of one {@code findByIds} call, in their order: an {@code IN} list of every Task id of a large ExecContext is
     * refused by PostgreSQL's JDBC driver past 65,535 parameters (NRVV CRITERIA #13674, ExecContext 16334, 70,582 Tasks,
     * 2026-12-06: the reconciliation, the state page and the readiness check at start all failed).
     */
    public static List<List<Long>> idChunks(List<Long> ids) {
        final List<List<Long>> chunks = new java.util.ArrayList<>();
        for (int from = 0; from < ids.size(); from += MAX_IDS_PER_QUERY) {
            chunks.add(ids.subList(from, Math.min(from + MAX_IDS_PER_QUERY, ids.size())));
        }
        return chunks;
    }

    /** The most Task ids one {@code findByIds} call binds - well below PostgreSQL's 65,535 parameters. */
    public static final int MAX_IDS_PER_QUERY = 10_000;

    private static TaskApiData.TaskState toState(TaskImpl t) {
        long updatedOn = t.updatedOn!=null ? t.updatedOn : 0;
        TaskParamsYaml taskParamsYaml = t.getTaskParamsYaml();
        return new TaskApiData.TaskState(
            t.id, t.execState, updatedOn, taskParamsYaml.task.fromCache, taskParamsYaml.task.taskContextId, taskParamsYaml.task.processCode);
    }

    @Transactional
    public void updateAccessByProcessorOn(Long taskId) {
        taskRepository.updateAccessByProcessorOn(taskId, System.currentTimeMillis());
    }
}
