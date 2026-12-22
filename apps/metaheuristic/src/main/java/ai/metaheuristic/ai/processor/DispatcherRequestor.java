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

package ai.metaheuristic.ai.processor;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.processor.data.ProcessorData;
import ai.metaheuristic.ai.processor.event.RequestDispatcherForNewTaskEvent;
import ai.metaheuristic.ai.processor.processor_environment.MetadataParams;
import ai.metaheuristic.ai.processor.utils.DispatcherUtils;
import ai.metaheuristic.ai.processor.ws.ProcessorWebsocketService;
import ai.metaheuristic.ai.shutdown.ShutdownInterface;
import ai.metaheuristic.ai.utils.RestUtils;
import ai.metaheuristic.ai.yaml.communication.dispatcher.DispatcherCommParamsYaml;
import ai.metaheuristic.ai.yaml.communication.dispatcher.DispatcherCommParamsYamlUtils;
import ai.metaheuristic.ai.yaml.communication.processor.ProcessorCommParamsYaml;
import ai.metaheuristic.ai.yaml.communication.processor.ProcessorCommParamsYamlUtils;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupExtendedParams;
import ai.metaheuristic.ai.yaml.metadata.MetadataParamsYaml;
import ai.metaheuristic.ai.yaml.processor_task.ProcessorCoreTask;
import ai.metaheuristic.ai.yaml.ws_event.WebsocketEventParams;
import ai.metaheuristic.ai.yaml.ws_event.WebsocketEventParamsUtils;
import ai.metaheuristic.api.ConstsApi;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.DispatcherExchange;
import ai.metaheuristic.commons.exceptions.CustomInterruptedException;
import ai.metaheuristic.commons.utils.threads.MultiTenantedQueue;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.http.converter.StringHttpMessageConverter;

import org.jspecify.annotations.Nullable;
import org.springframework.web.client.*;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.Collectors;

import static ai.metaheuristic.ai.processor.ProcessorAndCoreData.DispatcherUrl;
import static ai.metaheuristic.commons.CommonConsts.*;

/**
 * User: Serg
 * Date: 13.06.2017
 * Time: 16:25
 */

@SuppressWarnings({"FieldCanBeLocal", "SimplifyStreamApiCallChains"})
@Slf4j
public class DispatcherRequestor implements ShutdownInterface {

    private final DispatcherUrl dispatcherUrl;
    private final Globals globals;

    private final ProcessorTaskService processorTaskService;
    private final ProcessorService processorService;
    private final MetadataParams metadataService;
    private final CurrentExecState currentExecState;
    private final ProcessorCommandProcessor processorCommandProcessor;
    // plan 081: the transport of the srv-v2 channel
    private final DispatcherExchange dispatcherExchange;

    private final DispatcherLookupExtendedParams.DispatcherLookupExtended dispatcher;
    private final String dispatcherRestUrl;
    private final String dispatcherWsUrl;
    private final ProcessorWebsocketService.@Nullable WebSocketInfra wsInfra;
    private Enums.RequestToDispatcherType defaultTaskRequest = Enums.RequestToDispatcherType.both;

    private final MultiTenantedQueue<Enums.WebsocketEventType, RequestDispatcherForNewTaskEvent> DISPATCHER_REQUESTOR_MTQ =
        new MultiTenantedQueue<>(2, ConstsApi.SECONDS_1, true, null, this::handleRequestDispatcherForNewTaskEvent);

    public DispatcherRequestor(
        DispatcherUrl dispatcherUrl, Globals globals, ProcessorTaskService processorTaskService,
        ProcessorService processorService, MetadataParams metadataService, CurrentExecState currentExecState,
        DispatcherLookupExtendedParams dispatcherLookupExtendedService, ProcessorCommandProcessor processorCommandProcessor,
        DispatcherExchange dispatcherExchange, boolean websocketEnabled) {

        this.dispatcherUrl = dispatcherUrl;
        this.globals = globals;
        this.processorTaskService = processorTaskService;
        this.processorService = processorService;
        this.metadataService = metadataService;
        this.currentExecState = currentExecState;
        this.processorCommandProcessor = processorCommandProcessor;
        this.dispatcherExchange = dispatcherExchange;

        this.dispatcher = dispatcherLookupExtendedService.lookupExtendedMap.get(dispatcherUrl);
        if (dispatcher == null) {
            throw new IllegalStateException("777.030 Can't find dispatcher config for url " + dispatcherUrl);
        }
        dispatcherRestUrl = dispatcherUrl.url + REST_V1_URL + Consts.SERVER_REST_URL_V2;
        dispatcherWsUrl = getDispatcherWsUrl(dispatcherUrl);

        if (websocketEnabled && !dispatcher.dispatcherLookup.disabled) {
            wsInfra = new ProcessorWebsocketService.WebSocketInfra(
                dispatcherWsUrl,
                dispatcher.dispatcherLookup.getRestUsername(),
                dispatcher.dispatcherLookup.getRestPassword(),
                dispatcher::authHeader,
                this::consumeDispatcherEvent);
            wsInfra.runInfra();
        }
        else {
            wsInfra = null;
        }
    }

