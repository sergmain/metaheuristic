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

package ai.metaheuristic.ai.processor;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.processor.data.ProcessorData;
import ai.metaheuristic.ai.processor.event.CleanTaskDirEvent;
import ai.metaheuristic.ai.yaml.processor_task.ProcessorCoreTask;
import ai.metaheuristic.ai.yaml.processor_task.ProcessorTaskUtils;
import ai.metaheuristic.api.ConstsApi;
import ai.metaheuristic.commons.utils.DirUtils;
import ai.metaheuristic.commons.utils.threads.MultiTenantedQueue;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.LongFunction;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The scan of Task dirs by cleaning policies, on real dirs and real task.yaml files. The cleaner is composed of the
 * same static functions which ProcessorTaskService.applyCleaning() runs under the lock of a Task - only the lock and
 * the in-memory maps of the service are absent here.
 *
 * <p>The scan itself only hands the id of every Task dir it finds over - ProcessorTaskDirCleaner.cleanByPolicies() puts
 * it to the cleaning queue of ProcessorTaskService, whose processFunc is applyCleaning(). The queue is tested here as
 * ProcessorTaskService builds it, see ProcessorTaskService.cleaningQueue().
 */
@Execution(ExecutionMode.CONCURRENT)
public class ProcessorTaskDirCleanerTest {

    private static final long DAY = Duration.ofDays(1).toMillis();
    private static final long NOW = 1_800_000_000_000L;

    private static LongFunction<Enums.TaskCleaningAction> cleaner(Path dispatcherDir, long now) {
        return taskId -> {
            final Path taskDir = DirUtils.getPoweredPath(dispatcherDir, taskId);
            final Enums.TaskCleaningAction action = ProcessorTaskService.decideByTaskYaml(taskDir, t -> ArtifactCleanerAtProcessor.cleaningAction(t, now));
            return ProcessorTaskService.applyToTaskDir(taskDir, action);
        };
    }

    /** @return the ids of the Task dirs which a scan handed over, sorted - the groups are scanned in threads of their own */
    private static List<Long> scan(Path dispatcherDir) {
        final List<Long> ids = new CopyOnWriteArrayList<>();
        final long found = ProcessorTaskDirCleaner.scanDispatcherDir(dispatcherDir, ids::add);
        assertEquals(found, ids.size(), "the scan tells how many Task dirs it handed over");
        return ids.stream().sorted().toList();
    }

    /** a scan, then the cleaning of every Task dir it handed over - what the cleaning queue does with them */
    private static List<Enums.TaskCleaningAction> scanAndClean(Path dispatcherDir, long now) {
        final LongFunction<Enums.TaskCleaningAction> cleaner = cleaner(dispatcherDir, now);
        return scan(dispatcherDir).stream().map(cleaner::apply).toList();
    }

    private static long count(List<Enums.TaskCleaningAction> actions, Enums.TaskCleaningAction action) {
        return actions.stream().filter(o -> o==action).count();
    }

    private static Path writeTask(Path dispatcherDir, String group, String task, boolean done, boolean clean,
                                  @Nullable String cleaningPolicy, @Nullable Long finishedOn, boolean withAsset) throws IOException {
        final Path taskDir = dispatcherDir.resolve(group).resolve(task);
        Files.createDirectories(taskDir);
        final ProcessorCoreTask t = new ProcessorCoreTask();
        t.taskId = Long.parseLong(group) * 10_000 + Long.parseLong(task);
        t.execContextId = 1L;
        t.dispatcherUrl = "http://localhost:8080";
        t.clean = clean;
        t.cleaningPolicy = cleaningPolicy;
        t.finishedOn = finishedOn;
        t.reported = done;
        t.delivered = done;
        t.completed = done;
        Files.writeString(taskDir.resolve(Consts.TASK_YAML), ProcessorTaskUtils.toString(t));
        if (withAsset) {
            final Path assetDir = taskDir.resolve(ConstsApi.ASSET_DIR);
            Files.createDirectories(assetDir);
            Files.writeString(assetDir.resolve("payload.py"), "print(1)");
        }
        return taskDir;
    }

