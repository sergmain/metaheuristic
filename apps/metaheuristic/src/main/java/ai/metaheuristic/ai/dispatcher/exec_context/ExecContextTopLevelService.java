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

package ai.metaheuristic.ai.dispatcher.exec_context;

import ai.metaheuristic.ai.dispatcher.beans.CacheProcess;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.SourceCodeImpl;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.data.CacheData;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.dispatcher_params.DispatcherParamsTopLevelService;
import ai.metaheuristic.ai.dispatcher.event.events.DeleteExecContextEvent;
import ai.metaheuristic.ai.dispatcher.event.events.DeleteExecContextInListEvent;
import ai.metaheuristic.ai.dispatcher.event.events.UpdateExecContextStatusEvent;
import ai.metaheuristic.ai.shutdown.ShutdownInterface;
import ai.metaheuristic.commons.utils.threads.MultiTenantedQueue;
import java.time.Duration;
import ai.metaheuristic.ai.dispatcher.repositories.CacheProcessRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeCache;
import ai.metaheuristic.ai.dispatcher.task.TaskCheckCachingService;
import ai.metaheuristic.ai.dispatcher.task.TaskCheckCachingTxService;
import ai.metaheuristic.ai.dispatcher.task.TaskSyncService;
import ai.metaheuristic.ai.yaml.communication.processor.ProcessorCommParamsYaml;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.OperationStatusRest;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.api.data.source_code.SourceCodeApiData;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.account.UserContext;
import ai.metaheuristic.commons.exceptions.CommonRollbackException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * <p>Error code prefix: {@code 01.210.} (unique to this class).
 *
 * @author Serge
 * Date: 7/4/2019
 * Time: 3:56 PM
 */
