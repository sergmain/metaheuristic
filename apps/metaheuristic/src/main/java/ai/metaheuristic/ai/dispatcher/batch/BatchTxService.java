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

package ai.metaheuristic.ai.dispatcher.batch;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.dispatcher.DispatcherContext;
import ai.metaheuristic.ai.dispatcher.batch.data.BatchStatusProcessor;
import ai.metaheuristic.ai.dispatcher.beans.Batch;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.SourceCodeImpl;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.data.BatchData;
import ai.metaheuristic.ai.dispatcher.event.DispatcherEventService;
import ai.metaheuristic.ai.dispatcher.event.events.TaskQueueCleanByExecContextIdEvent;
import ai.metaheuristic.ai.dispatcher.exec_context.*;
import ai.metaheuristic.ai.dispatcher.repositories.BatchRepository;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeCache;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeTxService;
import ai.metaheuristic.ai.shutdown.ShutdownInterface;
import ai.metaheuristic.commons.graph.source_code_graph.SourceCodeGraphFactory;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.ai.exceptions.BatchResourceProcessingException;
import ai.metaheuristic.ai.exceptions.VariableDataNotFoundException;
import ai.metaheuristic.ai.utils.HttpUtils;
import ai.metaheuristic.ai.utils.RestUtils;
import ai.metaheuristic.ai.utils.cleaner.CleanerInfo;
import ai.metaheuristic.ai.yaml.batch.BatchParamsYaml;
import ai.metaheuristic.ai.yaml.batch.BatchParamsYamlUtils;
import ai.metaheuristic.api.data.SourceCodeGraph;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.account.UserContext;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.OperationStatusRest;
import ai.metaheuristic.api.data.source_code.SourceCodeApiData;
import ai.metaheuristic.api.data.source_code.SourceCodeStoredParamsYaml;
import ai.metaheuristic.api.dispatcher.Task;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.utils.DirUtils;
import ai.metaheuristic.commons.utils.StrUtils;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.IOUtils;
import org.springframework.beans.factory.annotation.Autowired;
import ai.metaheuristic.ai.dispatcher.signal_bus.ScopeRef;
import ai.metaheuristic.ai.dispatcher.signal_bus.events.BatchStateSignalTxEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.*;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.function.BiFunction;

/**
 * @author Serge
 * Date: 6/1/2019
 * Time: 4:18 PM
 */