    @Test
    public void test_scan_appliesDuePoliciesOnly(@TempDir Path dispatcherDir) throws IOException {
        final String week = "ASSETS, FULL_AFTER_ONE_WEEK";
        final Path expired = writeTask(dispatcherDir, "41", "456", true, false, week, NOW - 8 * DAY, true);
        final Path recent = writeTask(dispatcherDir, "41", "457", true, false, week, NOW - DAY, true);
        final Path notDone = writeTask(dispatcherDir, "41", "458", false, false, week, NOW - 8 * DAY, true);
        final Path noPolicy = writeTask(dispatcherDir, "42", "1", true, false, null, NOW - 8 * DAY, true);
        final Path all = writeTask(dispatcherDir, "42", "2", true, false, "ALL", NOW, false);
        final Path clean = writeTask(dispatcherDir, "42", "3", true, true, null, NOW, false);

        final List<Enums.TaskCleaningAction> r = scanAndClean(dispatcherDir, NOW);

        // was ScanResult(6, 3, 1): 6 Task dirs, 3 deleted as a whole, 1 'asset' sub-dir deleted
        assertEquals(6, r.size());
        assertEquals(3, count(r, Enums.TaskCleaningAction.TASK_DIR));
        assertEquals(1, count(r, Enums.TaskCleaningAction.ASSET_DIR));
        assertTrue(Files.notExists(expired), "a week after finishedOn - the whole dir, as ALL");
        assertTrue(Files.exists(recent.resolve(Consts.TASK_YAML)), "a day after finishedOn - the dir is kept");
        assertTrue(Files.notExists(recent.resolve(ConstsApi.ASSET_DIR)), "but ASSETS of the list is due at once");
        assertTrue(Files.exists(notDone.resolve(ConstsApi.ASSET_DIR)), "a Task which isn't done is never touched");
        assertTrue(Files.exists(noPolicy.resolve(ConstsApi.ASSET_DIR)), "no policy, no 'clean' - kept for analysis");
        assertTrue(Files.notExists(all));
        assertTrue(Files.notExists(clean), "SourceCode's 'clean' is applied to a not loaded Task as well");
        assertTrue(Files.exists(dispatcherDir.resolve("41")), "group dirs themselves are kept");
    }

    @Test
    public void test_scan_secondRun_findsNothingMore(@TempDir Path dispatcherDir) throws IOException {
        writeTask(dispatcherDir, "41", "456", true, false, "ASSETS, FULL_AFTER_ONE_WEEK", NOW - 8 * DAY, true);
        writeTask(dispatcherDir, "41", "457", true, false, "ASSETS, FULL_AFTER_ONE_WEEK", NOW - DAY, true);

        scanAndClean(dispatcherDir, NOW);
        final List<Enums.TaskCleaningAction> second = scanAndClean(dispatcherDir, NOW);

        assertEquals(List.of(Enums.TaskCleaningAction.NONE), second, "the asset dir is already gone, the week hasn't passed");
    }

    @Test
    public void test_scan_theSameTaskOnceItsWeekHasPassed(@TempDir Path dispatcherDir) throws IOException {
        final Path recent = writeTask(dispatcherDir, "41", "457", true, false, "ASSETS, FULL_AFTER_ONE_WEEK", NOW - DAY, false);

        scanAndClean(dispatcherDir, NOW + 6 * DAY - 1);
        assertTrue(Files.exists(recent));
        scanAndClean(dispatcherDir, NOW + 6 * DAY);
        assertTrue(Files.notExists(recent));
    }

