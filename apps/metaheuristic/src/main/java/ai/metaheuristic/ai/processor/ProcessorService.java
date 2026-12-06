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

import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.exceptions.BreakFromLambdaException;
import ai.metaheuristic.ai.exceptions.VariableProviderException;
import ai.metaheuristic.ai.processor.actors.UploadVariableService;
import ai.metaheuristic.ai.processor.data.ProcessorData;
import ai.metaheuristic.ai.processor.processor_environment.ProcessorEnvironment;
import ai.metaheuristic.ai.processor.security.ProcessorKeyPair;
import ai.metaheuristic.ai.processor.sourcing.git.GitSourcingService;
import ai.metaheuristic.ai.processor.tasks.UploadVariableTask;
import ai.metaheuristic.ai.processor.variable_providers.VariableProvider;
import ai.metaheuristic.ai.processor.variable_providers.VariableProviderFactory;
import ai.metaheuristic.api.data.AssetFile;
import ai.metaheuristic.ai.utils.asset.AssetUtils;
import ai.metaheuristic.ai.yaml.communication.dispatcher.DispatcherCommParamsYaml;
import ai.metaheuristic.ai.yaml.communication.keep_alive.KeepAliveRequestParamYaml;
import ai.metaheuristic.ai.yaml.communication.processor.ProcessorCommParamsYaml;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupExtendedParams;
import ai.metaheuristic.ai.yaml.metadata.MetadataParamsYaml;
import ai.metaheuristic.ai.yaml.processor_task.ProcessorCoreTask;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import ai.metaheuristic.commons.dispatcher_schedule.DispatcherSchedule;
import ai.metaheuristic.commons.yaml.env.EnvParamsYaml;
import ai.metaheuristic.commons.yaml.task.TaskParamsYamlUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.NotImplementedException;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

import java.net.InetAddress;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;

/**
 * <p>Error code prefix: {@code 01.749.} (unique to this class).
 */
