/*
 * Metaheuristic, Copyright (C) 2017-2026, Innovation platforms, LLC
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

package ai.metaheuristic.ai.processor.comm.jvm;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.MhSharedItTest;
import ai.metaheuristic.ai.dispatcher.processor.ProcessorTopLevelService;
import ai.metaheuristic.ai.dispatcher.secret.SealedSecretService;
import ai.metaheuristic.ai.dispatcher.southbridge.SouthbridgeService;
import ai.metaheuristic.ai.functions.FunctionRepositoryDispatcherService;
import ai.metaheuristic.ai.yaml.communication.dispatcher.DispatcherCommParamsYaml;
import ai.metaheuristic.ai.yaml.communication.dispatcher.DispatcherCommParamsYamlUtils;
import ai.metaheuristic.ai.yaml.communication.keep_alive.KeepAliveRequestParamYaml;
import ai.metaheuristic.ai.yaml.communication.keep_alive.KeepAliveRequestParamYamlUtils;
import ai.metaheuristic.ai.yaml.communication.keep_alive.KeepAliveResponseParamYaml;
import ai.metaheuristic.ai.yaml.communication.keep_alive.KeepAliveResponseParamYamlUtils;
import ai.metaheuristic.ai.yaml.communication.processor.ProcessorCommParamsYaml;
import ai.metaheuristic.ai.yaml.communication.processor.ProcessorCommParamsYamlUtils;
import ai.metaheuristic.api.ConstsApi;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.CommStatus;
import ai.metaheuristic.commons.comm.SealedSecret;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 081, Phase 10 - comm-jvm's request and sealed-secret channels over the harness's real Dispatcher beans.
 * The comm-jvm classes are built with new: the harness runs no Processor and no comm-jvm profile.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class CommJvmExchangeTest extends MhSharedItTest {

    private static final String JVM_URL = "http://localhost:64967";

    @Autowired private SouthbridgeService southbridgeService;
    @Autowired private FunctionRepositoryDispatcherService functionRepositoryDispatcherService;
    @Autowired private SealedSecretService sealedSecretService;
    @Autowired private ProcessorTopLevelService processorTopLevelService;

    private @Nullable Long processorId = null;

    @AfterEach
    public void deleteProcessor() {
        if (processorId!=null) {
            processorTopLevelService.deleteProcessorById(processorId);
            processorId = null;
        }
    }

    private Long requestProcessorId(JvmDispatcherExchange exchange) {
        final ProcessorCommParamsYaml pcpy = new ProcessorCommParamsYaml();
        pcpy.request.requestProcessorId = new ProcessorCommParamsYaml.RequestProcessorId();

        final CommResult<String> result = exchange.exchange(JVM_URL, ProcessorCommParamsYamlUtils.BASE_YAML_UTILS.toString(pcpy));

        assertEquals(CommStatus.OK, result.status());
        assertNotNull(result.value());
        final DispatcherCommParamsYaml d = DispatcherCommParamsYamlUtils.BASE_YAML_UTILS.to(result.value());
        assertTrue(d.success);
        final DispatcherCommParamsYaml.AssignedProcessorId assignedProcessorId = d.response.getAssignedProcessorId();
        assertNotNull(assignedProcessorId, "the response must assign a processorId");
        assertNotNull(assignedProcessorId.getAssignedProcessorId());
        assertNotNull(assignedProcessorId.getAssignedSessionId());
        return Long.valueOf(assignedProcessorId.getAssignedProcessorId());
    }

    @Test
    public void test_exchange_assignsProcessorId() {
        final JvmDispatcherExchange exchange = new JvmDispatcherExchange(southbridgeService, functionRepositoryDispatcherService);

        processorId = requestProcessorId(exchange);

        assertTrue(processorId > 0);
    }

    @Test
    public void test_keepAlive_returnsParseableResponse() {
        final JvmDispatcherExchange exchange = new JvmDispatcherExchange(southbridgeService, functionRepositoryDispatcherService);
        processorId = requestProcessorId(exchange);

        final KeepAliveRequestParamYaml karpy = new KeepAliveRequestParamYaml();
        karpy.processor.processorCode = ConstsApi.DEFAULT_PROCESSOR_CODE;
        karpy.processor.processorCommContext = new KeepAliveRequestParamYaml.ProcessorCommContext(processorId, null);

        final CommResult<String> result = exchange.keepAlive(JVM_URL, KeepAliveRequestParamYamlUtils.BASE_YAML_UTILS.toString(karpy));

        assertEquals(CommStatus.OK, result.status());
        assertNotNull(result.value());
        final KeepAliveResponseParamYaml response = KeepAliveResponseParamYamlUtils.BASE_YAML_UTILS.to(result.value());
        assertNotNull(response);
        assertTrue(response.success);
    }

    @Test
    public void test_exchange_blankRequest_isRejectedAsTheControllerDoes() {
        final JvmDispatcherExchange exchange = new JvmDispatcherExchange(southbridgeService, functionRepositoryDispatcherService);

        final CommResult<String> result = exchange.exchange(JVM_URL, " ");

        assertEquals(CommStatus.OTHER, result.status());
        assertEquals("400", result.detail());
    }

    @Test
    public void test_sealedSecret_processorNotEnrolled_isNotFound() {
        final JvmDispatcherExchange exchange = new JvmDispatcherExchange(southbridgeService, functionRepositoryDispatcherService);
        processorId = requestProcessorId(exchange);
        final JvmSealedSecretAccess sealedSecretAccess = new JvmSealedSecretAccess(sealedSecretService);

        // a Processor that just got its id has reported no public key - it isn't enrolled
        final CommResult<SealedSecret> result = sealedSecretAccess.sealedSecret(JVM_URL, processorId, 2L, "openai_api_key");

        assertEquals(CommStatus.NOT_FOUND, result.status());
        assertNull(result.value());
    }
}
