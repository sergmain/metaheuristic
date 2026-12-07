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
import ai.metaheuristic.ai.processor.data.ProcessorData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

/**
 * Every @Test uses keys under its own @TempDir - the locks are static and @Test methods run concurrently.
 */
@Execution(CONCURRENT)
class ProcessorTaskSyncServiceTest {

    @Test
    public void test_key_isAbsoluteAndNormalized(@TempDir Path dir) {
        final String key = ProcessorTaskSyncService.key(dir.resolve("a").resolve("..").resolve("b").resolve(Consts.TASK_YAML));

        assertEquals(dir.resolve("b").resolve(Consts.TASK_YAML).toAbsolutePath().toString(), key);
        assertEquals(key, ProcessorTaskSyncService.key(dir.resolve("b").resolve(Consts.TASK_YAML)), "two spellings of one path are one key");
        assertTrue(Path.of(ProcessorTaskSyncService.key(Path.of("relative", Consts.TASK_YAML))).isAbsolute());
    }

    @Test
    public void test_taskYamlKey_isTheKeyOfTheTaskDirOnDisk(@TempDir Path processorPath) {
        final ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef core = new ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef(
            new ProcessorAndCoreData.DispatcherUrl("http://localhost:8080"), "localhost-8080", 1L, "core-1", 2L);

        final ProcessorTaskService service = new ProcessorTaskService(null, null, null, null);
        service.processorPath = processorPath;
        final Path taskYamlOnDisk = service.prepareTaskDir(core, 123456L).resolve(Consts.TASK_YAML);

        // the startup scan locks by the path it found, every other method by taskYamlKey() - one task, one lock
        assertEquals(ProcessorTaskSyncService.key(taskYamlOnDisk), ProcessorTaskService.taskYamlKey(processorPath, core, 123456L));
        assertNotEquals(ProcessorTaskService.taskYamlKey(processorPath, core, 123456L), ProcessorTaskService.taskYamlKey(processorPath, core, 123457L));
    }

    // was: test_oneKey_oneLock - assertSame(getWriteLock(key), getWriteLock(key)); the lock isn't handed out any more

    @Test
    public void test_getWithSync_removesTheKeyOnceDone(@TempDir Path dir) {
        final String key = ProcessorTaskSyncService.key(dir.resolve(Consts.TASK_YAML));
        assertFalse(ProcessorTaskSyncService.isInMap(key));

        final boolean inMapWhileLocked = ProcessorTaskSyncService.getWithSync(key, () -> ProcessorTaskSyncService.isInMap(key));

        assertTrue(inMapWhileLocked, "the key is in the map while the supplier runs");
        assertFalse(ProcessorTaskSyncService.isInMap(key), "the map holds only the keys being processed");
    }

    @Test
    public void test_getWithSync_removesTheKey_evenWhenTheSupplierFails(@TempDir Path dir) {
        final String key = ProcessorTaskSyncService.key(dir.resolve(Consts.TASK_YAML));

        assertThrows(IllegalStateException.class, () -> ProcessorTaskSyncService.getWithSync(key, () -> {
            throw new IllegalStateException("a failure of the cleaning");
        }));

        assertFalse(ProcessorTaskSyncService.isInMap(key));
    }

    @Test
    public void test_heldLock_blocksTheSameTaskOnly(@TempDir Path dir) throws Exception {
        final String locked = ProcessorTaskSyncService.key(dir.resolve("1").resolve(Consts.TASK_YAML));
        final String other = ProcessorTaskSyncService.key(dir.resolve("2").resolve(Consts.TASK_YAML));
        final CountDownLatch isHeld = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch secondEntered = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            final CompletableFuture<Object> holder = CompletableFuture.supplyAsync(() -> ProcessorTaskSyncService.getWithSync(locked, () -> {
                isHeld.countDown();
                awaitQuietly(release);
                return null;
            }), executor);
            try {
                assertTrue(isHeld.await(10, TimeUnit.SECONDS));
                final CompletableFuture<Object> second = CompletableFuture.supplyAsync(() -> ProcessorTaskSyncService.getWithSync(locked, () -> {
                    secondEntered.countDown();
                    return null;
                }), executor);
                assertFalse(secondEntered.await(300, TimeUnit.MILLISECONDS), "the task is locked by another thread");
                assertEquals(42, ProcessorTaskSyncService.getWithSync(other, () -> 42), "another task isn't blocked by it");
                release.countDown();
                assertTrue(secondEntered.await(10, TimeUnit.SECONDS), "released");
                second.join();
            } finally {
                release.countDown();
            }
            holder.join();
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("not released in 10 seconds");
            }
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    public void test_nestedWriteLockOfTheSameTask_isRejected(@TempDir Path dir) {
        final String key = ProcessorTaskSyncService.key(dir.resolve(Consts.TASK_YAML));

        final IllegalStateException e = assertThrows(IllegalStateException.class,
            () -> ProcessorTaskSyncService.getWithSync(key, () -> ProcessorTaskSyncService.getWithSync(key, () -> 1)));

        assertTrue(e.getMessage().startsWith("01.718.040 "), e.getMessage());
        // was: assertTrue(tryWriteLock(key), "the outer lock must be released after the failure");
        assertFalse(ProcessorTaskSyncService.isInMap(key), "the outer lock is released and its key removed after the failure");
        assertEquals(1, ProcessorTaskSyncService.getWithSync(key, () -> 1));
    }

    // was: test_checkWriteLockPresent and test_readUnderOwnWriteLock_isAllowed - checkWriteLockPresent() and the read
    // locks are gone: ProcessorTaskSyncService is used only by ProcessorTaskService.applyCleaning() (the user, 2026-12-06)

    @Test
    public void test_theWriteLockOfATask_isTakenOnlyByTheStandardMethods() {
        // getWithSync(), getWithSyncNullable(), getWithSyncVoid() check the nested lock and lock it themselves -
        // there isn't a method which hands the write lock out to be locked by a caller
        assertTrue(Arrays.stream(ProcessorTaskSyncService.class.getDeclaredMethods()).map(Method::getName).noneMatch("getWriteLockNotHeld"::equals));
    }

    @Test
    public void test_onlyKeyAndOneLambdaMethod_arePublic() {
        // ProcessorTaskSyncService is used only by ProcessorTaskService.applyCleaning(), the processFunc of the cleaning
        // queue (the user, 2026-12-06) - via getWithSync(), which removes the key once the lock is released
        final List<String> publicMethods = Arrays.stream(ProcessorTaskSyncService.class.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers()))
                .map(Method::getName)
                .sorted()
                .toList();

        assertEquals(List.of("getWithSync", "key"), publicMethods);
    }
}
