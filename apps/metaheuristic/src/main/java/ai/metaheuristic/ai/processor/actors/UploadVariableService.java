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

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.dispatcher.southbridge.UploadResult;
import ai.metaheuristic.ai.processor.CurrentExecState;
import ai.metaheuristic.ai.processor.ProcessorTaskService;
import ai.metaheuristic.ai.processor.net.HttpClientExecutor;
import ai.metaheuristic.ai.processor.tasks.UploadVariableTask;
import ai.metaheuristic.ai.sec.DispatcherCredentialService;
import ai.metaheuristic.ai.utils.HttpUtils;
import ai.metaheuristic.ai.utils.RestUtils;
import ai.metaheuristic.ai.yaml.processor_task.ProcessorCoreTask;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.CommonConsts;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.CommStatus;
import ai.metaheuristic.commons.comm.UploadOutcome;
import ai.metaheuristic.commons.comm.VariableTransfer;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import ai.metaheuristic.commons.yaml.task.TaskParamsYamlUtils;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.core.JacksonException;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.NotImplementedException;
import org.apache.hc.client5.http.ConnectTimeoutException;
import org.apache.hc.client5.http.HttpHostConnectException;
import org.apache.hc.client5.http.HttpResponseException;
import org.apache.hc.client5.http.entity.mime.HttpMultipartMode;
import org.apache.hc.client5.http.entity.mime.MultipartEntityBuilder;
import org.apache.hc.client5.http.fluent.Executor;
import org.apache.hc.client5.http.fluent.Form;
import org.apache.hc.client5.http.fluent.Request;
import org.apache.hc.client5.http.fluent.Response;
import org.apache.hc.core5.http.*;
import org.apache.hc.core5.net.URIBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import java.util.concurrent.locks.ReentrantLock;

/**
 * <p>Error code prefix: {@code 01.311.} (unique to this class).
 */
