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

import ai.metaheuristic.ai.yaml.processor_task.ProcessorCoreTask;
import ai.metaheuristic.api.ConstsApi;
import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.processor.data.ProcessorData;
import ai.metaheuristic.ai.processor.event.CleanTaskDirEvent;
import ai.metaheuristic.ai.processor.processor_environment.MetadataParams;
import ai.metaheuristic.ai.processor.processor_environment.ProcessorEnvironment;
import ai.metaheuristic.ai.sec.AdditionalCustomUserDetails;
import ai.metaheuristic.ai.sec.DispatcherCredentialService;
import ai.metaheuristic.ai.sec.PasswordDispatcherCredentialProvider;
import ai.metaheuristic.ai.yaml.communication.dispatcher.DispatcherCommParamsYaml;
import ai.metaheuristic.ai.yaml.communication.processor.ProcessorCommParamsYaml;
import ai.metaheuristic.ai.yaml.function_exec.FunctionExecUtils;
import ai.metaheuristic.ai.yaml.processor_task.ProcessorTaskUtils;
import ai.metaheuristic.api.data.FunctionApiData;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.CommonConsts;
import ai.metaheuristic.commons.utils.DirUtils;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import ai.metaheuristic.commons.yaml.task.TaskParamsYamlUtils;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

/**
 * @author Sergio Lissner
 * Date: 6/26/2023
 * Time: 8:27 PM
 */
@Execution(CONCURRENT)
class ProcessorTaskServiceTest {

    @Test
    public void test_actualSave(@TempDir Path temp) {
        ProcessorCoreTask task = new ProcessorCoreTask();
        Path taskDir = temp;

        Path taskYaml = temp.resolve("taskYaml.yaml");
        assertDoesNotThrow(()->ProcessorTaskService.actualSave(task, taskDir, taskYaml));
    }

    @Test
    public void test_deleteTaskAssetDir_deletesAssetDirOnly(@TempDir Path temp) throws Exception {
        Path assetDir = Files.createDirectories(temp.resolve(ConstsApi.ASSET_DIR).resolve("nested"));
        Files.writeString(assetDir.resolve("asset.txt"), "asset");
        Path artifactDir = Files.createDirectories(temp.resolve(ConstsApi.ARTIFACTS_DIR));
        Files.writeString(artifactDir.resolve("artifact.txt"), "artifact");

        assertTrue(ProcessorTaskService.deleteTaskAssetDir(temp));

        assertTrue(Files.notExists(temp.resolve(ConstsApi.ASSET_DIR)));
        assertTrue(Files.exists(artifactDir.resolve("artifact.txt")), "only the 'asset' sub-dir must be deleted");
        assertTrue(Files.exists(temp));
    }

    @Test
    public void test_deleteTaskAssetDir_noAssetDir(@TempDir Path temp) throws Exception {
        Files.createDirectories(temp.resolve(ConstsApi.ARTIFACTS_DIR));

        assertFalse(ProcessorTaskService.deleteTaskAssetDir(temp));

        assertTrue(Files.exists(temp.resolve(ConstsApi.ARTIFACTS_DIR)));
    }

    @Test
    public void test_deleteTaskAssetDir_isIdempotent(@TempDir Path temp) throws Exception {
        Files.createDirectories(temp.resolve(ConstsApi.ASSET_DIR));

        assertTrue(ProcessorTaskService.deleteTaskAssetDir(temp));
        assertFalse(ProcessorTaskService.deleteTaskAssetDir(temp));
    }

    // ---- startup scan of task dirs: the log must list only tasks which will be re-run ----
    // Every @Test uses its own taskIds - the logger is shared by @Test methods running concurrently.

    private record StartedProcessor(ProcessorTaskService service, ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef core,
                                    Globals globals, ProcessorEnvironment processorEnvironment) {}

    private record Restart(StartedProcessor processor, List<String> messages) {}

    /**
     * Starts a real standalone processor over processorPath without Spring: real Globals, real ProcessorEnvironment
     * (built-in standalone env.yaml and dispatcher lookup), real metadata.yaml in processorPath.
     * Every call is a processor (re)start - ProcessorTaskService.postConstruct() scans the task dirs on disk.
     */
    private static StartedProcessor startStandaloneProcessor(Path processorPath) {
        final Globals globals = new Globals();
        globals.processor.enabled = true;
        globals.standalone.active = true;
        globals.processorPath = processorPath;

        final AdditionalCustomUserDetails userDetails = new AdditionalCustomUserDetails(PasswordEncoderFactories.createDelegatingPasswordEncoder());
        userDetails.init();
        final ProcessorEnvironment processorEnvironment = new ProcessorEnvironment(globals, userDetails, null,
                new DispatcherCredentialService(List.of(new PasswordDispatcherCredentialProvider())));

        // as Spring does it: the dependency is post-constructed - its files are read - before ProcessorTaskService
        final FinishedExecContextsService finishedExecContextsService = new FinishedExecContextsService(globals, processorEnvironment);
        finishedExecContextsService.postConstruct();

        final ProcessorTaskService service = new ProcessorTaskService(globals, null, processorEnvironment, finishedExecContextsService);
        service.postConstruct();

        final Set<ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef> cores =
            processorEnvironment.getProcessorEnv().metadataParams().getAllEnabledRefsForCores();
        assertEquals(1, cores.size(), "standalone processor must have exactly one enabled core");
        return new StartedProcessor(service, cores.iterator().next(), globals, processorEnvironment);
    }

