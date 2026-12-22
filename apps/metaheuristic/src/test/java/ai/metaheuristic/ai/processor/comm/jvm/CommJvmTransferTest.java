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

import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextVariableTopLevelService;
import ai.metaheuristic.ai.dispatcher.function.FunctionService;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.southbridge.SouthbridgeService;
import ai.metaheuristic.ai.dispatcher.task.TaskProviderTopLevelService;
import ai.metaheuristic.ai.preparing.FeatureMethods;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCodeService;
import ai.metaheuristic.ai.utils.cleaner.CleanerInfo;
import ai.metaheuristic.ai.yaml.communication.dispatcher.DispatcherCommParamsYaml;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.CommStatus;
import ai.metaheuristic.commons.comm.ContextInfo;
import ai.metaheuristic.commons.comm.UploadOutcome;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 081, Phase 11 - comm-jvm's Variable transfer and asset channels over the harness's real Dispatcher beans.
 * The comm-jvm classes are built with new: the harness runs no Processor and no comm-jvm profile.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class CommJvmTransferTest extends FeatureMethods {

    private static final String JVM_URL = "http://localhost:64967";

    @Autowired private Globals globals;
    @Autowired private SouthbridgeService southbridgeService;
    @Autowired private ExecContextVariableTopLevelService execContextVariableTopLevelService;
    @Autowired private FunctionService functionService;
    @Autowired private PreparingSourceCodeService preparingSourceCodeService;
    @Autowired private TaskProviderTopLevelService taskProviderTopLevelService;
    @Autowired private TaskRepository taskRepository;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/source_code/yaml/default-source-code-for-testing.yaml", EnumsApi.SourceCodeLang.yaml, null);
    }

    private record TaskAndOutput(Long taskId, Long variableId) {}

    /** a Task assigned to the test's Processor, its result reported, and its first dispatcher-sourced output */
    private TaskAndOutput assignedTaskWithOutput() {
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
        storeConsoleResultAsOk(processorIdAndCoreIds);

        final TaskImpl task = taskRepository.findByIdReadOnly(taskId);
        assertNotNull(task, "PRE: Task #" + taskId + " must exist");
        final TaskParamsYaml.OutputVariable output = task.getTaskParamsYaml().task.outputs.stream()
            .filter(o->o.sourcing==EnumsApi.DataSourcing.dispatcher)
            .findFirst().orElse(null);
        assertNotNull(output, "PRE: Task #" + taskId + " must have a dispatcher-sourced output");
        return new TaskAndOutput(taskId, output.id);
    }

    @Test
    public void test_upload_status_download_sameBytes(@TempDir Path tempDir) throws Exception {
        final JvmVariableTransfer transfer = new JvmVariableTransfer(southbridgeService, execContextVariableTopLevelService);
        final TaskAndOutput t = assignedTaskWithOutput();

        assertEquals("false", transfer.variableStatus(JVM_URL, t.variableId()).value(), "PRE: the output isn't inited yet");

        final String content = "comm-jvm transfer " + UUID.randomUUID();
        final Path src = tempDir.resolve("src.txt");
        Files.writeString(src, content, StandardCharsets.UTF_8);

        final CommResult<UploadOutcome> uploaded = transfer.upload(JVM_URL, t.taskId(), t.variableId(), src);
        assertEquals(CommStatus.OK, uploaded.status());
        assertNotNull(uploaded.value());
        assertEquals(Enums.UploadVariableStatus.OK.name(), uploaded.value().status(), "error: " + uploaded.value().error());

        assertEquals("true", transfer.variableStatus(JVM_URL, t.variableId()).value());

        final Path trg = tempDir.resolve("trg.txt");
        final CommResult<Void> downloaded = transfer.download(JVM_URL, EnumsApi.DataType.variable.toString(), t.taskId(), t.variableId().toString(), trg);
        assertEquals(CommStatus.OK, downloaded.status(), "detail: " + downloaded.detail());
        assertEquals(content, Files.readString(trg, StandardCharsets.UTF_8));
    }

    @Test
    public void test_uploadNull_downloadsAsNoContent(@TempDir Path tempDir) {
        final JvmVariableTransfer transfer = new JvmVariableTransfer(southbridgeService, execContextVariableTopLevelService);
        final TaskAndOutput t = assignedTaskWithOutput();

        final CommResult<UploadOutcome> uploaded = transfer.uploadNull(JVM_URL, t.taskId(), t.variableId());
        assertEquals(CommStatus.OK, uploaded.status());
        assertNotNull(uploaded.value());
        assertEquals(Enums.UploadVariableStatus.OK.name(), uploaded.value().status(), "error: " + uploaded.value().error());

        final Path trg = tempDir.resolve("trg.txt");
        final CommResult<Void> downloaded = transfer.download(JVM_URL, EnumsApi.DataType.variable.toString(), t.taskId(), t.variableId().toString(), trg);
        assertEquals(CommStatus.NO_CONTENT, downloaded.status(), "detail: " + downloaded.detail());
    }

    @Test
    public void test_functionConfig_unknownCode_isGone() {
        final JvmAssetAccess assetAccess = new JvmAssetAccess(globals, southbridgeService, functionService);

        final CommResult<String> result = assetAccess.functionConfig(JVM_URL, "unknown-function-" + UUID.randomUUID() + ":1.0");

        assertEquals(CommStatus.GONE, result.status());
        assertNull(result.value());
    }

    @Test
    public void test_contextInfo_isTheDispatchers() {
        final JvmAssetAccess assetAccess = new JvmAssetAccess(globals, southbridgeService, functionService);

        final CommResult<ContextInfo> result = assetAccess.contextInfo(JVM_URL);

        assertEquals(CommStatus.OK, result.status());
        assertNotNull(result.value());
        assertEquals(globals.dispatcher.chunkSize.toBytes(), result.value().chunkSize());
    }

    @Test
    public void test_copyDelivered_closesStreamsAndLeavesNoToCleanBehind(@TempDir Path tempDir) throws Exception {
        final Path data = tempDir.resolve("data.bin");
        Files.writeString(data, "delivered data", StandardCharsets.UTF_8);
        final Path toClean = tempDir.resolve("to-clean.tmp");
        Files.writeString(toClean, "temporary", StandardCharsets.UTF_8);

        final InputStream is = Files.newInputStream(data);
        final CleanerInfo resource = new CleanerInfo();
        resource.entity = new ResponseEntity<>(new InputStreamResource(is), HttpStatus.OK);
        resource.inputStreams.add(is);
        resource.toClean.add(toClean);

        final Path trg = tempDir.resolve("trg.bin");
        final CommResult<Void> result = JvmVariableTransfer.copyDelivered(() -> resource, trg);

        assertEquals(CommStatus.OK, result.status());
        assertEquals("delivered data", Files.readString(trg, StandardCharsets.UTF_8));
        assertTrue(Files.notExists(toClean), "a toClean path must be deleted");
        assertThrows(IOException.class, is::read, "a delivered stream must be closed");
    }
}
