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

package ai.metaheuristic.ai.dispatcher.test.tx;

import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.dispatcher.batch.BatchCache;
import ai.metaheuristic.ai.dispatcher.beans.*;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.data.TaskData;
import ai.metaheuristic.ai.dispatcher.exec_context.*;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentStateTxService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentTxService;
import ai.metaheuristic.ai.dispatcher.function.FunctionCache;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeCache;
import ai.metaheuristic.commons.spi.DispatcherBlobStorage;
import ai.metaheuristic.ai.dispatcher.processor.ProcessorCache;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.LogDataRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeSyncService;
import ai.metaheuristic.ai.dispatcher.task.TaskResetTxService;
import ai.metaheuristic.ai.dispatcher.variable.VariableSyncService;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.exceptions.CommonRollbackException;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.OperationStatusRest;
import ai.metaheuristic.api.data.task.TaskApiData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.util.List;

/**
 * @author Serge
 * Date: 10/11/2020
 * Time: 5:29 AM
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class TxSupportForTestingService {

    private final Globals globals;
    private final VariableRepository variableRepository;
    private final ExecContextSegmentStateTxService segmentStateTxServiceForTest;
    private final ExecContextSegmentTxService segmentTxServiceForTest;
    private final VariableTxService variableTxService;
    private final ExecContextTaskProducingService execContextTaskProducingService;
    private final FunctionCache functionCache;
    private final DispatcherBlobStorage dispatcherBlobStorage;
    private final ProcessorCache processorCache;
    private final ExecContextCreatorService execContextCreatorService;
    private final BatchCache batchCache;
    private final ExecContextCache execContextCache;
    private final TaskResetTxService taskResetTxService;
    private final SourceCodeCache sourceCodeCache;
    private final LogDataRepository logDataRepository;
    private final ExecContextRepository execContextRepository;

    @Transactional
    public LogData saveLog(LogData logData) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        return logDataRepository.save(logData);
    }

    @Transactional
    public void deleteLog(Long id) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        logDataRepository.deleteById(id);
    }

    @Transactional(rollbackFor = CommonRollbackException.class)
    public ExecContextCreatorService.ExecContextCreationResult createExecContext(SourceCodeImpl sourceCode, ExecContextApiData.UserExecContext context) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        return SourceCodeSyncService.getWithSyncForCreation(sourceCode.id,
            () -> execContextCreatorService.createExecContext(sourceCode, context, null, new ExecContextData.ExecContextCreationInfo("For testing"), null));
    }

    @Transactional
    public void batchCacheDeleteById(Long batchId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        batchCache.deleteById(batchId);
    }

    @Transactional
    public ai.metaheuristic.ai.dispatcher.beans.Batch batchCacheSave(ai.metaheuristic.ai.dispatcher.beans.Batch batch) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        return batchCache.save(batch);
    }

    @Transactional
    public void execContextCacheDeleteById(Long execContextId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        execContextCache.deleteById(execContextId);
    }

    @Transactional
    public void saveProcessor(Processor processor) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        processorCache.save(processor);
    }

    @Transactional
    public void deleteFunctionById(@Nullable Long functionId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        if (functionId != null) {
            Function f = functionCache.findById(functionId);
            if (f!=null) {
                final Long variableBlobId = f.variableBlobId;
                functionCache.delete(functionId);
                if (variableBlobId!=null) {
                    dispatcherBlobStorage.deleteVariableData(variableBlobId);
                }
            }
        }
    }

    @Transactional
    public void storeOutputVariableWithTaskContextId(Long execContextId, String variableName, String variableData, String taskContextId, Long taskId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        Variable v = variableRepository.findByNameAndTaskContextIdAndExecContextId(variableName, taskContextId, execContextId);
        if (v==null || v.inited) {
            throw new IllegalStateException("(v==null || v.inited), variableName: " + variableName + ", taskContextId: " + taskContextId + ", execContextId: " + execContextId + ", v==null: " + (v==null) + (v!=null ? ", v.inited: " + v.inited + ", v.id: " + v.id : ""));
        }
        byte[] bytes = variableData.getBytes();
        Variable finalV = v;
        VariableSyncService.getWithSyncVoidForCreation(v.id, ()-> variableTxService.storeVariable(new ByteArrayInputStream(bytes), bytes.length, execContextId, taskId, finalV.id));

        v = variableRepository.findByNameAndTaskContextIdAndExecContextId(variableName, taskContextId, execContextId);
        if (v==null) {
            throw new IllegalStateException("(v==null)");
        }
        if (!v.inited) {
            throw new IllegalStateException("(!v.inited)");
        }
    }

    /**
     * Stores data for an output variable identified by its variable ID, bypassing
     * the (variableName, taskContextId) lookup. This is the right entry point for
     * outputs declared with {@code parentContext: true}, where the variable lives
     * in the parent task's context rather than the producing task's own context.
     * The task's {@code OutputVariable.id} is already resolved by the dispatcher
     * to the correct variable row, so the test scaffold can use it directly.
     */
    @Transactional
    public void storeOutputVariableById(Long execContextId, Long variableId, String variableData, Long taskId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        Variable v = variableRepository.findById(variableId).orElse(null);
        if (v==null || v.inited) {
            throw new IllegalStateException("(v==null || v.inited), variableId: " + variableId + ", v==null: " + (v==null) + (v!=null ? ", v.inited: " + v.inited : ""));
        }
        byte[] bytes = variableData.getBytes();
        VariableSyncService.getWithSyncVoidForCreation(variableId, ()-> variableTxService.storeVariable(new ByteArrayInputStream(bytes), bytes.length, execContextId, taskId, variableId));

        v = variableRepository.findById(variableId).orElse(null);
        if (v==null) {
            throw new IllegalStateException("(v==null)");
        }
        if (!v.inited) {
            throw new IllegalStateException("(!v.inited)");
        }
    }

    // 041 Phase 21: updateTaskExecState / updateGraphWithResettingAllChildrenTasksWithTx / setStateForAllChildrenTasksInternal
    // drove the whole-ExecContext graph and task-state record, which are gone; states change through the segments

    /**
     * 041 Phase 21: the counterpart of the removed {@code updateTaskExecState(dac, taskStateId, ...)} - the Task's state
     * (and its SKIPPED closure) written into the ExecContext's segments. The caller holds the ExecContext's graph and
     * task-state locks, as for every segment state write.
     */
    @Transactional
    public ExecContextOperationStatusWithTaskList updateTaskExecStateInSegments(Long execContextId, Long taskId, EnumsApi.TaskExecState execState, String taskContextId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        return segmentStateTxServiceForTest.updateTaskExecStates(execContextId, List.of(new TaskData.TaskWithStateAndTaskContextId(taskId, execState, taskContextId)));
    }

    @Transactional
    public void deleteVariableByName(String name) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        variableRepository.deleteByName(name);
    }

    @Transactional
    public Void deleteByExecContextId(Long execContextId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        variableRepository.deleteByExecContextId(execContextId);
        return null;
    }


    @Transactional
    public void produceAndStartAllTasks(SourceCodeImpl sourceCode, Long execContextId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        ExecContextImpl execContext = execContextCache.findById(execContextId);
        if (execContext==null) {
            throw new IllegalStateException("Need better solution for this state");
        }
        execContextTaskProducingService.produceAndStartAllTasks(sourceCode, execContext);
        execContextCache.save(execContext);
    }

    /**
     * Only for testing.
     * Produces all tasks for the ExecContext but, unlike {@link #produceAndStartAllTasks},
     * deliberately leaves the ExecContext in STOPPED (NOT STARTED) within the SAME transaction:
     * produceAndStartAllTasks() flips the state to STARTED and saves, and we immediately flip it
     * back to STOPPED and save again here, so the committed state is never STARTED. A non-STARTED
     * ExecContext is invisible to ExecContextTaskAssigningTopLevelService.findAllStartedIds(), so its
     * freshly produced CHECK_CACHE task can never be advanced by the async allocator/cache-checker.
     * This lets a focused cache test hold a task in CHECK_CACHE deterministically, without the
     * TaskCheckCachingService.disableCacheChecking kill-switch.
     */
    @Transactional
    public void produceTasksWithoutStarting(SourceCodeImpl sourceCode, Long execContextId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        ExecContextImpl execContext = execContextCache.findById(execContextId);
        if (execContext==null) {
            throw new IllegalStateException("Need better solution for this state");
        }
        execContextTaskProducingService.produceAndStartAllTasks(sourceCode, execContext);
        execContext.setState(EnumsApi.ExecContextState.STOPPED.code);
        execContextCache.save(execContext);
    }

    /**
     * Only for testing - inject a first-class v6 group into an EC's stored params so a by-name
     * {@link ai.metaheuristic.ai.dispatcher.exec_context_graph.ExecContextGraftService#attachGroup}
     * can resolve it (until the Phase 6 grammar authors groups, tests populate a group here). The
     * caller MUST hold the EC write lock (this method calls execContextCache.save).
     */
    @Transactional
    public void addGroupToExecContextParams(Long execContextId, ExecContextParams.Group group) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        ExecContextImpl execContext = execContextCache.findById(execContextId);
        if (execContext==null) {
            throw new IllegalStateException("execContext #" + execContextId + " not found");
        }
        ExecContextParams ecpy = execContext.getExecContextParamsYaml();
        ecpy.groups.add(group);
        execContext.updateParams(ecpy);
        execContextCache.save(execContext);
    }

    /**
     * Only for testing
     */
    @Transactional
    public void toStarted(Long execContextId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        ExecContextSyncService.checkWriteLockPresent(execContextId);
        TxUtils.checkTxExists();
        ExecContextSyncService.checkWriteLockPresent(execContextId);
        ExecContextImpl execContext = execContextCache.findById(execContextId);
        if (execContext==null) {
            return;
        }
        execContext.setState(EnumsApi.ExecContextState.STARTED.code);
        execContextCache.save(execContext);
    }

    /**
     * Only for testing
     */
    @Transactional
    public void toFinished(Long execContextId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        ExecContextSyncService.checkWriteLockPresent(execContextId);
        TxUtils.checkTxExists();
        ExecContextImpl execContext = execContextCache.findById(execContextId);
        if (execContext==null) {
            return;
        }
        execContext.setState(EnumsApi.ExecContextState.FINISHED.code);
        execContextCache.save(execContext);
    }

    @Transactional
    public OperationStatusRest addTasksToGraphWithTx(Long execContextId, List<Long> parentTaskIds, List<TaskApiData.TaskWithContext> taskIds) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        return addTasksToGraph(execContextId, parentTaskIds, taskIds, EnumsApi.TaskExecState.NONE);
    }

    @Transactional
    public OperationStatusRest addTasksToGraphWithTx(Long execContextId, List<Long> parentTaskIds, List<TaskApiData.TaskWithContext> taskIds, EnumsApi.TaskExecState initialState) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        return addTasksToGraph(execContextId, parentTaskIds, taskIds, initialState);
    }

    private OperationStatusRest addTasksToGraph(Long execContextId, List<Long> parentTaskIds, List<TaskApiData.TaskWithContext> taskIds, EnumsApi.TaskExecState initialState) {
        TxUtils.checkTxExists();

        // only that the ExecContext exists - nothing of it is read inside this transaction
        if (execContextRepository.findIdById(execContextId)==null) {
            return OperationStatusRest.OPERATION_STATUS_OK;
        }
        ExecContextSyncService.checkWriteLockPresent(execContextId);
        // 041 Phase 21: the whole-ExecContext graph is gone; Tasks join an ExecContext through its segments
        // (ExecContextSegmentTxService), so adding them to a graph by hand has no counterpart
        // 041 Phase 22: the counterpart is the production writer itself - a Task with no parent starts the root line, a
        // Task at a ctx that has a line follows that line's tail (other parents: tails of lines joining it), a Task at a
        // new ctx starts a line forked from its single parent, in the segment of that parent's line
        segmentTxServiceForTest.addTasks(execContextId, parentTaskIds, taskIds, initialState, null, null,
                ExecContextSegmentTxService.SegmentStart.ENCLOSING);
        return OperationStatusRest.OPERATION_STATUS_OK;
    }

    @Transactional
    public void deleteSourceCodeById(Long sourceCodeId) {
        sourceCodeCache.deleteById(sourceCodeId);
    }

    /**
     * Reset the specified task and all its descendants to NONE, change ExecContext from FINISHED to STARTED.
     * Only for testing — delegates to TaskResetTxService.
     */
    @Transactional
    public void resetTaskAndDescendants(Long execContextId, Long taskId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        taskResetTxService.resetTaskAndExecContext(execContextId, taskId);
    }

    @Transactional
    public Long createExecContextForVariableStateTest() {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        // 041 Phase 21: no whole-ExecContext variable-state record any more
        ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl ec = new ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl();
        ec.sourceCodeId = 1L;
        ec.companyId = 1L;
        ec.accountId = 1L;
        ec.createdOn = System.currentTimeMillis();
        ec.state = ai.metaheuristic.api.EnumsApi.ExecContextState.STARTED.code;
        ec.setParams("{\"version\":1,\"processes\":[],\"variables\":{\"inline\":{},\"inputs\":[],\"outputs\":[]}}");
        ec = execContextCache.save(ec);

        return ec.id;
    }

    @Transactional
    public void deleteExecContextForVariableStateTest(Long execContextId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl ec = execContextCache.findById(execContextId);
        if (ec != null) {
            variableRepository.deleteByExecContextId(execContextId);
            execContextCache.deleteById(execContextId);
        }
    }

    @Transactional
    public ai.metaheuristic.ai.dispatcher.beans.Variable createInitializedVariable(String name, Long execContextId, String taskContextId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        byte[] data = "test-data".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return variableTxService.createInitializedTx(
                new java.io.ByteArrayInputStream(data), data.length, name, null,
                execContextId, taskContextId, ai.metaheuristic.api.EnumsApi.VariableType.text);
    }

    @Transactional
    public ai.metaheuristic.ai.dispatcher.beans.Variable findVariableInAllInternalContexts(String name, String taskContextId, Long execContextId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        return variableTxService.findVariableInAllInternalContexts(name, taskContextId, execContextId);
    }

    @Transactional
    public void deleteVariable(Long variableId) {
        if (!globals.testing) {
            throw new IllegalStateException("Only for testing");
        }
        variableRepository.deleteById(variableId);
    }

}