    private static Restart restartCapturingLog(Path processorPath) {
        final Logger logger = (Logger) LoggerFactory.getLogger(ProcessorTaskService.class);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        final StartedProcessor processor;
        try {
            processor = startStandaloneProcessor(processorPath);
        } finally {
            logger.detachAppender(appender);
        }
        final List<String> messages;
        // AppenderBase.doAppend() is synchronized on the appender; other @Test methods log concurrently
        synchronized (appender) {
            messages = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        }
        return new Restart(processor, messages);
    }

    private static ProcessorCoreTask newTask(StartedProcessor processor, long taskId) {
        final ProcessorCoreTask task = new ProcessorCoreTask();
        task.taskId = taskId;
        task.execContextId = 42L;
        task.dispatcherUrl = processor.core().dispatcherUrl.url;
        task.createdOn = System.currentTimeMillis();
        return task;
    }

    private static void seedTaskOnDisk(StartedProcessor processor, ProcessorCoreTask task) throws IOException {
        final Path taskDir = processor.service().prepareTaskDir(processor.core(), task.taskId);
        ProcessorTaskService.actualSave(task, taskDir, taskDir.resolve(Consts.TASK_YAML));
    }

    private static boolean isFoundDirLogged(List<String> messages, long taskId) {
        final String marker = "Found dir of task with id: " + taskId + ", ";
        return messages.stream().anyMatch(m -> m.contains(marker));
    }

    private static List<Long> tasksSelectedForExecution(StartedProcessor processor) {
        return processor.service().findAllByCompetedIsFalseAndFinishedOnIsNullAndAssetsPreparedIs(processor.core(), false)
            .stream().map(t -> t.taskId).sorted().toList();
    }

    private static String okFunctionExec() {
        return FunctionExecUtils.toString(new FunctionApiData.FunctionExec(
            new FunctionApiData.SystemExecResult("mh.test-function", true, 0, ""), null, null, null));
    }

    @Test
    public void test_postConstruct_completedTask_isLoadedButNotLogged(@TempDir Path processorPath) throws IOException {
        final StartedProcessor first = startStandaloneProcessor(processorPath);

        final ProcessorCoreTask completed = newTask(first, 9101L);
        completed.launchedOn = System.currentTimeMillis();
        completed.finishedOn = System.currentTimeMillis();
        completed.functionExecResult = okFunctionExec();
        completed.reported = true;
        completed.reportedOn = System.currentTimeMillis();
        completed.delivered = true;
        completed.completed = true;
        seedTaskOnDisk(first, completed);
        seedTaskOnDisk(first, newTask(first, 9102L));

        final Restart restart = restartCapturingLog(processorPath);

        assertTrue(isFoundDirLogged(restart.messages(), 9102L), "a not finished task will be re-run and must be logged");
        assertFalse(isFoundDirLogged(restart.messages(), 9101L), "a task which won't be re-run must not be logged");

        assertNotNull(restart.processor().service().findByIdForCore(restart.processor().core(), 9101L), "a completed task must still be loaded");
        assertEquals(List.of(9102L), tasksSelectedForExecution(restart.processor()));
    }

    @Test
    public void test_postConstruct_finishedNotReportedTask_isLoadedButNotLogged(@TempDir Path processorPath) throws IOException {
        final StartedProcessor first = startStandaloneProcessor(processorPath);

        final ProcessorCoreTask finished = newTask(first, 9201L);
        finished.launchedOn = System.currentTimeMillis();
        finished.finishedOn = System.currentTimeMillis();
        finished.functionExecResult = okFunctionExec();
        seedTaskOnDisk(first, finished);
        seedTaskOnDisk(first, newTask(first, 9202L));

        final Restart restart = restartCapturingLog(processorPath);

        assertTrue(isFoundDirLogged(restart.messages(), 9202L), "a not finished task will be re-run and must be logged");
        assertFalse(isFoundDirLogged(restart.messages(), 9201L), "a task which won't be re-run must not be logged");

        final List<Long> forReporting = restart.processor().service().getForReporting(restart.processor().core())
            .stream().map(t -> t.taskId).toList();
        assertEquals(List.of(9201L), forReporting, "a finished task goes to reporting, not to execution");
        assertEquals(List.of(9202L), tasksSelectedForExecution(restart.processor()));
    }

