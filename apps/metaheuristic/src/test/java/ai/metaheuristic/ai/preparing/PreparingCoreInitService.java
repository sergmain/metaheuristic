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

package ai.metaheuristic.ai.preparing;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.dispatcher.beans.Experiment;
import ai.metaheuristic.ai.dispatcher.beans.Processor;
import ai.metaheuristic.ai.dispatcher.beans.ProcessorCore;
import ai.metaheuristic.ai.dispatcher.experiment.ExperimentCache;
import ai.metaheuristic.ai.dispatcher.internal_functions.TaskWithInternalContextEventService;
import ai.metaheuristic.ai.dispatcher.processor.ProcessorSyncService;
import ai.metaheuristic.ai.dispatcher.processor.ProcessorTopLevelService;
import ai.metaheuristic.ai.dispatcher.processor.ProcessorTxService;
import ai.metaheuristic.ai.dispatcher.processor_core.ProcessorCoreTxService;
import ai.metaheuristic.ai.dispatcher.repositories.ExperimentRepository;
import ai.metaheuristic.ai.dispatcher.test.tx.TxSupportForTestingService;
import ai.metaheuristic.ai.dispatcher.test.tx.TxTestingTopLevelService;
import ai.metaheuristic.ai.yaml.core_status.CoreStatusYaml;
import ai.metaheuristic.ai.yaml.processor_status.ProcessorStatusYaml;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.CommonConsts;
import ai.metaheuristic.commons.utils.GtiUtils;
import ai.metaheuristic.commons.yaml.task.TaskParamsYamlUtils;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;