@SuppressWarnings({"UnusedReturnValue", "DuplicatedCode"})
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class BatchTxService implements ShutdownInterface {

    private final Globals globals;
    private final SourceCodeCache sourceCodeCache;
    private final BatchCache batchCache;
    private final BatchRepository batchRepository;
    private final VariableTxService variableService;
    private final DispatcherEventService dispatcherEventService;
    private final ExecContextTxService execContextTxService;
    private final ExecContextFSM execContextFSM;
    private final ExecContextCache execContextCache;
    private final BatchHelperService batchHelperService;
    private final ExecContextTaskProducingService execContextTaskProducingService;
    private final ApplicationEventPublisher eventPublisher;

    private volatile boolean shutdown = false;

    public void shutdown() {
        shutdown = true;
    }

    public boolean isShutdown() {
        return shutdown;
    }

    private void changeStateToProcessing(Batch b) {
        if (b.execState != Enums.BatchExecState.Preparing.code && b.execState != Enums.BatchExecState.Processing.code) {
            throw new IllegalStateException("990.040 Can't change state to Finished, " +
                    "current state: " + Enums.BatchExecState.toState(b.execState));
        }
        if (b.execState == Enums.BatchExecState.Processing.code) {
            return;
        }
        b.execState = Enums.BatchExecState.Processing.code;
        batchCache.save(b);
        dispatcherEventService.publishBatchEvent(EnumsApi.DispatcherEventType.BATCH_PROCESSING_STARTED.name(), null, null, null, b.id, null, null );
        eventPublisher.publishEvent(new BatchStateSignalTxEvent(
            b.id, b.execState, new ScopeRef(b.companyId),
            java.util.Map.of(
                "state", b.execState,
                "stateName", Enums.BatchExecState.Processing.name(),
                "companyId", b.companyId)));
    }

    /**
     * @param batchIds the unfinished Batches whose ExecContext has finished - the ExecContexts' states are the context of
     *                 this write, read before its transaction ({@link BatchTopLevelService#updateBatchStatuses()},
     *                 SPRING-TX-RULES sec 1)
     */
    @Transactional
    public void updateBatchStatuses(Collection<Long> batchIds) {
        for (Long batchId : batchIds) {
            Batch b = batchCache.findById(batchId);
            if (b==null) {
                log.warn("990.050 batch wasn't found {}", batchId);
                continue;
            }
            if (b.execState != Enums.BatchExecState.Processing.code && b.execState != Enums.BatchExecState.Finished.code) {
                log.warn("990.060 Can't change state to Finished, current state: {}", Enums.BatchExecState.toState(b.execState));
                continue;
            }
            if (b.execState == Enums.BatchExecState.Finished.code) {
                continue;
            }
            b.execState = Enums.BatchExecState.Finished.code;
            batchCache.save(b);
            dispatcherEventService.publishEventBatchFinished(batchId);
            eventPublisher.publishEvent(new BatchStateSignalTxEvent(
                b.id, b.execState, new ScopeRef(b.companyId),
                java.util.Map.of(
                    "state", b.execState,
                    "stateName", Enums.BatchExecState.Finished.name(),
                    "companyId", b.companyId)));
        }
    }

    @Data
    @AllArgsConstructor
    public static class PrepareZipData {
        public BatchStatusProcessor bs;
        public Task task;
        public Path zipDir;
        public String mainDocument;
        public Long execContextId;
    }

    @Transactional
    public BatchData.UploadingStatus createBatchForFile(
            SourceCodeImpl sourceCode, Long execContextId,
            final UserContext dispatcherContext) {

        ExecContextImpl execContext = execContextCache.findById(execContextId);
        if (execContext==null) {
            return new BatchData.UploadingStatus("981.205 ExecContext was lost");
        }

        Batch b = createBatch(sourceCode, execContextId, dispatcherContext);
        BatchUtils.changeStateToPreparing(b);
        eventPublisher.publishEvent(new BatchStateSignalTxEvent(
            b.id, b.execState, new ScopeRef(b.companyId),
            java.util.Map.of(
                "state", b.execState,
                "stateName", Enums.BatchExecState.Preparing.name(),
                "companyId", b.companyId)));

        SourceCodeApiData.TaskProducingResultComplex result = execContextTaskProducingService.produceAndStartAllTasks(sourceCode, execContext);

        if (result.sourceCodeValidationResult.status!= EnumsApi.SourceCodeValidateStatus.OK) {
            throw new BatchResourceProcessingException(result.sourceCodeValidationResult.error);
        }

        if (result.taskProducingStatus!=EnumsApi.TaskProducingStatus.OK) {
            throw new BatchResourceProcessingException("Task producing and starting error: " + result.taskProducingStatus);
        }

        changeStateToProcessing(b);

        BatchData.UploadingStatus uploadingStatus = new BatchData.UploadingStatus(b.id, execContextId);
        return uploadingStatus;
    }

    private Batch createBatch(SourceCodeImpl sourceCode, Long execContextId, UserContext context) {
        if (!(context instanceof DispatcherContext dispatcherContext)) {
            throw new RuntimeException("(!(context instanceof DispatcherContext dispatcherContext))");
        }
        Batch b = new Batch(sourceCode.id, execContextId, Enums.BatchExecState.Stored,
                dispatcherContext.getAccountId(), dispatcherContext.getCompanyId());

        BatchParamsYaml bpy = new BatchParamsYaml();
        bpy.username = dispatcherContext.account.username;
        b.params = BatchParamsYamlUtils.BASE_YAML_UTILS.toString(bpy);
        b = batchCache.save(b);

        dispatcherEventService.publishBatchEvent(
                EnumsApi.DispatcherEventType.BATCH_CREATED.name(), dispatcherContext.getCompanyId(),
                sourceCode.uid, null, b.id, execContextId, dispatcherContext );
        eventPublisher.publishEvent(new BatchStateSignalTxEvent(
            b.id, b.execState, new ScopeRef(b.companyId),
            java.util.Map.of(
                "state", b.execState,
                "stateName", Enums.BatchExecState.Stored.name(),
                "companyId", b.companyId)));
        return b;
    }

    @Transactional
    public OperationStatusRest deleteBatchVirtually(Long execContextId, Long companyUniqueId, Long batchId) {
        ExecContextSyncService.checkWriteLockPresent(execContextId);

        Batch batch = batchCache.findById(batchId);
        if (batch == null || !batch.companyId.equals(companyUniqueId)) {
            final String es = "981.280 Batch wasn't found, batchId: " + batchId;
            log.info(es);
            return new OperationStatusRest(EnumsApi.OperationStatus.ERROR, es);
        }
        if (!batch.deleted) {
            ExecContextImpl execContext = execContextCache.findById(batch.execContextId);
            if (execContext!=null) {
                execContextFSM.toFinished(execContext);
            }

            Batch b = batchRepository.findByIdForUpdate(batch.id, batch.companyId);
            b.deleted = true;
            batchCache.save(b);
        }
        eventPublisher.publishEvent(new TaskQueueCleanByExecContextIdEvent(execContextId));

        return new OperationStatusRest(EnumsApi.OperationStatus.OK, "Batch #" + batchId + " was deleted successfully.", null);
    }

    @Transactional
    public OperationStatusRest deleteBatch(Long execContextId, Long companyUniqueId, Long batchId) {
        ExecContextSyncService.checkWriteLockPresent(execContextId);

        execContextTxService.deleteExecContext(execContextId, companyUniqueId);
        batchCache.deleteById(batchId);
        return new OperationStatusRest(EnumsApi.OperationStatus.OK, "Batch #" + batchId + " was deleted successfully.", null);
    }

    @Transactional
    public void deleteBatch(Long batchId) {
        batchCache.deleteById(batchId);
    }

    @Nullable
    @Transactional(readOnly = true)
    public CleanerInfo getBatchProcessingResultWitTx(Long batchId, Long companyUniqueId, boolean includeDeleted) {
        return getBatchProcessingResult(batchId, companyUniqueId, includeDeleted);
    }

    @Transactional(readOnly = true)
    public BatchData.Status getBatchProcessingStatus(Long batchId, Long companyUniqueId, boolean includeDeleted) {
        try {
            Batch batch = batchCache.findById(batchId);
            if (batch == null) {
                final String es = "981.440 Batch wasn't found, batchId: " + batchId;
                log.warn(es);
                return new BatchData.Status(es);
            }

            CleanerInfo cleanerInfo = getBatchProcessingResultInternal(batch, companyUniqueId, includeDeleted, "batch-status");
            try {
                if (cleanerInfo.entity==null) {
                    final String es = "981.305 Batch wasn't found, batchId: " + batchId;
                    log.warn(es);
                    return new BatchData.Status(es);
                }

                AbstractResource body = cleanerInfo.entity.getBody();
                if (body == null) {
                    final String es = "981.320 Batch wasn't found, batchId: " + batchId;
                    log.warn(es);
                    return new BatchData.Status(es);
                }

                String status = IOUtils.toString(body.getInputStream(), StandardCharsets.UTF_8);
                return new BatchData.Status(batchId, status, true);
            }
            finally {
                DirUtils.deletePaths(cleanerInfo.toClean);
            }
        } catch (Throwable th) {
            String es = S.f("981.380 Error while getting status for batch #%d, error: %s", batchId, th.getMessage());
            log.warn(es, th);
            return new BatchData.Status(es);
        }
    }

    /**
     * @param execContextParams the params of the Batch's ExecContext, read before this transaction
     *                          ({@link BatchTopLevelService#getBatchOriginFile}, SPRING-TX-RULES sec 1); null when the
     *                          ExecContext doesn't exist
     */
    @Transactional(readOnly = true)
    public CleanerInfo getBatchOriginFile(Long batchId, @Nullable ExecContextParams execContextParams) {
        final Batch batch = batchCache.findById(batchId);
        if (batch == null) {
            final String es = "981.440 Batch wasn't found, batchId: " + batchId;
            log.warn(es);
            return new CleanerInfo();
        }
        if (execContextParams==null) {
            return new CleanerInfo();
        }

        return getVariable(batch, null, true,
                BatchTxService::selectVariable,
                (execContextId, _) -> batchHelperService.findUploadedFilenameForBatchId(execContextId, execContextParams, "origin-file.zip"));
    }

    @Nullable
    private static String selectVariable(Long execContextId, SourceCodeGraph scg) {
        if (scg.variables.inputs.size()!=1) {
            final String es = "981.410 expected only one input variable in execContext but actual count: "+scg.variables.inputs.size();
            log.warn(es);
            return null;
        }
        String variableName = scg.variables.inputs.get(0).name;
        if (S.b(variableName)) {
            final String es = "981.420 input variable in execContext #" + execContextId + " is empty";
            log.warn(es);
            return null;
        }
        return variableName;
    }

    public CleanerInfo getVariable(
        Batch batch, @Nullable Long companyUniqueId, boolean includeDeleted,
        BiFunction<Long, SourceCodeGraph, @Nullable String> variableSelector,
        BiFunction<Long, SourceCodeGraph, @Nullable String> outputFilenameFunction) {

        CleanerInfo resource = new CleanerInfo();
        try {
            Path resultDir = DirUtils.createMhTempPath("prepare-file-processing-result-");
            if (resultDir==null) {
                throw new RuntimeException("981.430 can't create temp directory");
            }
            resource.toClean.add(resultDir);

            Path zipDir = resultDir.resolve("zip");
            Files.createDirectory(zipDir);

            SourceCodeImpl sc = sourceCodeCache.findById(batch.sourceCodeId);
            if (sc==null) {
                final String es = "981.460 SourceCode wasn't found, sourceCodeId: " + batch.sourceCodeId;
                log.warn(es);
                return resource;
            }
            SourceCodeStoredParamsYaml scspy = sc.getSourceCodeStoredParamsYaml();
            SourceCodeGraph scg = SourceCodeGraphFactory.parse(scspy.lang, scspy.source);
            String resultBatchVariable = variableSelector.apply(batch.execContextId, scg);
            if (resultBatchVariable==null) {
                final String es = "01.981.470 Name of ouput Variable is unknown";
                log.warn(es);
                return resource;
            }

            Variable variable = variableService.getVariableAsSimple(batch.execContextId, resultBatchVariable);
            if (variable==null) {
                final String es = "981.480 Can't find variable '"+resultBatchVariable+"'";
                log.warn(es);
                return resource;
            }

            String filename = variable.filename;
            if (S.b(filename)) {
                filename = outputFilenameFunction.apply(batch.execContextId, scg);
                if (S.b(filename)) {
                    final String es = "981.500 Can't find filename for file";
                    log.warn(es);
                    return resource;
                }
            }

            Path zipFile = resultDir.resolve(Consts.RESULT_ZIP);
            variableService.storeToFile(variable.id, zipFile);

            HttpHeaders httpHeaders = new HttpHeaders();
            httpHeaders.setContentType(MediaType.APPLICATION_OCTET_STREAM);
            HttpUtils.setContentDisposition(httpHeaders, filename);
            resource.entity = new ResponseEntity<>(new FileSystemResource(zipFile), RestUtils.getHeader(httpHeaders, Files.size(zipFile)), HttpStatus.OK);
            return resource;
        } catch (VariableDataNotFoundException e) {
            log.error("Variable #{}, context: {}, {}", e.variableId, e.context, e.getMessage());
            resource.entity = new ResponseEntity<>(Consts.ZERO_BYTE_ARRAY_RESOURCE, HttpStatus.GONE);
            return resource;
        } catch (Throwable th) {
            log.error("981.515 General error", th);
            resource.entity = new ResponseEntity<>(Consts.ZERO_BYTE_ARRAY_RESOURCE, HttpStatus.GONE);
            return resource;
        }
    }

    private CleanerInfo getBatchProcessingResult(Long batchId, Long companyUniqueId, boolean includeDeleted) {
        Batch batch = batchCache.findById(batchId);
        if (batch == null) {
            final String es = "981.520 Batch wasn't found, batchId: " + batchId;
            log.warn(es);
            return new CleanerInfo();
        }
        return getBatchProcessingResultInternal(batch, companyUniqueId, includeDeleted, "batch-result");
    }

    private CleanerInfo getBatchProcessingResultInternal(Batch batch, Long companyUniqueId, boolean includeDeleted, String variableType) {
        return getVariable(batch, companyUniqueId, includeDeleted, (execContextId, scg)-> {
            List<ExecContextParams.Variable> vars = SourceCodeTxService.findVariableByType(scg, variableType);
            if (vars.isEmpty()) {
                final String es = "981.540 variable with type '"+variableType+"' wasn't found";
                log.warn(es);
                return null;
            }
            if (vars.size()>1) {
                final String es = "981.560 too many variables with type '"+variableType+"'. " + vars;
                log.warn(es);
                return null;
            }
            return vars.get(0).name;
        }, (execContextId, scg) -> {
            if (scg.variables.inputs.size()!=1) {
                final String es = "981.580 expected only one input variable in execContext but actual count: " + scg.variables.inputs.size();
                log.warn(es);
                return null;
            }
            String variableName = scg.variables.inputs.get(0).name;
            if (S.b(variableName)) {
                final String es = "981.600 input variable in execContext #"+batch.execContextId+" is empty";
                log.warn(es);
                return null;
            }

            Variable inputVariable = variableService.getVariableAsSimple(execContextId, variableName);
            if (inputVariable==null) {
                final String es = "981.620 Can't find a start input variable '"+variableName+"'";
                log.warn(es);
                return null;
            }
            if (S.b(inputVariable.filename)) {
                final String es = "981.640 input variable '"+variableName+"' has an empty filename";
                log.warn(es);
                return null;
            }
            String filename = StrUtils.getName(inputVariable.filename) + BatchUtils.getActualExtension(scg, globals.dispatcher.defaultResultFileExtension);
            return filename;
        });
    }


}