    @Test
    public void test_postConstruct_reportedNotFinishedTask_isLoadedButNotLogged(@TempDir Path processorPath) throws IOException {
        final StartedProcessor first = startStandaloneProcessor(processorPath);

        // the state TaskAssetPreparer.fixedDelay() leaves for a task of a finished ExecContext:
        // reported and delivered without being finished. TaskProcessor deletes such a task instead of running it.
        final ProcessorCoreTask reported = newTask(first, 9301L);
        reported.reported = true;
        reported.reportedOn = System.currentTimeMillis();
        reported.delivered = true;
        reported.output.outputStatuses.add(new ProcessorCoreTask.OutputStatus(77L, false));
        seedTaskOnDisk(first, reported);
        seedTaskOnDisk(first, newTask(first, 9302L));

        final Restart restart = restartCapturingLog(processorPath);

        assertTrue(isFoundDirLogged(restart.messages(), 9302L), "a not finished task will be re-run and must be logged");
        assertFalse(isFoundDirLogged(restart.messages(), 9301L), "a task which won't be re-run must not be logged");

        final ProcessorCoreTask loaded = restart.processor().service().findByIdForCore(restart.processor().core(), 9301L);
        assertNotNull(loaded, "a reported task must still be loaded");
        assertTrue(loaded.reported);
        assertNull(loaded.finishedOn);
    }

    @Test
    public void test_postConstruct_taskMarkedAsFinishedWhileLoading_isNotLogged(@TempDir Path processorPath) throws IOException {
        final StartedProcessor first = startStandaloneProcessor(processorPath);

        // functionExecResult with a failed generalExec but finishedOn==null - postConstruct() fixes the state
        // via markAsFinished() while loading, so the task won't be re-run
        final ProcessorCoreTask failed = newTask(first, 9401L);
        failed.launchedOn = System.currentTimeMillis();
        failed.functionExecResult = FunctionExecUtils.toString(new FunctionApiData.FunctionExec(
            new FunctionApiData.SystemExecResult("mh.test-function", true, 0, ""), null, null,
            new FunctionApiData.SystemExecResult("mh.test-general", false, -1, "general exec failed")));
        seedTaskOnDisk(first, failed);
        seedTaskOnDisk(first, newTask(first, 9402L));

        final Restart restart = restartCapturingLog(processorPath);

        assertTrue(isFoundDirLogged(restart.messages(), 9402L), "a not finished task will be re-run and must be logged");
        assertFalse(isFoundDirLogged(restart.messages(), 9401L), "a task which won't be re-run must not be logged");

        final ProcessorCoreTask loaded = restart.processor().service().findByIdForCore(restart.processor().core(), 9401L);
        assertNotNull(loaded);
        assertNotNull(loaded.finishedOn, "the state of task must be fixed while loading");
        assertTrue(loaded.completed);
        assertEquals(List.of(9402L), tasksSelectedForExecution(restart.processor()));
    }

    // ---- the hidden contract of 'console': only the text of an error travels to the Dispatcher ----
    // Every @Test uses its own taskIds, as above.

    private static final String CHATTY = "a Function printed its progress to stdout";

    private static FunctionApiData.SystemExecResult ok(String functionCode, String console) {
        return new FunctionApiData.SystemExecResult(functionCode, true, 0, console);
    }

    /** what reportTaskProcessingResult() sends to the Dispatcher for the task */
    private static FunctionApiData.FunctionExec reportedFunctionExec(StartedProcessor processor, long taskId) {
        final ProcessorCommParamsYaml.ReportTaskProcessingResult report = processor.service().reportTaskProcessingResult(processor.core());
        assertNotNull(report, "a finished task must be reported, task #" + taskId);
        assertNotNull(report.results);
        final String result = report.results.stream().filter(r -> r.taskId == taskId).findFirst().orElseThrow().result;
        final FunctionApiData.FunctionExec functionExec = FunctionExecUtils.to(result);
        assertNotNull(functionExec, "reported functionExecResult, task #" + taskId);
        return functionExec;
    }

    /** the functionExecResult stored in task.yaml on disk */
    private static FunctionApiData.FunctionExec storedFunctionExec(StartedProcessor processor, long taskId) {
        final Path taskYaml = processor.service().prepareTaskDir(processor.core(), taskId).resolve(Consts.TASK_YAML);
        final FunctionApiData.FunctionExec functionExec = FunctionExecUtils.to(ProcessorTaskUtils.to(taskYaml).functionExecResult);
        assertNotNull(functionExec, "stored functionExecResult, task #" + taskId);
        return functionExec;
    }

    private static void assertConsoles(FunctionApiData.FunctionExec fe, String where,
                                       String exec, String pre, String post, String general) {
        assertNotNull(fe.exec, where + ": exec");
        assertNotNull(fe.preExecs, where + ": preExecs");
        assertNotNull(fe.postExecs, where + ": postExecs");
        assertNotNull(fe.generalExec, where + ": generalExec");
        assertAll(where,
            () -> assertEquals(exec, fe.exec.console, where + ": exec.console"),
            () -> assertEquals(pre, fe.preExecs.getFirst().console, where + ": preExecs[0].console"),
            () -> assertEquals(post, fe.postExecs.getFirst().console, where + ": postExecs[0].console"),
            () -> assertEquals(general, fe.generalExec.console, where + ": generalExec.console"));
    }

