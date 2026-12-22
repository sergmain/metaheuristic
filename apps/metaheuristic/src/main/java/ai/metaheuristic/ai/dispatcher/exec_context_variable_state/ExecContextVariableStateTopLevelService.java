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

package ai.metaheuristic.ai.dispatcher.exec_context_variable_state;

import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.event.events.InputVariablesInitedEvent;
import ai.metaheuristic.ai.dispatcher.event.events.TaskCreatedEvent;
import ai.metaheuristic.ai.dispatcher.event.events.VariableUploadedEvent;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentVariableStateTxService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks;
import ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part;
import ai.metaheuristic.ai.shutdown.ShutdownInterface;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * @author Serge
 * Date: 3/20/2021
 * Time: 1:03 AM
 *
 * <p>041-EXEC-CONTEXT-SEGMENTS-PLAN, Phase 9: the flushed entries go into segments
 * ({@link ExecContextSegmentVariableStateTxService}), under the ExecContext's task-state lock - the lock every other
 * writer of a segment holds - instead of the variable-state lock. A flush holds no other lock, so taking it adds no
 * lock order. Write entries only through the flush: a caller already holding a Task or ExecContext lock must enqueue
 * ({@link #registerVariableState}) rather than write.
 *
 * <p>076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 7 (decision 2.3.11): no ExecContext-keyed lock any more - a flush groups its
 * events by the variable-state record of each event's Task's segment and writes each group in its own transaction under
 * that record's lock only; no graph or task-state lock is taken. Error code prefix: {@code 01.934.}
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ExecContextVariableStateTopLevelService implements ShutdownInterface {

    private final ExecContextCache execContextCache;
    private final ExecContextSegmentVariableStateTxService segmentVariableStateTxService;
    // 076 Phase 7: the variable-state record of each event's Task's segment
    private final ExecContextSegmentReadService segmentReadService;

    private static Map<Long, List<ExecContextApiData.VariableState>> taskCreatedEvents = new HashMap<>();
    private static Map<Long, List<VariableUploadedEvent>> variableUploadedEvents = new HashMap<>();

    private final ReentrantReadWriteLock taskLock = new ReentrantReadWriteLock();
    private final ReentrantReadWriteLock.WriteLock taskWriteLock = taskLock.writeLock();

    private final ReentrantReadWriteLock varLock = new ReentrantReadWriteLock();
    private final ReentrantReadWriteLock.WriteLock varWriteLock = varLock.writeLock();

    public void registerCreatedTask(TaskCreatedEvent event) {
        if (isShutdown()) {
            return;
        }
        taskWriteLock.lock();
        try {
            taskCreatedEvents.computeIfAbsent(event.taskVariablesInfo.execContextId, k -> new ArrayList<>()).add(event.taskVariablesInfo);
        } finally {
            taskWriteLock.unlock();
        }
    }

    public void registerVariableState(VariableUploadedEvent event) {
        if (isShutdown()) {
            return;
        }
        varWriteLock.lock();
        try {
            variableUploadedEvents.computeIfAbsent(event.execContextId, k -> new ArrayList<>()).add(event);
        } finally {
            varWriteLock.unlock();
        }
    }

    private static Map<Long, List<InputVariablesInitedEvent>> inputVariablesInitedEvents = new HashMap<>();

    private final ReentrantReadWriteLock inputVarLock = new ReentrantReadWriteLock();
    private final ReentrantReadWriteLock.WriteLock inputVarWriteLock = inputVarLock.writeLock();

    public void updateInputVariableStates(InputVariablesInitedEvent event) {
        if (isShutdown()) {
            return;
        }
        inputVarWriteLock.lock();
        try {
            inputVariablesInitedEvents.computeIfAbsent(event.execContextId, k -> new ArrayList<>()).add(event);
        } finally {
            inputVarWriteLock.unlock();
        }
    }

    public void processFlushing() {
        if (isShutdown()) {
            return;
        }
        processFlushingTaskCreatedEvents();
        processFlushingVariableUploadedEvents();
        processFlushingInputVariablesInitedEvents();
    }

    private void processFlushingVariableUploadedEvents() {
        Map<Long, List<VariableUploadedEvent>> variableUploadedEventsTemp;
        varWriteLock.lock();
        try {
            if (variableUploadedEvents.isEmpty()) {
                return;
            }
            variableUploadedEventsTemp = variableUploadedEvents;
            variableUploadedEvents = new HashMap<>();
        } finally {
            varWriteLock.unlock();
        }
        processVariableStates(variableUploadedEventsTemp);
        for (Map.Entry<Long, List<VariableUploadedEvent>> entry : variableUploadedEventsTemp.entrySet()) {
            entry.getValue().clear();
        }
        variableUploadedEventsTemp.clear();
    }

    private void processFlushingInputVariablesInitedEvents() {
        Map<Long, List<InputVariablesInitedEvent>> eventsTemp;
        inputVarWriteLock.lock();
        try {
            if (inputVariablesInitedEvents.isEmpty()) {
                return;
            }
            eventsTemp = inputVariablesInitedEvents;
            inputVariablesInitedEvents = new HashMap<>();
        } finally {
            inputVarWriteLock.unlock();
        }
        for (Map.Entry<Long, List<InputVariablesInitedEvent>> entry : eventsTemp.entrySet()) {
            // 041 Phase 9: into segments, under the task-state lock
            Long execContextTaskStateId = getExecContextTaskStateId(entry.getKey());
            if (execContextTaskStateId == null) {
                continue;
            }
            // 076 Phase 7: per variable-state record (2.3.11). Was: ExecContextTaskStateSyncService.getWithSyncVoid(execContextTaskStateId, ...)
            writePerRecord(entry.getKey(), entry.getValue(), e -> e.taskId, segmentVariableStateTxService::updateInputVariableStates);
        }
        for (Map.Entry<Long, List<InputVariablesInitedEvent>> entry : eventsTemp.entrySet()) {
            entry.getValue().clear();
        }
        eventsTemp.clear();
    }

    private void processFlushingTaskCreatedEvents() {
        Map<Long, List<ExecContextApiData.VariableState>> taskCreatedEventsTemp;
        taskWriteLock.lock();
        try {
            if (taskCreatedEvents.isEmpty()) {
                return;
            }
            taskCreatedEventsTemp = taskCreatedEvents;
            taskCreatedEvents = new HashMap<>();
        } finally {
            taskWriteLock.unlock();
        }
        processCreatedTasks(taskCreatedEventsTemp);
        for (Map.Entry<Long, List<ExecContextApiData.VariableState>> entry : taskCreatedEventsTemp.entrySet()) {
            entry.getValue().clear();
        }
        taskCreatedEventsTemp.clear();
    }

    private void processCreatedTasks(Map<Long, List<ExecContextApiData.VariableState>> taskCreatedEvents) {
        for (Map.Entry<Long, List<ExecContextApiData.VariableState>> entry : taskCreatedEvents.entrySet()) {
            // 041 Phase 9: into segments, under the task-state lock
            Long execContextTaskStateId = getExecContextTaskStateId(entry.getKey());
            if (execContextTaskStateId == null) {
                return;
            }
            // 076 Phase 7: per variable-state record (2.3.11). Was: ExecContextTaskStateSyncService.getWithSyncVoid(execContextTaskStateId, ...)
            writePerRecord(entry.getKey(), entry.getValue(), e -> e.taskId, segmentVariableStateTxService::registerCreatedTasks);
        }
    }

    private void processVariableStates(Map<Long, List<VariableUploadedEvent>> events) {
        for (Map.Entry<Long, List<VariableUploadedEvent>> entry : events.entrySet()) {
            Long execContextVariableStateId = getExecContextVariableStateId(entry.getKey());
            if (execContextVariableStateId == null) {
                return;
            }
            registerVariableStateInternal(entry.getKey(), entry.getValue(), execContextVariableStateId);
        }
    }

    public void registerVariableStateInternal(Long execContextId, List<VariableUploadedEvent> event, Long execContextVariableStateId) {
        // 041 Phase 9: into segments, under the task-state lock; execContextVariableStateId is no longer used for locking
        final Long execContextTaskStateId = getExecContextTaskStateId(execContextId);
        if (execContextTaskStateId == null) {
            return;
        }
        // 076 Phase 7: per variable-state record (2.3.11). Was: ExecContextTaskStateSyncService.getWithSyncVoid(execContextTaskStateId, ...)
        writePerRecord(execContextId, event, e -> e.taskId,
                (ecId, group) -> registerVariableStateInternal(ecId, execContextVariableStateId, group));
    }

    /**
     * 076 Phase 7 (decision 2.3.11): writes {@code events} grouped by the variable-state record of each event's Task's
     * segment, each group in its own transaction under that record's lock only. The events of a Task that no segment holds
     * any more (its line was removed) are dropped.
     */
    private <E> void writePerRecord(Long execContextId, List<E> events, java.util.function.Function<E, Long> taskIdOf,
                                    java.util.function.BiConsumer<Long, List<E>> write) {
        final Map<Long, Long> recordOfTask = segmentReadService.recordIdOfTasks(execContextId,
                events.stream().map(taskIdOf).distinct().toList(), Part.VARIABLE_STATE);
        final Map<Long, List<E>> groups = new java.util.TreeMap<>();
        for (E e : events) {
            final Long recordId = recordOfTask.get(taskIdOf.apply(e));
            if (recordId == null) {
                log.warn("01.934.010 no segment holds Task #{} of ExecContext #{} - its variable-state event is dropped", taskIdOf.apply(e), execContextId);
                continue;
            }
            groups.computeIfAbsent(recordId, k -> new ArrayList<>()).add(e);
        }
        groups.forEach((recordId, group) -> SegmentLocks.withLocksVoid(Map.of(Part.VARIABLE_STATE, List.of(recordId)),
                () -> write.accept(execContextId, group)));
    }

    @Nullable
    private Long getExecContextVariableStateId(Long execContextId) {
        ExecContextImpl execContext = execContextCache.findById(execContextId, true);
        if (execContext==null) {
            return null;
        }
        // 041 Phase 21: the locks are keyed by the ExecContext id; null still means "no such ExecContext"
        return execContext.id;
    }

    @Nullable
    private Long getExecContextTaskStateId(Long execContextId) {
        ExecContextImpl execContext = execContextCache.findById(execContextId, true);
        if (execContext==null) {
            return null;
        }
        // 041 Phase 21: the locks are keyed by the ExecContext id; null still means "no such ExecContext"
        return execContext.id;
    }

    // this method is here to work around some strange situation
    // about calling transactional method from lambda
    private void registerVariableStateInternal(Long execContextId, Long execContextVariableStateId, List<VariableUploadedEvent> event) {
        // 041 Phase 9: the producing Tasks' entries in their segments
        segmentVariableStateTxService.registerVariableStates(execContextId, event);
    }



    private volatile boolean shutdown = false;

    @Override
    public boolean isShutdown() {
        return shutdown;
    }

    /**
     * Reset all JVM-static event-accumulator maps and stop accepting new events.
     *
     * <p>These maps are keyed by {@code execContextId}, but execContextIds reset
     * to 1 in fresh per-test-class H2 files. Without this reset, events from
     * the previous test class's execContextId=1 leak into the next test class's
     * execContextId=1 during {@link org.springframework.test.annotation.DirtiesContext}
     * rebuilds, causing {@code findVariableInAllInternalContexts} to resolve
     * variable names to stale variableIds.
     *
     * <p>Wired through the {@link ai.metaheuristic.ai.shutdown.ShutdownService}
     * {@code @PreDestroy} hook (auto-discovered via the
     * {@link ShutdownInterface} marker).
     */
    @Override
    public void shutdown() {
        shutdown = true;
        taskWriteLock.lock();
        try {
            var temp = taskCreatedEvents;
            taskCreatedEvents = new HashMap<>();
            temp.clear();
        } finally {
            taskWriteLock.unlock();
        }
        varWriteLock.lock();
        try {
            var temp = taskCreatedEvents;
            variableUploadedEvents = new HashMap<>();
            temp.clear();
        } finally {
            varWriteLock.unlock();
        }
        inputVarWriteLock.lock();
        try {
            var temp = taskCreatedEvents;
            inputVariablesInitedEvents = new HashMap<>();
            temp.clear();
        } finally {
            inputVarWriteLock.unlock();
        }
    }
}