/**
 * @author Serge
 * Date: 1/6/2022
 * Time: 2:57 PM
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class PreparingCoreInitService {

    private final ExperimentRepository experimentRepository;
    private final TxTestingTopLevelService txTestingTopLevelService;
    private final ExperimentCache experimentCache;
    private final ProcessorTopLevelService processorTopLevelService;
    private final ProcessorTxService processorTxService;
    private final TxSupportForTestingService txSupportForTestingService;
    private final ProcessorCoreTxService processorCoreService;
    private final TaskWithInternalContextEventService taskWithInternalContextEventService;
    private final ai.metaheuristic.ai.dispatcher.execution_gate.ExecutionGateService executionGateService;

    /** The Functions the shared Processor reports ready. */
    private static final List<String> SHARED_READY_FUNCTIONS = List.of(
            PreparingConsts.TEST_FIT_FUNCTION, PreparingConsts.TEST_PREDICT_FUNCTION,
            "function-01:1.1", "function-02:1.1", "function-03:1.1", "function-04:1.1", "function-05:1.1");

    /**
     * Records the shared Processor's report of its ready Functions in this context's ExecutionGateService. The readiness
     * is in-memory state of the bean, so every Spring context the shared infra is used in needs the report - while the
     * infra itself is built once per JVM.
     */
    public void recordSharedFunctionReadiness(Long processorId) {
        SHARED_READY_FUNCTIONS.forEach(f -> executionGateService.recordFunctionReadiness(f, processorId));
    }

    @SneakyThrows
    public PreparingData.PreparingCodeData beforePreparingCore() {
        PreparingData.PreparingCodeData data = new PreparingData.PreparingCodeData();

        long mills;

        Long experimentId = experimentRepository.findIdByCode(PreparingConsts.TEST_EXPERIMENT_CODE_01);
        Experiment e = experimentId!=null ? experimentCache.findById(experimentId) : null;
        if (e!=null) {
            experimentCache.delete(e);
        }

        ProcessorStatusYaml.Env envYaml = new ProcessorStatusYaml.Env();
        envYaml.quotas.disabled = true;

        envYaml.getEnvs().put("python-3", "C:\\Anaconda3\\envs\\python-36\\python.exe" );
        envYaml.getEnvs().put("java-17", "/path/to/java-17" );
        envYaml.getEnvs().put("env-function-01:1.1", "python.exe" );
        envYaml.getEnvs().put("env-function-02:1.1", "python.exe" );
        envYaml.getEnvs().put("env-function-03:1.1", "python.exe" );
        envYaml.getEnvs().put("env-function-04:1.1", "python.exe" );
        envYaml.getEnvs().put("env-function-05:1.1", "python.exe" );

        ProcessorStatusYaml ss = new ProcessorStatusYaml(envYaml,
                new GtiUtils.GitStatusInfo(EnumsApi.GitStatus.not_found), "",
                ""+ UUID.randomUUID(), System.currentTimeMillis(),
                Consts.UNKNOWN_INFO, Consts.UNKNOWN_INFO, null, false,
                TaskParamsYamlUtils.UTILS.getDefault().getVersion(), EnumsApi.OS.unknown, Consts.UNKNOWN_INFO, null,
                null, null, null, null);  // Stage 4: publicKeySpki, keyFingerprint + kemPublicKeySpki + functions
        final String description = "Test processor. Must be deleted automatically";
        final String descriptionCore = "Test processor core. Must be deleted automatically";

        mills = System.currentTimeMillis();
        log.info("Start processorRepository.saveAndFlush()");


        // Prepare processor
        data.processor = processorTxService.createProcessor(description, null, ss);
        log.info("processorRepository.save() was finished for {} milliseconds", System.currentTimeMillis() - mills);

        recordSharedFunctionReadiness(data.processor.id);


        // Prepare processor's cores
        CoreStatusYaml csy1 = new CoreStatusYaml("/home/core-1", null, null);
        data.core1 = processorTxService.createProcessorCore(descriptionCore, csy1, data.processor.id);

        CoreStatusYaml csy2 = new CoreStatusYaml("/home/core-2", null, null);
        data.core2 = processorTxService.createProcessorCore(descriptionCore, csy2, data.processor.id);

        // Prepare functions
        data.fitFunction = txTestingTopLevelService.getOrCreateFunction(PreparingConsts.TEST_FIT_FUNCTION, CommonConsts.FIT_TYPE, "fit-filename.txt");
        data.predictFunction = txTestingTopLevelService.getOrCreateFunction(PreparingConsts.TEST_PREDICT_FUNCTION, CommonConsts.PREDICT_TYPE, "predict-filename.txt");

        System.out.println("Was inited correctly");

        return data;
    }

    public void afterPreparingCore(PreparingData.@Nullable PreparingCodeData preparingCodeData) {
        long mills = System.currentTimeMillis();
        log.info("Start afterPreparingCore()");
        if (preparingCodeData!=null) {
            if (preparingCodeData.core1 != null) {
                try {
                    processorTopLevelService.deleteProcessorCoreById(preparingCodeData.core1.getId());
                } catch (Throwable throwable) {
                    throwable.printStackTrace();
                }
            }
            if (preparingCodeData.core2 != null) {
                try {
                    processorTopLevelService.deleteProcessorCoreById(preparingCodeData.core2.getId());
                } catch (Throwable throwable) {
                    throwable.printStackTrace();
                }
            }
            if (preparingCodeData.processor != null) {
                try {
                    processorTopLevelService.deleteProcessorById(preparingCodeData.processor.getId());
                } catch (Throwable throwable) {
                    throwable.printStackTrace();
                }
            }
            if (preparingCodeData.predictFunction != null) {
                try {
                    txSupportForTestingService.deleteFunctionById(preparingCodeData.predictFunction.getId());
                } catch (Throwable throwable) {
                    throwable.printStackTrace();
                }
            }
            if (preparingCodeData.fitFunction != null) {
                try {
                    txSupportForTestingService.deleteFunctionById(preparingCodeData.fitFunction.getId());
                } catch (Throwable throwable) {
                    throwable.printStackTrace();
                }
            }

            deleteProcessorCore(preparingCodeData.core1);
            deleteProcessorCore(preparingCodeData.core2);
            deleteProcessor(preparingCodeData.processor);
        }

        taskWithInternalContextEventService.clearQueue();
        System.out.println("afterPreparingCore() Was finished correctly");
        log.info("after() was finished for {} milliseconds", System.currentTimeMillis() - mills);


    }
    // V3: per-test reset of TRANSIENT (non-DB) state only. The shared context/DB is never
    // recreated and the infra is never deleted; we just drain the in-memory internal-task queue
    // so queued events from one @Test don't bleed into the next.
    public void resetTransientStatePerTest() {
        taskWithInternalContextEventService.clearQueue();
    }

    private void deleteProcessorCore(@Nullable ProcessorCore s) {
        if (s!=null) {
            try {
                ProcessorSyncService.getWithSyncVoid(s.processorId, ()->processorCoreService.deleteProcessorCoreById(s.id));
            } catch (Throwable th) {
                log.error("Error", th);
            }
        }
    }

    private void deleteProcessor(@Nullable Processor s) {
        if (s!=null) {
            try {
                processorTopLevelService.deleteProcessorById(s.id);
            } catch (Throwable th) {
                log.error("Error", th);
            }
        }
    }


}