    @Test
    public void test_postConstruct_consoleOfOkExecs(@TempDir Path processorPath) throws IOException {
        final StartedProcessor first = startStandaloneProcessor(processorPath);

        // finished, not reported yet - every exec is ok and every one of them printed to stdout
        final ProcessorCoreTask allOk = newTask(first, 9501L);
        allOk.launchedOn = System.currentTimeMillis();
        allOk.finishedOn = System.currentTimeMillis();
        allOk.functionExecResult = FunctionExecUtils.toString(new FunctionApiData.FunctionExec(
            ok("mh.test-function", CHATTY + " (exec)"),
            List.of(ok("mh.test-pre", CHATTY + " (pre)")),
            List.of(ok("mh.test-post", CHATTY + " (post)")),
            ok("mh.test-general", CHATTY + " (general)")));
        seedTaskOnDisk(first, allOk);

        // an ok exec which printed to stdout, and a failed generalExec - postConstruct() fixes the state via markAsFinished()
        final ProcessorCoreTask mixed = newTask(first, 9502L);
        mixed.launchedOn = System.currentTimeMillis();
        mixed.functionExecResult = FunctionExecUtils.toString(new FunctionApiData.FunctionExec(
            ok("mh.test-function", CHATTY + " (exec)"), null, null,
            new FunctionApiData.SystemExecResult("mh.test-general", false, -1, "01.330.010 output Variable #77 violates contract")));
        seedTaskOnDisk(first, mixed);

        final StartedProcessor restarted = startStandaloneProcessor(processorPath);

        // PHASE #1: init() enforces the contract - the console of an ok exec loaded from disk is cleaned, on disk and in the report
        assertConsoles(storedFunctionExec(restarted, 9501L), "task #9501 on disk", "", "", "", "");
        assertConsoles(reportedFunctionExec(restarted, 9501L), "task #9501 reported", "", "", "", "");

        final FunctionApiData.FunctionExec mixedOnDisk = storedFunctionExec(restarted, 9502L);
        assertNotNull(mixedOnDisk.exec);
        assertNotNull(mixedOnDisk.generalExec);
        assertEquals("", mixedOnDisk.exec.console, "task #9502 on disk: exec.console");
        assertEquals("01.330.010 output Variable #77 violates contract", mixedOnDisk.generalExec.console,
            "task #9502 on disk: the console of a failed generalExec must be kept");
    }

    @Test
    public void test_postConstruct_consoleOfFailedExecs_isKept(@TempDir Path processorPath) throws IOException {
        final StartedProcessor first = startStandaloneProcessor(processorPath);

        final ProcessorCoreTask failed = newTask(first, 9601L);
        failed.launchedOn = System.currentTimeMillis();
        failed.finishedOn = System.currentTimeMillis();
        failed.functionExecResult = FunctionExecUtils.toString(new FunctionApiData.FunctionExec(
            new FunctionApiData.SystemExecResult("mh.test-function", false, 1, "Traceback (most recent call last)"), null, null, null));
        seedTaskOnDisk(first, failed);

        // exitCode==0 without isOk==true is an inconsistent state, i.e. not a successful exec - its console is kept
        final ProcessorCoreTask inconsistent = newTask(first, 9602L);
        inconsistent.launchedOn = System.currentTimeMillis();
        inconsistent.finishedOn = System.currentTimeMillis();
        inconsistent.functionExecResult = FunctionExecUtils.toString(new FunctionApiData.FunctionExec(
            new FunctionApiData.SystemExecResult("mh.test-function", false, 0, "exitCode 0, but not ok"), null, null, null));
        seedTaskOnDisk(first, inconsistent);

        final StartedProcessor restarted = startStandaloneProcessor(processorPath);

        final FunctionApiData.FunctionExec failedReported = reportedFunctionExec(restarted, 9601L);
        assertNotNull(failedReported.exec);
        assertEquals("Traceback (most recent call last)", failedReported.exec.console, "task #9601 reported: exec.console");

        final FunctionApiData.FunctionExec inconsistentOnDisk = storedFunctionExec(restarted, 9602L);
        assertNotNull(inconsistentOnDisk.exec);
        assertEquals("exitCode 0, but not ok", inconsistentOnDisk.exec.console, "task #9602 on disk: exec.console");
    }