@SuppressWarnings("DuplicatedCode")
@Slf4j
@Profile("dispatcher")
@Service
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ExecContextTopLevelService implements ShutdownInterface {

    public static final String ERROR = "<Error>";
    private final ExecContextTxService execContextTxService;
    private final ExecContextRepository execContextRepository;
    private final ExecContextFSM execContextFSM;
    private final ExecContextCache execContextCache;
    private final TaskRepository taskRepository;
    private final ExecContextReconciliationTopLevelService execContextReconciliationTopLevelService;
    private final DispatcherParamsTopLevelService dispatcherParamsTopLevelService;
    private final TaskCheckCachingService taskCheckCachingTopLevelService;
    private final CacheProcessRepository cacheProcessRepository;
    private final TaskCheckCachingTxService taskCheckCachingTxService;
    private final SourceCodeCache sourceCodeCache;

    // the sink of UpdateExecContextStatusEvent, keyed by execContextId: one ExecContext is reconciled by one thread at a time,
    // and a request for an ExecContext that is already waiting in the queue is dropped (checkForDouble)
    private final MultiTenantedQueue<Long, UpdateExecContextStatusEvent> updateExecContextStatusMTQ =
            new MultiTenantedQueue<>(100, Duration.ZERO, true, "UpdateExecContextStatus-",
                    event -> {
                        try {
                            updateExecContextStatus(event.execContextId);
                        } catch (CommonRollbackException e) {
                            // a rollback signal, not a failure - swallowed, as ExecContextSchedulerService.updateExecContextStatuses()
                            // did when it called updateExecContextStatus() directly; the MTQ would log it as an error
                        }
                    });

    private volatile boolean shutdown = false;

    @Override
    public boolean isShutdown() {
        return shutdown;
    }

    @Override
    public void shutdown() {
        shutdown = true;
        updateExecContextStatusMTQ.shutdown();
    }

    private static boolean isManagerRole(String role) {
        return switch (role) {
            case "ROLE_MAIN_ADMIN", "ROLE_ADMIN", "ROLE_DATA", "MANAGER", "OPERATOR" -> true;
            default -> false;
        };
    }

    public ExecContextApiData.ExecContextStateResult getExecContextState(Long sourceCodeId, Long execContextId, @Nullable String versions, Authentication authentication) {
        // version-based caching: check if state has changed since the last poll
        ExecContextImpl ec = execContextCache.findById(execContextId, true);
        if (ec==null) {
            ExecContextApiData.RawExecContextStateResult resultWithError = new ExecContextApiData.RawExecContextStateResult("705.220 Can't find execContext for Id " + execContextId);
            return new ExecContextApiData.ExecContextStateResult(resultWithError.getErrorMessagesAsList());
        }

        String currentVersions = execContextTxService.getCompositeVersions(ec);
        if (versions != null && versions.equals(currentVersions)) {
            ExecContextApiData.ExecContextStateResult theSameResult = new ExecContextApiData.ExecContextStateResult();
            theSameResult.theSame = true;
            theSameResult.versions = currentVersions;
            return theSameResult;
        }

        ExecContextApiData.RawExecContextStateResult raw = execContextTxService.getRawExecContextState(sourceCodeId, ec);
        if (raw.isErrorMessages()) {
            return new ExecContextApiData.ExecContextStateResult(raw.getErrorMessagesAsList());
        }
        boolean managerRole = authentication.getAuthorities().stream().anyMatch(o -> isManagerRole(o.getAuthority()));
        ExecContextApiData.ExecContextStateResult r = ExecContextUtils.getExecContextStateResult(execContextId, raw, managerRole);

        // populate ExecContext's own state name so the UI has an initial value
        // before any signal-bus EXEC_CONTEXT signal arrives (or if the last signal has been evicted)
        r.execState = EnumsApi.ExecContextState.toState(ec.state).name();

        // populate versions for the next poll
        r.versions = currentVersions;

        // we'll calculate an info only for rootExecContext
        if (ec.rootExecContextId==null) {
            r.taskStateInfos = getTaskStateInfos(execContextId);
        }
        return r;
    }

    private ExecContextApiData.TaskStateInfos getTaskStateInfos(Long execContextId) {
        ExecContextApiData.TaskStateInfos stateInfos = new ExecContextApiData.TaskStateInfos();
        List<Object[]> states = taskRepository.getTaskExecStates(execContextId);
        for (Object[] obj : states) {
            int execState = ((Number) obj[0]).intValue();
            int count = ((Number) obj[1]).intValue();
            stateInfos.taskInfos.add(new ExecContextApiData.TaskStateInfo(EnumsApi.TaskExecState.from(execState), count));
        }
        stateInfos.taskInfos.sort(Comparator.comparingInt(o -> o.execState.value));
        stateInfos.totalTasks = stateInfos.taskInfos.stream().mapToInt(o->o.count).sum();

        List<Object[]> simpleTaskInfos = taskRepository.getSimpleTaskInfos(execContextId);
        List<Long> longRunningIds = dispatcherParamsTopLevelService.getLongRunningTaskIds();

        // https://stackoverflow.com/questions/31657036/getting-object-with-max-date-property-from-list-of-objects-java-8/31657274#31657274
        Object[] obj = simpleTaskInfos.stream()
                .filter(o-> o[2]!=null && EnumsApi.TaskExecState.isFinishedState(((Number) o[1]).intValue()) && !longRunningIds.contains(((Number) o[0]).longValue()))
                .max(Comparator.comparing(o-> ((Number) o[2]).longValue()))
                .orElse(null);

        long countRunning = simpleTaskInfos.stream()
                .filter(o-> EnumsApi.TaskExecState.IN_PROGRESS.value==((Number) o[1]).intValue() && !longRunningIds.contains(((Number) o[0]).longValue()))
                .count();

        //noinspection UnnecessaryLocalVariable
        ExecContextApiData.NonLongRunning nonLongRunning = new ExecContextApiData.NonLongRunning( obj!=null ? ((Number)obj[2]).longValue() : null, (int) countRunning);
        stateInfos.nonLongRunning = nonLongRunning;

        return stateInfos;
    }

    public List<Long> storeAllConsoleResults(List<ProcessorCommParamsYaml.ReportTaskProcessingResult.SimpleTaskExecResult> results) {
        List<Long> ids = new ArrayList<>();
        for (ProcessorCommParamsYaml.ReportTaskProcessingResult.SimpleTaskExecResult result : results) {
            Long taskId = storeExecResult(result);
            if (taskId != null) {
                ids.add(taskId);
            }
        }
        return ids;
    }

    /**
     * A read outside any transaction: the ExecContext is read detached, the SourceCode from its repository.
     */
    public SourceCodeApiData.ExecContextResult getExecContextExtended(Long execContextId) {
        ExecContextImpl execContext = execContextCache.findById(execContextId, true);
        if (execContext == null) {
            return new SourceCodeApiData.ExecContextResult("01.210.500 execContext wasn't found, execContextId: " + execContextId);
        }
        SourceCodeImpl sourceCode = sourceCodeCache.findById(execContext.getSourceCodeId());
        if (sourceCode == null) {
            return new SourceCodeApiData.ExecContextResult("01.210.510 sourceCode wasn't found, sourceCodeId: " + execContext.getSourceCodeId());
        }
        SourceCodeApiData.ExecContextResult result = new SourceCodeApiData.ExecContextResult(sourceCode, execContext);

        if (!result.sourceCode.getId().equals(result.execContext.getSourceCodeId())) {
            ExecContextSyncService.getWithSyncVoid(execContextId,
                    () -> execContextTxService.changeValidStatus(execContextId, false));
            return new SourceCodeApiData.ExecContextResult("210.030 sourceCodeId doesn't match to execContext.sourceCodeId, " +
                    "sourceCodeId: " + result.execContext.getSourceCodeId() + ", execContext.sourceCodeId: " + result.execContext.getSourceCodeId());
        }
        return result;
    }

    /**
     * A read outside any transaction: the ExecContext is read detached.
     */
    public SourceCodeApiData.ExecContextForDeletion getExecContextExtendedForDeletion(Long execContextId, UserContext context) {
        ExecContextImpl execContext = execContextCache.findById(execContextId, true);
        if (execContext == null) {
            return new SourceCodeApiData.ExecContextForDeletion("01.210.520 execContext wasn't found, execContextId: " + execContextId);
        }
        ExecContextParams ecpy = execContext.getExecContextParamsYaml();
        return new SourceCodeApiData.ExecContextForDeletion(execContext.sourceCodeId, execContext.id, ecpy.sourceCodeUid, EnumsApi.ExecContextState.from(execContext.state));
    }

    public OperationStatusRest changeExecContextState(String state, Long execContextId, UserContext context) {
        EnumsApi.ExecContextState execState = EnumsApi.ExecContextState.from(state.toUpperCase());
        if (execState == EnumsApi.ExecContextState.UNKNOWN) {
            return new OperationStatusRest(EnumsApi.OperationStatus.ERROR, "210.060 Unknown exec state, state: " + state);
        }
        if (execState!= EnumsApi.ExecContextState.STARTED && execState!= EnumsApi.ExecContextState.STOPPED) {
            return new OperationStatusRest(EnumsApi.OperationStatus.ERROR, "210.090 execContext state can be only STARTED or STOPPED, requested state: " + state);
        }
        ExecContextImpl ec = execContextCache.findById(execContextId, true);
        if (ec==null) {
            return new OperationStatusRest(EnumsApi.OperationStatus.ERROR, "210.120 ExecContext #" + execContextId +" wasn't found");
        }
        List<Long> execContextIds = execContextRepository.findAllRelatedExecContextIds(execContextId);
        execContextIds.add(execContextId);
        for (Long contextId : execContextIds) {
            ExecContextImpl ecLoop = execContextCache.findById(contextId, true);
            if (ecLoop==null) {
                continue;
            }
            EnumsApi.ExecContextState execContextState = EnumsApi.ExecContextState.fromCode(ecLoop.state);
            if (execContextState!= EnumsApi.ExecContextState.STARTED && execContextState!= EnumsApi.ExecContextState.STOPPED) {
                continue;
            }
            OperationStatusRest status = ExecContextSyncService.getWithSync(contextId,
                    () -> execContextFSM.changeExecContextStateWithTx(execState, contextId, context.getCompanyId()));
            if (status.status== EnumsApi.OperationStatus.ERROR) {
                return status;
            }
        }
        // plan 078 Phase 4 (decision 8): a root's descendants share its rootExecContextId and were changed above; those of an
        // ExecContext that isn't a root are its children, down the tree
        if (ec.rootExecContextId != null) {
            return passToChildren(execContextId, execState, context.getCompanyId());
        }
        return OperationStatusRest.OPERATION_STATUS_OK;
    }

    public OperationStatusRest execContextTargetState(Long execContextId, EnumsApi.ExecContextState execState, Long companyUniqueId) {
        final OperationStatusRest status = ExecContextSyncService.getWithSync(execContextId,
                () -> execContextFSM.changeExecContextStateWithTx(execState, execContextId, companyUniqueId));
        if (status.status != EnumsApi.OperationStatus.OK) {
            return status;
        }
        return passToChildren(execContextId, execState, companyUniqueId);
    }

    /**
     * Plan 078 Phase 4 (decision 8): STOPPED or STARTED of a parent passes to every child ExecContext, down the tree. A child
     * is an ExecContext whose parent ({@code ExecContextGraph.parentExecContextId}) is the parent, whatever created it -
     * {@code mh.exec-source-code}, or a caller that doesn't register it as long-running, as NRVV's capability step does. Only
     * a child that is STARTED or STOPPED changes - read under its own lock, so a child that has finished is never started
     * again. One ExecContext's lock at a time, never nested: the parent's lock is released before its children are changed.
     */
    private OperationStatusRest passToChildren(Long parentId, EnumsApi.ExecContextState execState, Long companyUniqueId) {
        if (execState != EnumsApi.ExecContextState.STARTED && execState != EnumsApi.ExecContextState.STOPPED) {
            return OperationStatusRest.OPERATION_STATUS_OK;
        }
        return passDown(parentId, childrenByParent(parentId), new HashSet<>(), execState, companyUniqueId);
    }

    private OperationStatusRest passDown(Long parentId, Map<Long, List<Long>> children, Set<Long> passed,
                                         EnumsApi.ExecContextState execState, Long companyUniqueId) {
        for (Long childId : children.getOrDefault(parentId, List.of())) {
            if (!passed.add(childId)) {
                continue;
            }
            final OperationStatusRest status = ExecContextSyncService.getWithSync(childId, () -> {
                final ExecContextImpl child = execContextCache.findById(childId, true);
                if (child == null) {
                    return OperationStatusRest.OPERATION_STATUS_OK;
                }
                final EnumsApi.ExecContextState state = EnumsApi.ExecContextState.fromCode(child.state);
                if (state != EnumsApi.ExecContextState.STARTED && state != EnumsApi.ExecContextState.STOPPED) {
                    return OperationStatusRest.OPERATION_STATUS_OK;
                }
                log.info("01.210.410 ExecContext #{}, a child of #{}, is set to {}", childId, parentId, execState);
                return execContextFSM.changeExecContextStateWithTx(execState, childId, companyUniqueId);
            });
            if (status.status == EnumsApi.OperationStatus.ERROR) {
                return status;
            }
            final OperationStatusRest below = passDown(childId, children, passed, execState, companyUniqueId);
            if (below.status == EnumsApi.OperationStatus.ERROR) {
                return below;
            }
        }
        return OperationStatusRest.OPERATION_STATUS_OK;
    }

    /**
     * The ExecContexts of the tree {@code execContextId} is in, by their parent: the descendants of the tree's root
     * ({@code ROOT_EXEC_CONTEXT_ID}) grouped by {@code ExecContextGraph.parentExecContextId}.
     */
    private Map<Long, List<Long>> childrenByParent(Long execContextId) {
        final ExecContextImpl ec = execContextCache.findById(execContextId, true);
        if (ec == null) {
            return Map.of();
        }
        final Long rootId = ec.rootExecContextId != null ? ec.rootExecContextId : ec.id;
        final Map<Long, List<Long>> children = new HashMap<>();
        for (Long id : execContextRepository.findAllRelatedExecContextIds(rootId)) {
            final ExecContextImpl d = execContextCache.findById(id, true);
            if (d == null) {
                continue;
            }
            final ExecContextParams.ExecContextGraph graph = d.getExecContextParamsYaml().execContextGraph;
            if (graph != null && graph.parentExecContextId != null) {
                children.computeIfAbsent(graph.parentExecContextId, k -> new ArrayList<>()).add(id);
            }
        }
        return children;
    }

    @Async
    @EventListener
    public void handleUpdateExecContextStatusEvent(UpdateExecContextStatusEvent event) {
        if (isShutdown()) {
            return;
        }
        updateExecContextStatusMTQ.putToQueue(event);
    }

    public void updateExecContextStatus(Long execContextId) {
        ExecContextImpl execContext = execContextCache.findById(execContextId, true);
        if (execContext==null) {
            return;
        }
        final ExecContextData.ReconciliationStatus status =
                execContextReconciliationTopLevelService.reconcileStates(execContext.id);

        ExecContextSyncService.getWithSyncVoid(execContextId, () -> execContextFSM.updateExecContextStatus(execContextId, status));
    }

    @Nullable
    private Long storeExecResult(ProcessorCommParamsYaml.ReportTaskProcessingResult.SimpleTaskExecResult result) {
        TaskImpl task = taskRepository.findByIdReadOnly(result.taskId);
        if (task == null) {
            log.warn("210.150 Reporting about non-existed task #{}", result.taskId);
            return result.taskId;
        }

        ExecContextImpl execContext = execContextCache.findById(task.execContextId, true);
        if (execContext == null) {
            log.warn("210.180 Reporting about non-existed execContext #{}", task.execContextId);
            return result.taskId;
        }
        if (task.execState == EnumsApi.TaskExecState.ERROR.value ||
                task.execState == EnumsApi.TaskExecState.ERROR_WITH_RECOVERY.value||
                task.execState == EnumsApi.TaskExecState.OK.value) {
            return task.id;
        }
        // a NONE Task was reset - the result belongs to a run that is over. Stored, it would stay on the Task through its next
        // assignment, and the next run's own result would be ignored (storeExecResultWithTx returns when a result is received).
        // Acknowledged like the finished states above, so the Processor stops reporting it
        if (task.execState == EnumsApi.TaskExecState.NONE.value) {
            log.warn("01.210.195 the result of Task #{} isn't stored, the Task was reset (NONE)", task.id);
            return task.id;
        }
        // TODO 2021-11-22 it's not clear - do we have to check TaskExecState.SKIPPED state as well
        if (task.execState == EnumsApi.TaskExecState.SKIPPED.value) {
            log.warn("210.210 storeExecResult() was called, taskId: #{}, taskExecState: SKIPPED", task.id);
        }

        try {
            TaskSyncService.getWithSyncVoid(task.id, () -> storeExecResultInternal(result));
        } catch (ObjectOptimisticLockingFailureException e) {
            log.warn("210.240 ObjectOptimisticLockingFailureException as caught, let try to store exec result one more time");
            TaskSyncService.getWithSyncVoid(task.id, () -> storeExecResultInternal(result));
        }
        return task.id;
    }

    // this method here because there was a strange behaviour
    // when execContextFSM.storeExecResultWithTx() was called as lambda directly
    private void storeExecResultInternal(ProcessorCommParamsYaml.ReportTaskProcessingResult.SimpleTaskExecResult result) {
        execContextFSM.storeExecResultWithTx(result);
    }

    public void deleteOrphanExecContexts(Collection<Long> execContextIds) {
        for (Long execContextId : execContextIds) {
            log.info("210.270 Found orphan execContext #{}", execContextId);
            try {
                ExecContextSyncService.getWithSyncVoid(execContextId, ()-> execContextTxService.deleteExecContext(execContextId));
            }
            catch (Throwable th) {
                log.error("210.300 execContextService.deleteExecContext("+execContextId+")", th);
            }
        }
    }

    @Async
    @EventListener
    public void deleteExecContextById(DeleteExecContextInListEvent event) {
        for (Long execContextId : event.execContextIds) {
            ExecContextSyncService.getWithSyncVoid(execContextId, ()-> execContextTxService.deleteExecContext(execContextId));
        }
    }

    @Async
    @EventListener
    public void deleteExecContextById(DeleteExecContextEvent event) {
        ExecContextSyncService.getWithSyncVoid(event.execContextId, ()-> execContextTxService.deleteExecContext(event.execContextId));
    }

    public OperationStatusRest deleteExecContextById(Long execContextId, UserContext context) {
        try {
            return ExecContextSyncService.getWithSync(execContextId, ()-> execContextTxService.deleteExecContextById(execContextId, context));
        } catch (CommonRollbackException e) {
            return new OperationStatusRest(e);
        }
        catch (Throwable th) {
            String es = "210.320 Error adding new execContext: " + th.getMessage();
            log.error(es, th);
            final OperationStatusRest r = new OperationStatusRest(EnumsApi.OperationStatus.ERROR, es);
            return r;
        }
    }

    public ExecContextApiData.TaskExecInfo getTaskExecInfo(Long sourceCodeId, Long execContextId, Long taskId) {

        ExecContextImpl execContext = execContextCache.findById(execContextId, true);
        if (execContext == null) {
            log.warn("210.330 Reporting about non-existed execContext #{}", execContextId);
            return new ExecContextApiData.TaskExecInfo(sourceCodeId, execContextId, taskId, EnumsApi.TaskExecState.ERROR, S.f("ExecContext #%s wasn't found", execContextId));
        }

        TaskImpl task = taskRepository.findByIdReadOnly(taskId);
        if (task == null) {
            log.warn("210.360 Reporting about non-existed task #{}", taskId);
            return new ExecContextApiData.TaskExecInfo(sourceCodeId, execContextId, taskId, EnumsApi.TaskExecState.ERROR, S.f("Task #%s wasn't found", taskId));
        }
        if (!execContextId.equals(task.execContextId)) {
            log.warn("210.390 Reporting about non-existed task #{}", taskId);
            return new ExecContextApiData.TaskExecInfo(sourceCodeId, execContextId, taskId, EnumsApi.TaskExecState.ERROR, S.f("Task #%s doesn't belong to execContext #%s", taskId, execContextId));
        }
        return new ExecContextApiData.TaskExecInfo(sourceCodeId, execContextId, taskId, EnumsApi.TaskExecState.from(task.execState),
                S.b(task.functionExecResults) ? S.f("Task #%s doesn't have functionExecResults", taskId) : task.functionExecResults);
    }

    public OperationStatusRest resetCache(Long taskId, UserContext context) {
        TaskImpl task = taskRepository.findByIdReadOnly(taskId);
        if (task == null) {
            String es = S.f("210.420 Task #%s wasn't found", taskId);
            log.warn(es);
            return new OperationStatusRest(EnumsApi.OperationStatus.ERROR, es);
        }
        ExecContextImpl execContext = execContextCache.findById(task.execContextId, true);
        if (execContext == null) {
            String es = S.f("210.440 Task #%s has broken ExecContext #%s", taskId, task.execContextId);
            log.warn(es);
            return new OperationStatusRest(EnumsApi.OperationStatus.ERROR, es);
        }

        CacheData.SimpleKey key = taskCheckCachingTopLevelService.getSimpleKey(execContext.getExecContextParamsYaml(), task);
        if (key==null) {
            String es = S.f("210.440 For Task #%s, cache key wasn't created, ExecContext #%s", taskId, task.execContextId);
            log.warn(es);
            return new OperationStatusRest(EnumsApi.OperationStatus.ERROR, es);
        }

        CacheProcess cacheProcess = cacheProcessRepository.findByKeySha256LengthReadOnly(key.key());
        if (cacheProcess!=null) {
            taskCheckCachingTxService.invalidateCacheItem(cacheProcess.id);
        }

        return OperationStatusRest.OPERATION_STATUS_OK;
    }

    public ExecContextApiData.ExecContextSimpleStateResult getExecContextSimpleState(Long execContextId, UserContext context) {
        ExecContextImpl execContext = execContextCache.findById(execContextId, true);
        if (execContext == null) {
            String es = S.f("210.480 ExecContext #%s wasn't found", execContextId);
            log.warn(es);
            return new ExecContextApiData.ExecContextSimpleStateResult(es);
        }
        return new ExecContextApiData.ExecContextSimpleStateResult(execContextId, EnumsApi.ExecContextState.fromCode(execContext.state));
    }

    public ExecContextData.ExecContextDescsResult execContextDescs(ExecContextData.@Nullable ExecContextDescsRequest request) {
        List<ExecContextData.ExecContextDescItem> items = new ArrayList<>();
        if (request!=null && request.ids!=null) {
            for (Long id : request.ids) {
                String desc;
                try {
                    ExecContextImpl ec =  execContextCache.findById(id, true);
                    if (ec==null) {
                        desc = ERROR;
                    }
                    else {
                        ExecContextParams ecpy = ec.getExecContextParamsYaml();
                        desc = S.b(ecpy.desc) ? "<Empty>" :  ecpy.desc;
                    }
                } catch (Throwable th) {
                    desc = ERROR;
                }
                items.add(new ExecContextData.ExecContextDescItem(id, desc));
            }
        }
        return new ExecContextData.ExecContextDescsResult(items);
    }
}