@Service
@Slf4j
@Profile("processor")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class UploadVariableService extends AbstractTaskQueue<UploadVariableTask> implements QueueProcessor {

    private final CurrentExecState currentExecState;

    private final Globals globals;
    private final ProcessorTaskService processorTaskService;
    // plan 081: the transport of Variable data - auth, multipart, http status codes are VariableTransfer's
    private final VariableTransfer variableTransfer;

    // key - variableId, value -stub value
    private final HashMap<Long, Boolean> variableIds = new HashMap<>();
    private static final ReentrantLock LOCK = new ReentrantLock();

    @SneakyThrows
    public void process() {
        if (globals.testing) {
            return;
        }
        if (!globals.processor.enabled) {
            return;
        }

        UploadVariableTask task1;
        List<UploadVariableTask> repeat = new ArrayList<>();
        while((task1 = poll())!=null) {
            LOCK.lock();
            try {
                if (variableIds.containsKey(task1.variableId)) {
                    continue;
                }
                variableIds.put(task1.variableId, Boolean.TRUE);
            }
            finally {
                LOCK.unlock();
            }
            final UploadVariableTask task = task1;
            Thread.ofVirtual().start(()-> {
                try {
                    final UploadVariableTask finalTask = task;

                    ProcessorCoreTask processorTask = processorTaskService.findByIdForCore(task.core, task.taskId);
                    if (processorTask == null) {
                        log.info("311.020 task was already cleaned or didn't exist, {}, #{}", task.getDispatcherUrl(), task.taskId);
                        return;
                    }
                    if (currentExecState.finishedOrDoesntExist(task.core.dispatcherUrl, processorTask.execContextId)) {
                        log.info("311.021 ExecContext #{} for task #{} with variable #{} is finished or doesn't exist, url: {}",
                            processorTask.execContextId, task.taskId, finalTask.variableId, task.getDispatcherUrl());
                        processorTaskService.setVariableUploadedAndCompleted(task.core, finalTask.taskId, finalTask.variableId);
                        return;
                    }
                    final TaskParamsYaml taskParamYaml = TaskParamsYamlUtils.UTILS.to(processorTask.getParams());

                    TaskParamsYaml.OutputVariable v = taskParamYaml.task.outputs.stream().filter(o -> o.id.equals(finalTask.variableId)).findFirst().orElse(null);
                    if (v == null) {
                        log.error("311.022 outputVariable with variableId {} wasn't found.", finalTask.variableId);
                        processorTaskService.delete(task.core, task.taskId);
                        return;
                    }
                    ProcessorCoreTask.OutputStatus outputStatus = processorTask.output.outputStatuses.stream().filter(o -> o.variableId.equals(finalTask.variableId)).findFirst().orElse(null);
                    if (outputStatus == null) {
                        log.error("311.024 outputStatus for variableId {} wasn't found.", finalTask.variableId);
                        processorTaskService.delete(task.core, task.taskId);
                        return;
                    }
                    if (outputStatus.uploaded) {
                        log.info("311.030 resource was already uploaded, {}, #{}", task.getDispatcherUrl(), task.taskId);
                        return;
                    }
                    if (v.sourcing != EnumsApi.DataSourcing.dispatcher) {
                        throw new NotImplementedException("311.032 Need to implement");
                    }
                    if (!task.nullified && (task.file == null || Files.notExists(task.file))) {
                        log.error("311.040 File {} doesn't exist", task.file.toAbsolutePath());
                        return;
                    }
                    if (task.nullified) {
                        log.info("Start reporting a variable #{} as null to {}", task.variableId, task.getDispatcherUrl().url);
                    } else {
                        log.info("Start uploading a variable #{} to server {}, resultDataFile: {}", task.variableId, task.getDispatcherUrl().url, task.file);
                    }
                    Enums.UploadVariableStatus status = null;
                    try {
                        final String dispatcherUrl = task.getDispatcherUrl().url;
                        CommResult<String> variableStatus;
                        try {
                            variableStatus = variableTransfer.variableStatus(dispatcherUrl, task.variableId);
                        }
                        catch (Throwable th) {
                            log.error("Error", th);
                            variableStatus = CommResult.unreachable(th);
                        }
                        final Boolean readyForUploading = isVariableReadyForUploading(variableStatus);
                        if (readyForUploading == null) {
                            log.info("variable #{} in task #{} doesn't exist at dispatcher", task.variableId, task.taskId);
                            processorTaskService.setVariableUploadedAndCompleted(task.core, task.taskId, finalTask.variableId);
                            return;
                        }
                        if (!readyForUploading) {
                            log.info("variable #{} in task #{} was already inited", task.variableId, task.taskId);
                            processorTaskService.setVariableUploadedAndCompleted(task.core, task.taskId, finalTask.variableId);
                            return;
                        }

                        final CommResult<UploadOutcome> uploadResult;
                        if (task.nullified) {
                            uploadResult = variableTransfer.uploadNull(dispatcherUrl, task.taskId, task.variableId);
                        }
                        else {
                            final java.nio.file.Path file = task.file;
                            if (file == null) {
                                // TODO 2020-11-26 in case that ai.metaheuristic.ai.processor.tasks.UploadVariableTask.file is @Nullable
                                //  what is the problem with this state? Should we handle this state in more sophisticated way?
                                throw new IllegalStateException("311.043 (task.file==null)");
                            }
                            uploadResult = variableTransfer.upload(dispatcherUrl, task.taskId, task.variableId, file);
                        }

                        final UploadOutcome outcome = uploadResult.value();
                        if (uploadResult.status()==CommStatus.OK && outcome!=null) {
                            final Enums.UploadVariableStatus resultStatus = Enums.UploadVariableStatus.valueOf(outcome.status());
                            if (resultStatus != Enums.UploadVariableStatus.OK) {
                                log.error("01.311.050 Error uploading file, server's error : " + outcome.error());
                            }
                            status = resultStatus;
                        }
                        else {
                            logUploadError(task, uploadResult);
                        }

                    } catch (Throwable th) {
                        log.error("311.090 Throwable", th);
                    }
                    if (status != null) {
                        switch (status) {
                            case VARIABLE_NOT_FOUND:
                                // right now we will assume that it's ok to set as UploadedAndCompleted
                            case OK:
                                log.info("Variable #{} was successfully uploaded to server, {}, {} ", finalTask.variableId, task.getDispatcherUrl(), task.taskId);
                                processorTaskService.setVariableUploadedAndCompleted(task.core, task.taskId, finalTask.variableId);
                                break;
                            case FILENAME_IS_BLANK:
                            case TASK_WAS_RESET:
                            case TASK_NOT_FOUND:
                            case UNRECOVERABLE_ERROR:
                                processorTaskService.delete(task.core, task.taskId);
                                log.error("311.100 server return status {}, this task will be deleted.", status);
                                break;
                            case PROBLEM_WITH_LOCKING:
                                log.warn("311.110 problem with locking in DB at server side, {}", status);
                                repeat.add(task);
                                break;
                            case GENERAL_ERROR:
                                log.warn("311.120 general error at server side, {}", status);
                                repeat.add(task);
                                break;
                        }
                    } else {
                        log.warn("311.130 Error accessing rest-server. Assign task one more time.");
                        repeat.add(task);
                    }
                } finally {
                    LOCK.lock();
                    try {
                        variableIds.remove(task.variableId);
                    }
                    finally {
                        LOCK.unlock();
                    }
                    for (UploadVariableTask uploadResourceTask : repeat) {
                        add(uploadResourceTask);
                    }
                }
            });
        }
    }

    /**
     * @return true - the Variable isn't inited yet, or its status couldn't be read: let's try to upload it anyway;
     *      false - the Variable is already inited; null - the Variable doesn't exist at the Dispatcher
     */
    @Nullable
    static Boolean isVariableReadyForUploading(CommResult<String> variableStatus) {
        if (variableStatus.status()!=CommStatus.OK) {
            // let's try to upload variable anyway
            return true;
        }
        final String value = variableStatus.value();
        if (value==null) {
            return true;
        }
        // right now uri /variable-status returns value of 'inited' field
        return switch (value) {
            case "false" -> true;
            case "true" -> false;
            default -> null;
        };
    }

    private static void logUploadError(UploadVariableTask task, CommResult<UploadOutcome> uploadResult) {
        switch (uploadResult.status()) {
            case UNAUTHORIZED -> log.error("01.311.055 Error uploading variable to server, code: 401");
            case SERVER_ERROR -> log.error("01.311.056 Server error, code: 500");
            case UNREACHABLE -> {
                final String detail = uploadResult.detail()==null ? "" : uploadResult.detail();
                switch (detail) {
                    case "java.net.ConnectException", "org.apache.hc.client5.http.HttpHostConnectException" -> log.error("01.311.073 ConnectException, {}", detail);
                    case "org.apache.hc.core5.http.NoHttpResponseException" -> log.error("01.311.075 org.apache.http.NoHttpResponseException, {}", detail);
                    case "org.apache.hc.client5.http.ConnectTimeoutException" -> log.warn("01.311.076 org.apache.http.conn.ConnectTimeoutException, {}", detail);
                    case "java.net.SocketTimeoutException" -> log.error("01.311.070 SocketTimeoutException, {}", detail);
                    case "java.net.UnknownHostException" -> log.warn("01.311.077 java.net.UnknownHostException, {}", detail);
                    default -> log.error("01.311.080 IOException, {}", detail);
                }
            }
            default -> {
                String s;
                if (task.file != null) {
                    try {
                        s = Long.toString(Files.size(task.file));
                    } catch (IOException ex) {
                        s = "IOException, size is unknown";
                    }
                }
                else {
                    s = "file is null";
                }
                log.error("01.311.060 Error uploading variable to server, status: {}, detail: {}, size: {}", uploadResult.status(), uploadResult.detail(), s);
            }
        }
    }

    private static Executor getExecutor(String dispatcherUrl, String restUsername, String restPassword) {
        HttpHost dispatcherHttpHostWithAuth;
        try {
            dispatcherHttpHostWithAuth = HttpUtils.getHttpHost(dispatcherUrl);
        } catch (Throwable th) {
            throw new IllegalArgumentException("Can't build HttpHost for " + dispatcherUrl, th);
        }
        return Executor.newInstance()
                .authPreemptive(dispatcherHttpHostWithAuth)
                .auth(dispatcherHttpHostWithAuth, restUsername, restPassword.toCharArray());
    }

}