    @Test
    public void test_markAsFinished_consoleOfOkExec(@TempDir Path processorPath) {
        final StartedProcessor processor = startStandaloneProcessor(processorPath);

        final ProcessorCoreTask launched = newTask(processor, 9701L);
        launched.launchedOn = System.currentTimeMillis();
        processor.service().addTakToCore(processor.core(), launched);

        processor.service().markAsFinished(processor.core(), 9701L, new FunctionApiData.FunctionExec(
            ok("mh.test-function", CHATTY + " (exec)"),
            List.of(ok("mh.test-pre", CHATTY + " (pre)")),
            List.of(ok("mh.test-post", CHATTY + " (post)")),
            ok("mh.test-general", CHATTY + " (general)")));

        // PHASE #2: the Processor doesn't store the console of an ok exec - neither on disk nor in the report
        assertConsoles(storedFunctionExec(processor, 9701L), "task #9701 on disk", "", "", "", "");
        assertConsoles(reportedFunctionExec(processor, 9701L), "task #9701 reported", "", "", "", "");
    }

    @Test
    public void test_markAsFinished_consoleOfFailedExec_isKept(@TempDir Path processorPath) {
        final StartedProcessor processor = startStandaloneProcessor(processorPath);

        final ProcessorCoreTask launched = newTask(processor, 9801L);
        launched.launchedOn = System.currentTimeMillis();
        processor.service().addTakToCore(processor.core(), launched);

        processor.service().markAsFinished(processor.core(), 9801L, new FunctionApiData.FunctionExec(
            new FunctionApiData.SystemExecResult("mh.test-function", false, 2, "Traceback (most recent call last)"), null, null, null));

        final FunctionApiData.FunctionExec reported = reportedFunctionExec(processor, 9801L);
        assertNotNull(reported.exec);
        assertEquals("Traceback (most recent call last)", reported.exec.console, "task #9801 reported: exec.console");
        assertFalse(reported.exec.isOk);
        assertEquals(2, reported.exec.exitCode);
    }

    private static FunctionApiData.FunctionExec functionExecIn(Path taskYaml) {
        final FunctionApiData.FunctionExec functionExec = FunctionExecUtils.to(ProcessorTaskUtils.to(taskYaml).functionExecResult);
        assertNotNull(functionExec, "functionExecResult in " + taskYaml);
        assertNotNull(functionExec.exec, "exec in " + taskYaml);
        return functionExec;
    }

    @Test
    public void test_enforceConsoleContract_cleanedConsole_isWrittenImmediately(@TempDir Path taskDir) throws IOException {
        final Path taskYaml = taskDir.resolve(Consts.TASK_YAML);
        final ProcessorCoreTask task = new ProcessorCoreTask();
        task.taskId = 9901L;
        task.functionExecResult = FunctionExecUtils.toString(new FunctionApiData.FunctionExec(ok("mh.test-function", CHATTY), null, null, null));
        ProcessorTaskService.actualSave(task, taskDir, taskYaml);

        final FunctionApiData.FunctionExec functionExec = FunctionExecUtils.to(task.functionExecResult);
        assertNotNull(functionExec);
        assertTrue(ProcessorTaskService.enforceConsoleContract(task, functionExec, taskDir, taskYaml));

        assertEquals("", functionExecIn(taskYaml).exec.console, "task.yaml must be re-written with the cleaned console");
        // actualSave() keeps the previous task.yaml as task.yaml.bak - its presence proves the write went through actualSave()
        assertEquals(CHATTY, functionExecIn(taskDir.resolve(Consts.TASK_YAML + ".bak")).exec.console);
    }

    @Test
    public void test_enforceConsoleContract_nothingToClean_isNotWritten(@TempDir Path taskDir) throws IOException {
        final Path taskYaml = taskDir.resolve(Consts.TASK_YAML);
        final ProcessorCoreTask task = new ProcessorCoreTask();
        task.taskId = 9902L;
        task.functionExecResult = FunctionExecUtils.toString(new FunctionApiData.FunctionExec(
            new FunctionApiData.SystemExecResult("mh.test-function", false, 1, "Traceback (most recent call last)"), null, null, null));
        ProcessorTaskService.actualSave(task, taskDir, taskYaml);

        final FunctionApiData.FunctionExec functionExec = FunctionExecUtils.to(task.functionExecResult);
        assertNotNull(functionExec);
        assertFalse(ProcessorTaskService.enforceConsoleContract(task, functionExec, taskDir, taskYaml));

        assertTrue(Files.notExists(taskDir.resolve(Consts.TASK_YAML + ".bak")), "nothing was cleaned, task.yaml must not be re-written");
        assertEquals("Traceback (most recent call last)", functionExecIn(taskYaml).exec.console);
    }

    // ---- startup: Tasks of FINISHED ExecContexts ----
    // Every @Test uses its own taskIds and execContextIds.

    /** the file of FINISHED ExecContexts of a Dispatcher - in the processor dir, beside env.yaml and metadata.yaml */
    private static Path finishedExecContextsFile(Path processorPath, StartedProcessor processor) {
        return processorPath.resolve("finished-exec-contexts-" + MetadataParams.asCode(processor.core().dispatcherUrl) + ".json");
    }