    @Test
    public void test_scan_dirsWhichAreNotTaskDirs_areLeftAndNotCounted(@TempDir Path dispatcherDir) throws IOException {
        Files.createDirectories(dispatcherDir.resolve("tmp").resolve("1"));
        Files.createDirectories(dispatcherDir.resolve("41").resolve("x"));
        Files.writeString(dispatcherDir.resolve("41").resolve("readme.txt"), "x");
        final Path withoutYaml = Files.createDirectories(dispatcherDir.resolve("41").resolve("10"));
        final Path broken = Files.createDirectories(dispatcherDir.resolve("41").resolve("11"));
        Files.writeString(broken.resolve(Consts.TASK_YAML), "taskId: [ not a task");

        assertEquals(List.of(410_010L, 410_011L), scan(dispatcherDir), "41/10 and 41/11 are Task dirs by name, nothing else is");
        final List<Enums.TaskCleaningAction> r = scanAndClean(dispatcherDir, NOW);

        assertEquals(List.of(Enums.TaskCleaningAction.NONE, Enums.TaskCleaningAction.NONE), r);
        assertTrue(Files.exists(dispatcherDir.resolve("tmp").resolve("1")));
        assertTrue(Files.exists(dispatcherDir.resolve("41").resolve("x")));
        assertTrue(Files.exists(withoutYaml), "a dir without task.yaml is the startup scan's business");
        assertTrue(Files.exists(broken.resolve(Consts.TASK_YAML)), "an unreadable task.yaml is never a reason to delete");
    }

    @Test
    public void test_scan_absentDispatcherDir(@TempDir Path dir) {
        assertEquals(0L, ProcessorTaskDirCleaner.scanDispatcherDir(dir.resolve("absent"), taskId -> fail("nothing to hand over, #" + taskId)));
    }

    @Test
    public void test_scan_errorWithOneTask_doesntStopTheGroup(@TempDir Path dispatcherDir) throws IOException {
        writeTask(dispatcherDir, "41", "456", true, false, "ALL", NOW, false);
        final Path second = writeTask(dispatcherDir, "41", "457", true, false, "ALL", NOW, false);
        final LongFunction<Enums.TaskCleaningAction> real = cleaner(dispatcherDir, NOW);
        final List<Long> handedOver = new CopyOnWriteArrayList<>();

        final long found = ProcessorTaskDirCleaner.scanDispatcherDir(dispatcherDir, taskId -> {
            if (taskId==410456L) {
                throw new IllegalStateException("a failure of one Task");
            }
            handedOver.add(taskId);
        });

        // was ScanResult(2, 1, 0) - both Task dirs are found, the second one is handed over and cleaned
        assertEquals(2, found);
        assertEquals(List.of(410457L), handedOver);
        assertEquals(Enums.TaskCleaningAction.TASK_DIR, real.apply(handedOver.getFirst()));
        assertTrue(Files.notExists(second));
    }

    @Test
    public void test_numericDirs_orderedByNumber(@TempDir Path dir) throws IOException {
        for (String name : List.of("10", "9", "100", "abc", "1a")) {
            Files.createDirectories(dir.resolve(name));
        }
        Files.writeString(dir.resolve("5"), "a file, not a dir");

        assertEquals(List.of(dir.resolve("9"), dir.resolve("10"), dir.resolve("100")), ProcessorTaskDirCleaner.numericDirs(dir));
    }

    @Test
    public void test_taskYaml_cleaningPolicyList_roundTrip(@TempDir Path dispatcherDir) throws IOException {
        final Path taskDir = writeTask(dispatcherDir, "41", "456", true, false, "ASSETS, FULL_AFTER_ONE_WEEK", NOW, false);
        final String yaml = Files.readString(taskDir.resolve(Consts.TASK_YAML));
        assertTrue(yaml.contains("cleaningPolicy: ASSETS, FULL_AFTER_ONE_WEEK"), yaml);

        try (InputStream is = Files.newInputStream(taskDir.resolve(Consts.TASK_YAML))) {
            assertEquals("ASSETS, FULL_AFTER_ONE_WEEK", ProcessorTaskUtils.to(is).cleaningPolicy);
        }
    }