@Service
@Slf4j
@Profile("processor")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ProcessorService {

    private final Globals globals;
    private final ProcessorTaskService processorTaskService;
    private final UploadVariableService uploadResourceActor;
    private final ProcessorEnvironment processorEnvironment;
    private final VariableProviderFactory resourceProviderFactory;
    private final GitSourcingService gitSourcingService;
    private final CurrentExecState currentExecState;
    private final ProcessorKeyPair processorKeyPair;
    private final FinishedExecContextsService finishedExecContextsService;

//    @Value("${logging.file.name:#{null}}")
    @Value("#{ T(ai.metaheuristic.ai.utils.EnvProperty).toFile( environment.getProperty('logging.file.name' )) }")
    public Path logFile;

    KeepAliveRequestParamYaml.ProcessorStatus produceReportProcessorStatus(DispatcherSchedule schedule) {

        // TODO 2019-06-22 why sessionCreatedOn is System.currentTimeMillis()?
        // TODO 2019-08-29 why not? do we have to use a different type?
        // TODO 2020-11-14 or it's about using TimeZoned value?

        KeepAliveRequestParamYaml.ProcessorStatus status = new KeepAliveRequestParamYaml.ProcessorStatus(
                to(processorEnvironment.getProcessorEnv().envParams().getEnvParamsYaml()),
                gitSourcingService.gitStatusInfo,
                schedule.asString,
                "[unknown]", "[unknown]",
                logFile!=null && Files.exists(logFile),
                TaskParamsYamlUtils.UTILS.getDefault().getVersion(),
                globals.os, globals.processorPath.toAbsolutePath().toString(), null,
                null, null,   // Stage 4: publicKeySpki, keyFingerprint — assigned later in caller
                null);        // kemPublicKeySpki — assigned below

        try {
            InetAddress inetAddress = InetAddress.getLocalHost();
            status.ip = inetAddress.getHostAddress();
            status.host = inetAddress.getHostName();
        } catch (UnknownHostException e) {
            log.error("749.010 Error", e);
            status.addError(ExceptionUtils.getStackTrace(e));
        }

        // Stage 4: send the Processor's RSA public key on every keep-alive so Dispatcher
        // can encrypt workload secrets for this Processor's current in-memory keypair.
        try {
            byte[] spki = processorKeyPair.getPublicKeySpki();
            status.publicKeySpki = Base64.getEncoder().encodeToString(spki);
            status.keyFingerprint = sha256Hex(spki);
            // the ML-KEM half of the hybrid SealedSecret v2; generated together with the RSA key,
            // so the RSA fingerprint above changes whenever this one does
            status.kemPublicKeySpki = Base64.getEncoder().encodeToString(processorKeyPair.getKemPublicKeySpki());
        } catch (Exception e) {
            log.error("749.020 Failed to attach public key to keep-alive", e);
            status.addError(ExceptionUtils.getStackTrace(e));
        }

        return status;
    }

    private static String sha256Hex(byte[] data) throws NoSuchAlgorithmException {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(md.digest(data));
    }

    private static KeepAliveRequestParamYaml.Env to(EnvParamsYaml envYaml) {
        KeepAliveRequestParamYaml.Env t = new KeepAliveRequestParamYaml.Env();
        t.mirrors.putAll(envYaml.mirrors);
        envYaml.envs.forEach(env -> t.envs.put(env.code, env.exec));
        envYaml.disk.stream().map(o->new KeepAliveRequestParamYaml.DiskStorage(o.code, o.path)).collect(Collectors.toCollection(() -> t.disk));
        initQuotas(envYaml, t.quotas);
        return t;
    }

    private static void initQuotas(EnvParamsYaml envYaml, KeepAliveRequestParamYaml.Quotas t) {
        t.limit = envYaml.quotas.limit;
        t.disabled = envYaml.quotas.disabled;
        t.defaultValue = envYaml.quotas.defaultValue;
        envYaml.quotas.values.stream()
                .map(o->new KeepAliveRequestParamYaml.Quota(o.tag, o.amount, DispatcherSchedule.createDispatcherSchedule(o.processingTime).isCurrentTimeInactive()))
                .collect(Collectors.toCollection(()->t.values));
    }

    /**
     * mark tasks as delivered.
     * By delivering it means that result of exec was delivered to dispatcher
     *
     * @param ref ProcessorData.ProcessorCodeAndIdAndDispatcherUrlRef
     * @param ids List&lt;String> list if task ids
     */
    public void markAsDelivered(ProcessorData.ProcessorCodeAndIdAndDispatcherUrlRef ref, List<Long> ids) {
        for (Long taskId : ids) {
            List<String> coreCodes = processorTaskService.findCoreCodesWithTaskId(taskId);
            for (String coreCode : coreCodes) {
                ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef core = processorEnvironment.getProcessorEnv().metadataParams().getCoreRef(coreCode, ref.dispatcherUrl);
                if (core==null) {
                    continue;

                }
                processorTaskService.setDelivered(core, taskId);
            }
        }
    }

    public void assignTasks(ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef core, DispatcherCommParamsYaml.AssignedTask task) {
        // each of these locks itself - CurrentExecState and FinishedExecContextsService their state, createTask() the task,
        // so there is no lock here: a nested lock of the same task isn't allowed
        currentExecState.registerDelta(core.dispatcherUrl, task.execContextId, task.state);
        finishedExecContextsService.registerDelta(core.dispatcherUrl, task.execContextId, task.state);
        processorTaskService.createTask(core, task);
    }

    @Nullable
    public List<ProcessorCommParamsYaml.ResendTaskOutputResourceResult.SimpleStatus> getResendTaskOutputResourceResultStatus(
            ProcessorData.ProcessorCodeAndIdAndDispatcherUrlRef ref, DispatcherCommParamsYaml.DispatcherResponse response) {
        if (response.resendTaskOutputs==null || response.resendTaskOutputs.resends.isEmpty()) {
            return null;
        }
        List<ProcessorCommParamsYaml.ResendTaskOutputResourceResult.SimpleStatus> statuses = new ArrayList<>();
        for (DispatcherCommParamsYaml.ResendTaskOutput output : response.resendTaskOutputs.resends) {
            List<String> coreCodes = processorTaskService.findCoreCodesWithTaskId(output.taskId);
            if (coreCodes.size()>1) {
                log.warn("749.030 Server needs to re-send task output but task #{} has allocated in more than one core, number of copies: {}",
                    output.taskId, coreCodes.size());
            }
            for (String coreCode : coreCodes) {
                ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef core = processorEnvironment.getProcessorEnv().metadataParams().getCoreRef(coreCode, ref.dispatcherUrl);
                if (core==null) {
                    continue;
                }
                Enums.ResendTaskOutputResourceStatus status = resendTaskOutputResources(core, output.taskId, output.variableId);
                statuses.add( new ProcessorCommParamsYaml.ResendTaskOutputResourceResult.SimpleStatus(output.taskId, output.variableId, status));
            }
        }
        return statuses;
    }

    /**
     * The uploads of outputs a stop lost - found by ProcessorTaskService while loading the Tasks at startup
     * ({@link ProcessorTaskService#recoveryAtLoad}), queued here once the Processor is up: the upload actor and the Dispatcher
     * lookups are ready then. An upload of a Task the Dispatcher has reset comes back TASK_WAS_RESET and UploadVariableService
     * deletes the Task - its core is free again either way.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void uploadOutputsLostAtStop() {
        for (ProcessorTaskService.UploadAfterLoad u : processorTaskService.drainUploadsAfterLoad()) {
            for (Long variableId : u.variableIds()) {
                final Enums.ResendTaskOutputResourceStatus status = resendTaskOutputResources(u.core(), u.taskId(), variableId);
                log.info("01.749.200 task #{}, output #{}: the upload lost at a stop is queued again, status {}", u.taskId(), variableId, status);
            }
        }
    }

    public Enums.ResendTaskOutputResourceStatus resendTaskOutputResources(ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef core, Long taskId, Long variableId) {
        ProcessorCoreTask task = processorTaskService.findByIdForCore(core, taskId);
        if (task==null) {
            return Enums.ResendTaskOutputResourceStatus.TASK_NOT_FOUND;
        }
        final TaskParamsYaml taskParamYaml = TaskParamsYamlUtils.UTILS.to(task.getParams());
        Path taskDir = processorTaskService.prepareTaskDir(core, taskId);

        for (TaskParamsYaml.OutputVariable outputVariable : taskParamYaml.task.outputs) {
            if (!outputVariable.id.equals(variableId)) {
                continue;
            }
            Enums.ResendTaskOutputResourceStatus status;
            switch (outputVariable.sourcing) {
                case dispatcher:
                    status = scheduleSendingToDispatcher(core, taskId, taskDir, outputVariable);
                    break;
                case disk:
                case git:
                case inline:
                default:
                    throw new NotImplementedException("749.060 need to set 'uploaded' in params for this variableId");
            }
            if (status!=Enums.ResendTaskOutputResourceStatus.SEND_SCHEDULED) {
                return status;
            }
        }
        return Enums.ResendTaskOutputResourceStatus.SEND_SCHEDULED;
    }

    private Enums.ResendTaskOutputResourceStatus scheduleSendingToDispatcher(ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef core, Long taskId, Path taskDir, TaskParamsYaml.OutputVariable outputVariable) {
        final AssetFile assetFile = AssetUtils.prepareOutputAssetFile(taskDir, outputVariable.id.toString());

        // is this variable prepared?
        if (assetFile.isError || !assetFile.isContent) {
            log.warn("749.090 Variable wasn't found. Considering that this task is broken, {}", assetFile);
            processorTaskService.markAsFinishedWithError(core, taskId,
                    "749.120 Variable #"+outputVariable.id+" wasn't found. Considering that this task is broken");

            processorTaskService.setCompleted(core, taskId);
            return Enums.ResendTaskOutputResourceStatus.VARIABLE_NOT_FOUND;
        }

        final DispatcherLookupExtendedParams.DispatcherLookupExtended dispatcher =
                processorEnvironment.getProcessorEnv().dispatcherLookupExtendedService().lookupExtendedMap.get(core.dispatcherUrl);

        UploadVariableTask uploadResourceTask = new UploadVariableTask(taskId, assetFile.file, outputVariable.id, core, dispatcher.dispatcherLookup);
        uploadResourceActor.add(uploadResourceTask);

        return Enums.ResendTaskOutputResourceStatus.SEND_SCHEDULED;
    }

    public ProcessorData.ResultOfChecking checkForPreparingVariables(
            ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef core, ProcessorCoreTask task, MetadataParamsYaml.ProcessorSession processorState,
            TaskParamsYaml taskParamYaml, DispatcherLookupExtendedParams.DispatcherLookupExtended dispatcher, Path taskDir) {
        ProcessorData.ResultOfChecking result = new ProcessorData.ResultOfChecking();
        if (!core.dispatcherUrl.url.equals(task.dispatcherUrl)) {
            throw new IllegalStateException("(!core.dispatcherUrl.url.equals(task.dispatcherUrl))");
        }
        try {
            taskParamYaml.task.inputs.forEach(input -> {
                VariableProvider resourceProvider = resourceProviderFactory.getVariableProvider(input.sourcing);
                if (input.empty || task.empty.isEmpty(input.id.toString())) {
                    // variable is nullified/empty — no data to download
                    return;
                }

                // the method prepareForDownloadingVariable() is creating a list dynamically. So don't cache the result
                List<AssetFile> assetFiles = resourceProvider.prepareForDownloadingVariable(core, taskDir, dispatcher, task, processorState, input);
                for (AssetFile assetFile : assetFiles) {
                    // is this resource prepared?
                    if (assetFile.isError || !assetFile.isContent) {
                        result.isAllLoaded = false;
                        break;
                    }
                }
            });
        }
        catch (BreakFromLambdaException e) {
            processorTaskService.markAsFinishedWithError(core, task.taskId, e.getMessage());
            result.isError = true;
            return result;
        }
        catch (VariableProviderException e) {
            log.error("749.150 Error", e);
            processorTaskService.markAsFinishedWithError(core, task.taskId, e.toString());
            result.isError = true;
            return result;
        }
        if (result.isError) {
            return result;
        }
        if (!result.isAllLoaded) {
            if (task.assetsPrepared) {
                processorTaskService.markAsAssetPrepared(core, task.taskId, false);
            }
            result.isError = true;
            return result;
        }
        //noinspection ConstantConditions
        result.isError = false;
        return result;
    }

    public boolean checkOutputResourceFile(ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef core, ProcessorCoreTask task, TaskParamsYaml taskParamYaml, DispatcherLookupExtendedParams.DispatcherLookupExtended dispatcher, Path taskDir) {
        for (TaskParamsYaml.OutputVariable outputVariable : taskParamYaml.task.outputs) {
            try {
                VariableProvider resourceProvider = resourceProviderFactory.getVariableProvider(outputVariable.sourcing);

                //noinspection unused
                Path outputResourceFile = resourceProvider.getOutputVariableFromFile(core, taskDir, dispatcher, task, outputVariable);
            } catch (VariableProviderException e) {
                final String msg = "749.180 Error: " + e.getMessage();
                log.error(msg, e);
                processorTaskService.markAsFinishedWithError(core, task.taskId, msg);
                return false;
            }
        }
        return true;
    }
}