    @Test
    public void test_postConstruct_taskOfFinishedExecContext(@TempDir Path processorPath) throws IOException {
        final StartedProcessor first = startStandaloneProcessor(processorPath);

        final ProcessorCoreTask ofFinished = newTask(first, 9911L);
        ofFinished.execContextId = 911L;
        seedTaskOnDisk(first, ofFinished);
        final ProcessorCoreTask ofActive = newTask(first, 9912L);
        ofActive.execContextId = 912L;
        seedTaskOnDisk(first, ofActive);
        Files.writeString(finishedExecContextsFile(processorPath, first), "{\"ids\":[911,913]}");

        final StartedProcessor restarted = startStandaloneProcessor(processorPath);

        // PHASE #3: a Task of a FINISHED ExecContext isn't loaded, so it's never selected for execution
        assertNull(restarted.service().findByIdForCore(restarted.core(), 9911L), "task #9911 of FINISHED ExecContext #911 must not be loaded");
        assertEquals(List.of(9912L), tasksSelectedForExecution(restarted));

        assertNotNull(restarted.service().findByIdForCore(restarted.core(), 9912L), "task #9912 of not FINISHED ExecContext #912 must be loaded");
        assertTrue(Files.exists(restarted.service().prepareTaskDir(restarted.core(), 9911L).resolve(Consts.TASK_YAML)),
            "the dir of task #9911 must be kept on disk");
    }

    /** the dir of a task, resolved without creating it - unlike prepareTaskDir() */
    private static Path taskDirOf(Path processorPath, StartedProcessor processor, long taskId) {
        final Path dispatcherDir = processorPath.resolve(processor.core().coreCode).resolve(Consts.TASK_DIR)
            .resolve(MetadataParams.asCode(processor.core().dispatcherUrl));
        return DirUtils.getPoweredPath(dispatcherDir, taskId);
    }

    @Test
    public void test_artifactCleaner_notLoadedTaskOfDeletedExecContext(@TempDir Path processorPath) throws IOException {
        final StartedProcessor first = startStandaloneProcessor(processorPath);

        final ProcessorCoreTask ofFinished = newTask(first, 9921L);
        ofFinished.execContextId = 921L;
        seedTaskOnDisk(first, ofFinished);
        final ProcessorCoreTask ofStarted = newTask(first, 9922L);
        ofStarted.execContextId = 922L;
        seedTaskOnDisk(first, ofStarted);
        Files.writeString(finishedExecContextsFile(processorPath, first), "{\"ids\":[921]}");

        final StartedProcessor restarted = startStandaloneProcessor(processorPath);
        assertNull(restarted.service().findByIdForCore(restarted.core(), 9921L), "task #9921 of FINISHED ExecContext #921 isn't loaded");

        // then ExecContext #921 is deleted at the Dispatcher - the full snapshot holds only #922
        final CurrentExecState currentExecState = new CurrentExecState();
        currentExecState.register(restarted.core().dispatcherUrl, Map.of(EnumsApi.ExecContextState.STARTED, "922"));
        new ArtifactCleanerAtProcessor(restarted.service(), currentExecState, restarted.globals(), restarted.processorEnvironment()).fixedDelay();

        // PHASE #4: the cleaner sees every Task with a dir - the dir of the not loaded task #9921 is deleted too
        assertTrue(Files.notExists(taskDirOf(processorPath, restarted, 9921L)), "the dir of task #9921 of deleted ExecContext #921 must be deleted");

        assertTrue(Files.exists(taskDirOf(processorPath, restarted, 9922L)), "the dir of task #9922 of STARTED ExecContext #922 must stay");
        assertNotNull(restarted.service().findByIdForCore(restarted.core(), 9922L));
    }

    @Test
    public void test_artifactCleaner_taskCreatedAtRuntime_ofDeletedExecContext(@TempDir Path processorPath) {
        final StartedProcessor processor = startStandaloneProcessor(processorPath);

        final TaskParamsYaml tpy = new TaskParamsYaml();
        tpy.task.execContextId = 931L;
        tpy.task.processCode = "process-1";
        tpy.task.context = EnumsApi.FunctionExecContext.external;
        tpy.task.function = new TaskParamsYaml.FunctionConfig();
        tpy.task.function.code = "mh.test-function";
        tpy.task.function.sourcing = EnumsApi.FunctionSourcing.dispatcher;
        tpy.task.function.targets.put(CommonConsts.MH_DEFAULT_OS_KEY, new TaskParamsYaml.Target("src", "fn.py"));
        final DispatcherCommParamsYaml.AssignedTask assigned = new DispatcherCommParamsYaml.AssignedTask();
        assigned.taskId = 9931L;
        assigned.execContextId = 931L;
        assigned.state = EnumsApi.ExecContextState.STARTED;
        assigned.params = TaskParamsYamlUtils.UTILS.toString(tpy);
        processor.service().createTask(processor.core(), assigned);
        assertTrue(Files.exists(taskDirOf(processorPath, processor, 9931L)), "createTask() must create the dir of task #9931");

        // ExecContext #931 is deleted at the Dispatcher - the full snapshot holds only #932
        final CurrentExecState currentExecState = new CurrentExecState();
        currentExecState.register(processor.core().dispatcherUrl, Map.of(EnumsApi.ExecContextState.STARTED, "932"));
        new ArtifactCleanerAtProcessor(processor.service(), currentExecState, processor.globals(), processor.processorEnvironment()).fixedDelay();

        assertTrue(Files.notExists(taskDirOf(processorPath, processor, 9931L)), "the dir of task #9931 of deleted ExecContext #931 must be deleted");
        assertNull(processor.service().findByIdForCore(processor.core(), 9931L));
        assertEquals(List.of(), processor.service().findAllTaskShortInfosForCore(processor.core()), "a deleted task must leave allTasks too");
    }