    static String getDispatcherWsUrl(DispatcherUrl dispatcherUrl) {
        final String url = dispatcherUrl.url + Consts.WS_DISPATCHER_URL;
        if (url.startsWith(HTTPS)) {
            return WSS_PROTOCOL + url.substring(HTTPS.length());
        }
        else if (url.startsWith(HTTP)) {
            return WS_PROTOCOL + url.substring(HTTP.length());
        }
        else {
            throw new IllegalStateException("777.040 Unknown protocol in url: " + url);
        }
    }

    private volatile boolean shutdown = false;

    @Override
    public boolean isShutdown() {
        return shutdown;
    }

    public void shutdown() {
        shutdown = true;
        if (wsInfra!=null) {
            wsInfra.destroy();
        }
        DISPATCHER_REQUESTOR_MTQ.shutdown();
    }

    private long lastRequestForMissingResources = 0;
    private long lastCheckForResendTaskOutputResource = 0;

    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final ReentrantReadWriteLock.WriteLock writeLock = lock.writeLock();

    private void withSync(Runnable function) {
        writeLock.lock();
        try {
            function.run();
        } finally {
            writeLock.unlock();
        }
    }

    private long messageId = 1;

    private void consumeDispatcherEvent(String event) {
        WebsocketEventParams params = WebsocketEventParamsUtils.BASE_UTILS.to(event);
        consumeDispatcherEvent(params);
    }

    /**
     * plan 081: an event from the Dispatcher - a STOMP frame after parsing (comm-remote), or the in-JVM @Async event
     * routed by DispatcherRequestorHolderService (comm-jvm)
     */
    public void consumeDispatcherEvent(WebsocketEventParams params) {
        DISPATCHER_REQUESTOR_MTQ.putToQueue(new RequestDispatcherForNewTaskEvent(params, messageId++));
    }

    private void handleRequestDispatcherForNewTaskEvent(RequestDispatcherForNewTaskEvent event) {
        if (isShutdown()) {
            return;
        }
        if (log.isInfoEnabled()) {
            int queueSize = DISPATCHER_REQUESTOR_MTQ.size(event.params.type);
            log.info("777.060 event {}:{}, msgId: {}, queue size: {}, from dispatcher via WS, {}",
                event.params.type, event.params.eventId, event.messageId, queueSize, dispatcherWsUrl);
        }
        if (event.params.type== Enums.WebsocketEventType.task) {
            requestNewTaskImmediately();
        }
        if (event.params.type== Enums.WebsocketEventType.function) {
            throw new IllegalStateException("777.090 Not implemented yet");
        }
    }

    private void requestNewTaskImmediately() {
        // if we received request via websocket, then downgrade default request type to main
        defaultTaskRequest = Enums.RequestToDispatcherType.main;
        proceedWithRequest(Enums.RequestToDispatcherType.task);
    }

    private void processDispatcherCommParamsYaml(ProcessorCommParamsYaml scpy, DispatcherUrl dispatcherUrl, DispatcherCommParamsYaml dispatcherYaml) {
        log.debug("777.120 DispatcherCommParamsYaml:\n{}", dispatcherYaml);
        withSync(() -> {
            processorCommandProcessor.processDispatcherCommParamsYaml(scpy, dispatcherUrl, dispatcherYaml);
        });
    }

    public void proceedWithRequest() {
        proceedWithRequest(defaultTaskRequest);
    }

    private void proceedWithRequest(Enums.RequestToDispatcherType taskRequest) {
        if (globals.testing || !globals.processor.enabled) {
            return;
        }
        if (dispatcher.dispatcherLookup.disabled) {
            log.warn("777.150 dispatcher {} is disabled", dispatcherUrl.url);
            return;
        }

        try {
            final ProcessorCommParamsYaml pcpy = prepareProcessorCommParamsYaml(taskRequest);
            if (!newRequest(pcpy)) {
                log.info("777.180 no new requests to {}", dispatcherUrl.url );
                return;
            }

            String yaml = ProcessorCommParamsYamlUtils.BASE_YAML_UTILS.toString(pcpy);

            if (isShutdown()) {
                return;
            }
            log.info("Start to request a dispatcher at {}, quotas: {}", dispatcherRestUrl, pcpy.request.currentQuota);
            final CommResult<String> commResult = dispatcherExchange.exchange(dispatcherUrl.url, yaml);
            if (isShutdown()) {
                return;
            }
            final String result = commResult.value();

            if (result == null) {
                log.warn("777.210 Dispatcher returned null as a result");
                return;
            }
            DispatcherCommParamsYaml dispatcherYaml = DispatcherCommParamsYamlUtils.BASE_YAML_UTILS.to(result);

            if (!dispatcherYaml.success) {
                log.error("777.240 Something wrong at the dispatcher {}. Check the dispatcher's logs for more info.", dispatcherUrl );
                return;
            }
            processDispatcherCommParamsYaml(pcpy, dispatcherUrl, dispatcherYaml);
        }
        catch (CustomInterruptedException e) {
            //
        }
        catch (Throwable e) {
            log.error("777.270 Error in fixedDelay(), url: {}, error: {}", dispatcherRestUrl, e.getMessage());
        }
    }