    @Test
    public void test_taskYaml_writtenWhenItWasAnEnum_isReadAsOneName(@TempDir Path dispatcherDir) throws IOException {
        final Path taskDir = writeTask(dispatcherDir, "41", "456", true, false, "ASSETS, FULL_AFTER_ONE_WEEK", NOW, true);
        final Path taskYaml = taskDir.resolve(Consts.TASK_YAML);
        Files.writeString(taskYaml, Files.readString(taskYaml).replace("cleaningPolicy: ASSETS, FULL_AFTER_ONE_WEEK", "cleaningPolicy: ASSETS"));

        final List<Enums.TaskCleaningAction> r = scanAndClean(dispatcherDir, NOW + 30 * DAY);

        assertEquals(List.of(Enums.TaskCleaningAction.ASSET_DIR), r, "ASSETS only - no week, the dir stays");
        assertTrue(Files.exists(taskYaml));
    }

    private static final ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef CORE =
            new ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef(
                    new ProcessorAndCoreData.DispatcherUrl("http://localhost:64967"), "localhost-64967", 1L, "proc-1", 11L);

    @Test
    public void test_cleaningQueue_aTaskDirQueuedTwice_isCleanedOnce() throws InterruptedException {
        final CountDownLatch firstIsBeingCleaned = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch threeCleaned = new CountDownLatch(3);
        final List<Long> cleaned = new CopyOnWriteArrayList<>();

        final MultiTenantedQueue<ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef, CleanTaskDirEvent> queue =
                ProcessorTaskService.cleaningQueue(e -> {
                    if (e.taskId==1L) {
                        firstIsBeingCleaned.countDown();
                        awaitQuietly(release);
                    }
                    cleaned.add(e.taskId);
                    threeCleaned.countDown();
                });
        try {
            queue.putToQueue(new CleanTaskDirEvent(CORE, 1L, NOW));
            assertTrue(firstIsBeingCleaned.await(10, TimeUnit.SECONDS));

            // #1 is being cleaned; #2 is queued by two scans - another moment, the same Task dir - and #3 once
            queue.putToQueue(new CleanTaskDirEvent(CORE, 2L, NOW));
            queue.putToQueue(new CleanTaskDirEvent(CORE, 2L, NOW + DAY));
            queue.putToQueue(new CleanTaskDirEvent(CORE, 3L, NOW));
            release.countDown();

            assertTrue(threeCleaned.await(10, TimeUnit.SECONDS));
            // a double of #2 would be the third one cleaned, before #3
            assertEquals(List.of(1L, 2L, 3L), List.copyOf(cleaned));
        }
        finally {
            release.countDown();
            queue.shutdown();
        }
    }

    @Test
    public void test_cleaningQueue_isCheckedForDoubles_oneQueuePerCore() {
        final MultiTenantedQueue<ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef, CleanTaskDirEvent> queue =
                ProcessorTaskService.cleaningQueue(e -> {});
        try {
            assertTrue(queue.checkForDouble);
            assertEquals(0, queue.postProcessingDelay);
        }
        finally {
            queue.shutdown();
        }
    }

    @Test
    public void test_applyCleaning_isReachableOnlyThroughTheCleaningQueue() {
        // the lock of a Task is taken by the cleaning only in applyCleaning(), the processFunc of the cleaning queue
        final List<Method> methods = Arrays.stream(ProcessorTaskService.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("applyCleaning"))
                .toList();

        assertEquals(1, methods.size());
        assertTrue(Modifier.isPrivate(methods.getFirst().getModifiers()));
        assertArrayEquals(new Class<?>[]{CleanTaskDirEvent.class}, methods.getFirst().getParameterTypes());
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("not released in 10 seconds");
            }
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