    @Test
    public void test_postConstruct_brokenTaskYamlOfFinishedExecContext(@TempDir Path processorPath) throws IOException {
        final StartedProcessor first = startStandaloneProcessor(processorPath);

        // task.yaml which can't be parsed as a whole, but names its ExecContext in the top-level key
        final Path taskDir = first.service().prepareTaskDir(first.core(), 9951L);
        Files.writeString(taskDir.resolve(Consts.TASK_YAML), "execContextId: 951\nparams: [unclosed\n");
        Files.writeString(finishedExecContextsFile(processorPath, first), "{\"ids\":[951]}");

        final StartedProcessor restarted = startStandaloneProcessor(processorPath);

        // PHASE #5: stage 1 reads only execContextId - a Task of a FINISHED ExecContext isn't parsed, its dir is kept as is
        assertTrue(Files.exists(taskDirOf(processorPath, restarted, 9951L)), "the dir of task #9951 must be kept");
        assertNull(restarted.service().findByIdForCore(restarted.core(), 9951L));
        assertEquals(List.of(new ProcessorTaskService.TaskShortInfo(9951L, 951L)), restarted.service().findAllTaskShortInfosForCore(restarted.core()),
            "the dir of task #9951 is known to the cleaner");
    }

    // ---- stage 1: execContextId read from task.yaml without parsing it ----

    /** TaskParamsYaml as it travels in ProcessorCoreTask.params - with a nested 'execContextId' of its own */
    private static String taskParams(long execContextId) {
        final TaskParamsYaml tpy = new TaskParamsYaml();
        tpy.task.execContextId = execContextId;
        tpy.task.processCode = "process-1";
        tpy.task.context = EnumsApi.FunctionExecContext.external;
        tpy.task.function = new TaskParamsYaml.FunctionConfig();
        tpy.task.function.code = "mh.test-function";
        tpy.task.function.sourcing = EnumsApi.FunctionSourcing.dispatcher;
        tpy.task.function.targets.put(CommonConsts.MH_DEFAULT_OS_KEY, new TaskParamsYaml.Target("src", "fn.py"));
        return TaskParamsYamlUtils.UTILS.toString(tpy);
    }

    @Test
    public void test_readExecContextId_fromTaskYamlWrittenByProcessor(@TempDir Path taskDir) throws IOException {
        final ProcessorCoreTask task = new ProcessorCoreTask();
        task.taskId = 9961L;
        task.execContextId = 961L;
        task.params = taskParams(12345L);
        task.functionExecResult = FunctionExecUtils.toString(new FunctionApiData.FunctionExec(ok("mh.test-function", ""), null, null, null));
        final Path taskYaml = taskDir.resolve(Consts.TASK_YAML);
        ProcessorTaskService.actualSave(task, taskDir, taskYaml);
        assertTrue(Files.readString(taskYaml).contains("execContextId: 12345"), "the nested execContextId of params must be in the file");

        assertEquals(961L, ProcessorTaskService.readExecContextId(taskYaml), "the top-level execContextId, not the nested one of params");
    }

    @Test
    public void test_readExecContextId_nestedOneIsNeverTaken(@TempDir Path taskDir) throws IOException {
        // no top-level execContextId - only the nested one in params is in the file
        final ProcessorCoreTask task = new ProcessorCoreTask();
        task.taskId = 9962L;
        task.params = taskParams(12345L);
        final Path taskYaml = taskDir.resolve(Consts.TASK_YAML);
        ProcessorTaskService.actualSave(task, taskDir, taskYaml);

        assertNull(ProcessorTaskService.readExecContextId(taskYaml));
    }

    @Test
    public void test_readExecContextId_notReadable_isNull(@TempDir Path dir) throws IOException {
        assertNull(ProcessorTaskService.readExecContextId(dir.resolve("absent.yaml")));
        assertNull(ProcessorTaskService.readExecContextId(Files.writeString(dir.resolve("empty.yaml"), "")));
        assertNull(ProcessorTaskService.readExecContextId(Files.writeString(dir.resolve("no-key.yaml"), "taskId: 1\n")));
        assertNull(ProcessorTaskService.readExecContextId(Files.writeString(dir.resolve("not-a-number.yaml"), "execContextId: abc\n")));
        assertNull(ProcessorTaskService.readExecContextId(Files.writeString(dir.resolve("indented.yaml"), "params:\n  execContextId: 5\n")));
    }

