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
package ai.metaheuristic.ai.processor.actors;

import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.data.DispatcherData;
import ai.metaheuristic.ai.processor.CurrentExecState;
import ai.metaheuristic.ai.processor.DispatcherContextInfoHolder;
import ai.metaheuristic.ai.processor.ProcessorTaskService;
import ai.metaheuristic.ai.processor.net.HttpClientExecutor;
import ai.metaheuristic.ai.processor.tasks.DownloadVariableTask;
import ai.metaheuristic.ai.sec.DispatcherCredentialService;
import ai.metaheuristic.ai.utils.RestUtils;
import ai.metaheuristic.api.data.AssetFile;
import ai.metaheuristic.ai.utils.asset.AssetUtils;
import ai.metaheuristic.ai.yaml.processor_task.ProcessorCoreTask;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.VariableTransfer;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.HttpResponseException;
import org.apache.hc.client5.http.fluent.Request;
import org.apache.hc.client5.http.fluent.Response;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.net.URIBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import ai.metaheuristic.ai.processor.event.AssetPreparingForProcessorTaskEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * <p>Error code prefix: {@code 01.810.} (unique to this class).
 */
@Service
@Slf4j
@Profile("processor")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class DownloadVariableService extends AbstractTaskQueue<DownloadVariableTask> implements QueueProcessor {

    private final Globals globals;
    private final ProcessorTaskService processorTaskService;
    private final CurrentExecState currentExecState;
    private final ApplicationEventPublisher eventPublisher;
    // plan 081: the transport of Variable data - chunks, auth, http status codes are VariableTransfer's
    private final VariableTransfer variableTransfer;

    @SuppressWarnings("Duplicates")
    public void process() {
        if (globals.testing) {
            return;
        }
        if (!globals.processor.enabled) {
            return;
        }

        DownloadVariableTask task;
        while ((task = poll()) != null) {
            processTask(task);
        }
    }

    private void processTask(DownloadVariableTask task) {
        EnumsApi.DataType type;
        String es;
        //noinspection EnhancedSwitchMigration
        switch (task.context) {
            case global:
                type = EnumsApi.DataType.global_variable;
                break;
            case local:
                type = EnumsApi.DataType.variable;
                break;
            case array:
                type = EnumsApi.DataType.variable;
                log.debug("Start downloading array variable with variableId: " +  task.variableId);
                break;
            default:
                es = "810.007 Unknown context: " + task.context+ ", variableId: " +  task.variableId;
                log.error(es);
                processorTaskService.markAsFinishedWithError(task.core, task.taskId, es);
                return;
        }
        DispatcherData.DispatcherContextInfo dispatcherContextInfo = DispatcherContextInfoHolder.getCtx(task.core.dispatcherUrl);
        if (dispatcherContextInfo==null || dispatcherContextInfo.chunkSize==null) {
            log.info("DispatcherContextInfo isn't inited for dispatcherUrl {}", task.core.dispatcherUrl.url);
            return;
        }
        ProcessorCoreTask processorTask = processorTaskService.findByIdForCore(task.core, task.taskId);
        if (processorTask==null) {
            log.info("810.008 Task #{} wasn't found, skip it", task.taskId);
            return;
        }
        if (processorTask.finishedOn!=null) {
            log.info("810.009 Task #{} was already finished, skip it", task.taskId);
            return;
        }
        EnumsApi.ExecContextState state = currentExecState.getState(task.core.dispatcherUrl, processorTask.execContextId);
        if (state!= EnumsApi.ExecContextState.STARTED) {
            log.info("ExecContext #{} is stopped, delete task #{}", processorTask.execContextId, task.taskId);
            processorTaskService.delete(task.core, task.taskId);
            return;
        }

        AssetFile assetFile = AssetUtils.prepareFileForVariable(task.targetDir, task.variableId, null, type);
        if (assetFile.isError ) {
            log.warn("810.010 Resource can't be downloaded. Asset file initialization was failed, {}", assetFile);
            return;
        }
        if (assetFile.isContent ) {
            log.debug("Resource was already downloaded. Asset file: {}", assetFile);
            return;
        }

        log.debug("Start processing the download task {}", task);
        try {
            Path parentDir = assetFile.file.getParent();
            if (parentDir==null) {
                es = "810.020 Can't get parent dir for asset file " + assetFile.file.toAbsolutePath();
                log.error(es);
                processorTaskService.markAsFinishedWithError(task.core, task.taskId, es);
                return;
            }
            Path tempFile = Files.createTempFile(parentDir, "resource-", ".temp");

            final CommResult<Void> downloadResult = variableTransfer.download(task.core.dispatcherUrl.url, type.toString(), task.taskId, task.variableId, tempFile);
            switch (downloadResult.status()) {
                case OK -> {
                    // the whole data is in tempFile
                }
                case NO_CONTENT -> {
                    if (task.nullable) {
                        processorTaskService.setInputAsEmpty(task.core, task.taskId, task.variableId);
                    }
                    else {
                        es = String.format("810.027 Dispatcher reported that variable #%s is empty but configuration states nullable==false. " +
                                "Task #%s is finished with error.", task.variableId, task.getTaskId());
                        log.warn(es);
                        processorTaskService.markAsFinishedWithError(task.core, task.getTaskId(), es);
                    }
                    return;
                }
                case GONE -> {
                    Enums.VariableState resourceState = setVariableWasntFound(task);
                    log.warn("810.053 Variable {} can't be acquired, state: {}", task.variableId, resourceState);
                    return;
                }
                case BAD_GATEWAY -> {
                    es = "810.029 BAD_GATEWAY error while downloading a variable #"+task.variableId+" . will try later again";
                    log.warn(es);
                    // do nothing and try later again
                    return;
                }
                case RANGE_NOT_SATISFIABLE -> {
                    es = String.format("810.036 Unknown error with a resource %s. Task #%s is finished.", task.variableId, task.getTaskId());
                    log.warn(es);
                    processorTaskService.markAsFinishedWithError(task.core, task.getTaskId(), es);
                    return;
                }
                case NOT_ACCEPTABLE -> {
                    es = String.format("810.037 Unknown error with a resource %s. Task #%s is finished.", task.variableId, task.getTaskId());
                    log.warn(es);
                    processorTaskService.markAsFinishedWithError(task.core, task.getTaskId(), es);
                    return;
                }
                case CONFLICT -> {
                    log.warn("810.080 Variable with id {} is broken and need to be recreated", task.variableId);
                    return;
                }
                case UNREACHABLE -> {
                    log.error("01.810.040 Dispatcher {} is unreachable, {}, variable #{}", task.core.dispatcherUrl.url, downloadResult.detail(), task.variableId);
                    return;
                }
                default -> {
                    log.error("01.810.030 An unexpected outcome: {}, {}, #{}", downloadResult.status(), downloadResult.detail(), task.variableId);
                    return;
                }
            }
            try {
                Files.move(tempFile, assetFile.file);
            }
            catch (IOException e) {
                log.warn("810.060 Can't rename file {} to file {}", tempFile, assetFile.file);
                return;
            }
            log.info("Variable #{} was loaded", task.variableId);
            // notify TaskAssetPreparer immediately instead of waiting for the next taskAssigner scheduler tick
            eventPublisher.publishEvent(new AssetPreparingForProcessorTaskEvent(task.core, task.taskId));
        } catch (IOException e) {
            log.error("810.110 IOException", e);
        }
    }

    private Enums.VariableState setVariableWasntFound(DownloadVariableTask task) {
        String es;
        es = String.format("810.200 Variable %s wasn't found on dispatcher. Set state of task #%s to 'finished' with error.", task.variableId, task.getTaskId());
        log.warn(es);
        processorTaskService.markAsFinishedWithError(task.core, task.getTaskId(), es);
        return Enums.VariableState.variable_doesnt_exist;
    }
}