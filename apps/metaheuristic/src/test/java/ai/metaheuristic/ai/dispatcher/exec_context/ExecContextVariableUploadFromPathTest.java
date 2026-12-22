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

package ai.metaheuristic.ai.dispatcher.exec_context;

import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.southbridge.UploadResult;
import ai.metaheuristic.ai.dispatcher.task.TaskProviderTopLevelService;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.ai.preparing.FeatureMethods;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeService;
import ai.metaheuristic.ai.yaml.communication.dispatcher.DispatcherCommParamsYaml;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 081, Phase 8 - {@link ExecContextVariableTopLevelService#uploadVariable(Path, Long, Long)}, the servlet-free
 * upload entry a Processor in the Dispatcher's JVM (comm-jvm) calls.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecContextVariableUploadFromPathTest extends FeatureMethods {

    @Autowired private ExecContextVariableTopLevelService execContextVariableTopLevelService;
    @Autowired private PreparingSourceCodeService preparingSourceCodeService;
    @Autowired private TaskProviderTopLevelService taskProviderTopLevelService;
    @Autowired private TaskRepository taskRepository;
    @Autowired private VariableTxService variableTxService;
    @Autowired private VariableRepository variableRepository;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/source_code/yaml/default-source-code-for-testing.yaml", EnumsApi.SourceCodeLang.yaml, null);
    }

    @Test
    public void test_uploadFromPath_initsVariableWithTheSameBytes(@TempDir Path tempDir) throws Exception {
        step_0_0_produce_tasks_and_start();

        final PreparingData.ProcessorIdAndCoreIds processorIdAndCoreIds = preparingSourceCodeService.step_1_0_init_session_id(preparingCodeData.processor.getId());
        preparingSourceCodeService.step_1_1_register_function_statuses(processorIdAndCoreIds, preparingSourceCodeData, preparingCodeData);

        preparingSourceCodeService.findTaskForRegisteringInQueueAndWait(getExecContextForTest());

        final AtomicReference<DispatcherCommParamsYaml.AssignedTask> tRef = new AtomicReference<>();
        await()
            .atMost(Duration.ofSeconds(60))
            .pollInterval(Duration.ofMillis(500))
            .until(()-> {
                final DispatcherCommParamsYaml.AssignedTask t = taskProviderTopLevelService.findTask(processorIdAndCoreIds.coreId1, false);
                tRef.set(t);
                return t!=null;
            });
        final Long taskId = tRef.get().taskId;

        // the Processor reports its result before it uploads the output
        storeConsoleResultAsOk(processorIdAndCoreIds);

        final TaskImpl task = taskRepository.findByIdReadOnly(taskId);
        assertNotNull(task, "PRE: Task #" + taskId + " must exist");
        final TaskParamsYaml.OutputVariable output = task.getTaskParamsYaml().task.outputs.stream()
            .filter(o->o.sourcing==EnumsApi.DataSourcing.dispatcher)
            .findFirst().orElse(null);
        assertNotNull(output, "PRE: Task #" + taskId + " must have a dispatcher-sourced output");
        final Variable before = variableRepository.findByIdAsSimple(output.id);
        assertNotNull(before, "PRE: Variable #" + output.id + " must exist");
        assertFalse(before.inited, "PRE: Variable #" + output.id + " must not be inited yet");

        final String content = "output uploaded from a path " + UUID.randomUUID();
        final Path file = tempDir.resolve("output-" + output.id + ".txt");
        Files.writeString(file, content, StandardCharsets.UTF_8);

        final UploadResult result = execContextVariableTopLevelService.uploadVariable(file, taskId, output.id);

        assertEquals(Enums.UploadVariableStatus.OK, result.status, "upload from a path, error: " + result.error);
        final Variable after = variableRepository.findByIdAsSimple(output.id);
        assertNotNull(after);
        assertTrue(after.inited, "Variable #" + output.id + " must be inited after the upload");
        assertEquals(content, variableTxService.getVariableDataAsString(output.id), "Variable #" + output.id + " content");
        assertTrue(Files.exists(file), "the uploaded file belongs to the caller and stays where it was");
    }

    @Test
    public void test_uploadFromPath_zeroLengthFile(@TempDir Path tempDir) throws Exception {
        final Path file = tempDir.resolve("empty.bin");
        Files.write(file, new byte[0]);

        // the size is checked before the Task and the Variable are looked up - no ExecContext is needed
        final UploadResult result = execContextVariableTopLevelService.uploadVariable(file, Long.MAX_VALUE, Long.MAX_VALUE);

        assertEquals(Enums.UploadVariableStatus.UNRECOVERABLE_ERROR, result.status);
        assertNotNull(result.error);
        assertTrue(result.error.startsWith("440.182 "), "error: " + result.error);
    }
}