    @Test
    public void test_postConstruct_taskOfNotFinishedExecContext_goesToStage2(@TempDir Path processorPath) throws IOException {
        final StartedProcessor first = startStandaloneProcessor(processorPath);

        // stage 1 can't read execContextId of task #9971 - a broken task.yaml goes to stage 2, which deletes it, as before
        final Path brokenDir = first.service().prepareTaskDir(first.core(), 9971L);
        Files.writeString(brokenDir.resolve(Consts.TASK_YAML), "params: [unclosed\n");
        // task #9972 of not FINISHED ExecContext #972 is loaded by stage 2
        final ProcessorCoreTask ofActive = newTask(first, 9972L);
        ofActive.execContextId = 972L;
        seedTaskOnDisk(first, ofActive);
        Files.writeString(finishedExecContextsFile(processorPath, first), "{\"ids\":[971]}");

        final StartedProcessor restarted = startStandaloneProcessor(processorPath);

        assertTrue(Files.notExists(taskDirOf(processorPath, restarted, 9971L)), "a broken task.yaml without readable execContextId is deleted by stage 2");
        assertNotNull(restarted.service().findByIdForCore(restarted.core(), 9972L));
        assertEquals(List.of(9972L), tasksSelectedForExecution(restarted));
    }

    // ---- 01.713.020: what the startup scan reports about itself (the user, 2026-11-09) ----

    private static final String SCAN_FINISHED = "01.713.020 ";

    @Test
    public void test_postConstruct_reportsTheTotalNumberOfTasks(@TempDir Path processorPath) throws IOException {
        final StartedProcessor first = startStandaloneProcessor(processorPath);
        // 7 Task dirs - a count no other @Test of this class seeds: the logger is shared by @Test methods running concurrently
        for (long taskId = 9751L; taskId <= 9757L; taskId++) {
            seedTaskOnDisk(first, newTask(first, taskId));
        }

        final Restart restart = restartCapturingLog(processorPath);

        final List<String> lines = restart.messages().stream().filter(m -> m.startsWith(SCAN_FINISHED)).toList();
        assertFalse(lines.isEmpty(), "the startup scan must report itself, captured: " + restart.messages());
        // (Green-1 pinned: the line reported the time of the scan only.)
        // Red: it also reports the number of Task dirs the scan found - the 7 seeded above
        assertTrue(lines.stream().anyMatch(m -> m.matches("01\\.713\\.020 ProcessorTaskService\\.postConstruct\\(\\) was finished for \\d+ milliseconds, total Tasks: 7")),
            lines.toString());
    }

    // ---- the cleaning of Task dirs by policies: queued by ProcessorTaskDirCleaner, done by applyCleaning() - the processFunc of the cleaning queue ----

    @Test
    public void test_putToCleaningQueue_aDueTaskDirIsDeletedAndForgotten_aTaskWhichIsNotDoneIsKept(@TempDir Path processorPath) throws Exception {
        final StartedProcessor processor = startStandaloneProcessor(processorPath);
        final long now = System.currentTimeMillis();
        // #9981 isn't done - nothing is due for it, whatever its policy
        final ProcessorCoreTask notDone = newTask(processor, 9981L);
        notDone.cleaningPolicy = "ALL";
        notDone.finishedOn = now;
        seedTaskOnDisk(processor, notDone);
        processor.service().addTakToCore(processor.core(), notDone);
        // #9982 is done and its policy is ALL - its whole dir is due
        final ProcessorCoreTask done = newTask(processor, 9982L);
        done.cleaningPolicy = "ALL";
        done.finishedOn = now;
        done.reported = true;
        done.delivered = true;
        done.completed = true;
        seedTaskOnDisk(processor, done);
        processor.service().addTakToCore(processor.core(), done);

        processor.service().putToCleaningQueue(new CleanTaskDirEvent(processor.core(), 9981L, now));
        processor.service().putToCleaningQueue(new CleanTaskDirEvent(processor.core(), 9982L, now));

        // one queue per core, its Task dirs one by one - once #9982 is forgotten, #9981 was cleaned before it
        final long until = System.currentTimeMillis() + 10_000;
        while (processor.service().findByIdForCore(processor.core(), 9982L) != null && System.currentTimeMillis() < until) {
            Thread.sleep(20);
        }
        assertNull(processor.service().findByIdForCore(processor.core(), 9982L), "the Task whose dir was deleted is forgotten");
        assertTrue(Files.notExists(taskDirOf(processorPath, processor, 9982L)));
        assertNotNull(processor.service().findByIdForCore(processor.core(), 9981L));
        assertTrue(Files.exists(taskDirOf(processorPath, processor, 9981L).resolve(Consts.TASK_YAML)));
    }
}
