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

package ai.metaheuristic.ai.preparing;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.execution_gate.ExecutionGateService;
import ai.metaheuristic.api.EnumsApi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The shared Processor's Function readiness in the Spring context a test class runs in.
 *
 * <p>{@code PreparingCore.sharedCodeData} - the shared Processor, its cores and Functions - is built once per JVM, by
 * the first test class that needs it, and the readiness of its Functions is recorded at that moment into the
 * {@code ExecutionGateService} of that class's context. The readiness is in-memory state of a bean, and a full run
 * holds more than one context: a test class running in another context finds the shared Processor ready for none of
 * the Functions, and an external Task is never handed out to it ({@code 317.123}, {@code functions_not_ready}).
 * Seen with {@code TestTaskRequest} run after {@code SourceCodeStartedExecContextsTest} in one JVM:
 * {@code 01.320.100 function function-01:1.1 at processor #1 isn't ready}.
 *
 * <p>Such a context is reproduced in this one: the readiness of the shared Functions is dropped through the gate's own
 * {@code forgetFunctionReadiness}, then the harness's {@code @BeforeEach} runs again.
 *
 * <p>Date: 12/18/2026
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class SharedProcessorFunctionReadinessTest extends PreparingSourceCode {

    /** The Functions the shared Processor reports ready - the ones the harness records for it. */
    private static final List<String> SHARED_FUNCTIONS = List.of(
            PreparingConsts.TEST_FIT_FUNCTION, PreparingConsts.TEST_PREDICT_FUNCTION,
            "function-01:1.1", "function-02:1.1", "function-03:1.1", "function-04:1.1", "function-05:1.1");

    @Autowired private ExecutionGateService executionGateService;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/source_code/yaml/default-source-code-for-testing.yaml", EnumsApi.SourceCodeLang.yaml, null);
    }

    @Test
    public void test_sharedProcessorIsReady_inAContextWithoutItsReport() {
        final Long processorId = preparingCodeData.processor.getId();
        SHARED_FUNCTIONS.forEach(executionGateService::forgetFunctionReadiness);
        try {
            beforePreparingCore();

            final List<String> notReady = SHARED_FUNCTIONS.stream()
                    .filter(f -> !executionGateService.isProcessorReady(f, processorId))
                    .toList();
            assertEquals(List.of(), notReady,
                    "Functions the shared Processor #" + processorId + " isn't ready for, after the harness's @BeforeEach");
        }
        finally {
            // this context's report as the harness recorded it, for the test classes that run in it after this one
            SHARED_FUNCTIONS.forEach(f -> executionGateService.recordFunctionReadiness(f, processorId));
        }
    }
}