    private ProcessorCommParamsYaml prepareProcessorCommParamsYaml(Enums.RequestToDispatcherType taskRequest) {
        ProcessorCommParamsYaml pcpy = new ProcessorCommParamsYaml();

        ProcessorCommParamsYaml.ProcessorRequest r = pcpy.request;

        MetadataParamsYaml.ProcessorSession ps = metadataService.getProcessorSession(dispatcherUrl);
        final Long processorId = ps.processorId;
        final String sessionId = ps.sessionId;

        if (processorId == null || sessionId == null) {
            if (taskRequest.isMain) {
                r.requestProcessorId = new ProcessorCommParamsYaml.RequestProcessorId();
            }
            else {
                // return empty request in case when e need a new task but session wasn't initialized yet
                return pcpy;
            }
        }
        else {
            r.currentQuota = metadataService.currentQuota(dispatcherUrl.url);
            r.processorCommContext = new ProcessorCommParamsYaml.ProcessorCommContext(processorId, sessionId);

            if (System.currentTimeMillis() - lastRequestForMissingResources > 30_000) {
                r.checkForMissingOutputResources = new ProcessorCommParamsYaml.CheckForMissingOutputResources();
                lastRequestForMissingResources = System.currentTimeMillis();
            }
            for (Map.Entry<String, Long> entry : ps.cores.entrySet()) {
                String coreCode = entry.getKey();
                final Long coreId = entry.getValue();
                ProcessorCommParamsYaml.Core coreParams = new ProcessorCommParamsYaml.Core(coreCode, coreId, null);
                r.cores.add(coreParams);

                ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef core =
                        new ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef(dispatcherUrl, ps.dispatcherCode, processorId, coreCode, coreId);

                if (taskRequest.isTask) {
                    if (currentExecState.getCurrentInitState(dispatcherUrl)== Enums.ExecContextInitState.FULL) {
                        final boolean b = processorTaskService.isNeedNewTask(core);
                        if (b && dispatcher.schedule.isCurrentTimeActive()) {
                            // don't report about tasks which belong to finished execContext
                            final String taskIds = processorTaskService.findAllForCore(core).stream()
                                .filter(o -> currentExecState.notFinishedAndExists(dispatcher.dispatcherUrl, o.execContextId))
                                .map(o -> o.taskId.toString()).collect(Collectors.joining(","));
                            coreParams.requestTask = new ProcessorCommParamsYaml.RequestTask(dispatcher.dispatcherLookup.signatureRequired, taskIds);
                        }
                    }
                }

                if (taskRequest.isMain) {
                    // we have to pull new tasks from server constantly only if a list of execContextIds was initialized fully
                    if (currentExecState.getCurrentInitState(dispatcherUrl)== Enums.ExecContextInitState.FULL) {
                        if (System.currentTimeMillis() - lastCheckForResendTaskOutputResource > 30_000) {
                            // let's check variables for not completed and not sent yet tasks
                            List<ProcessorCoreTask> processorTasks = processorTaskService.findAllByCompletedIsFalse(core).stream()
                                .filter(t -> t.delivered && t.finishedOn != null && !t.output.allUploaded())
                                .filter(t -> currentExecState.notFinishedAndExists(core.dispatcherUrl, t.execContextId))
                                .collect(Collectors.toList());

                            List<ProcessorCommParamsYaml.ResendTaskOutputResourceResult.SimpleStatus> statuses = new ArrayList<>();
                            for (ProcessorCoreTask processorTask : processorTasks) {
                                for (ProcessorCoreTask.OutputStatus outputStatus : processorTask.output.outputStatuses) {
                                    statuses.add(new ProcessorCommParamsYaml.ResendTaskOutputResourceResult.SimpleStatus(
                                            processorTask.taskId, outputStatus.variableId,
                                            processorService.resendTaskOutputResources(core, processorTask.taskId, outputStatus.variableId))
                                    );
                                }
                            }
                            pcpy.addResendTaskOutputResourceResult(statuses);
                            lastCheckForResendTaskOutputResource = System.currentTimeMillis();
                        }
                    }
                    pcpy.addReportTaskProcessingResult(processorTaskService.reportTaskProcessingResult(core));
                }
            }
        }
        return pcpy;
    }

    private static boolean newRequest(ProcessorCommParamsYaml pcpy) {
        ProcessorCommParamsYaml.ProcessorRequest request = pcpy.request;
        boolean state = request.requestProcessorId!=null ||
                request.checkForMissingOutputResources!=null ||
                request.resendTaskOutputResourceResult!=null ||
                request.reportTaskProcessingResult!=null ||
                request.cores.stream().anyMatch(core -> Objects.nonNull(core.requestTask));

        return state;
    }

}


