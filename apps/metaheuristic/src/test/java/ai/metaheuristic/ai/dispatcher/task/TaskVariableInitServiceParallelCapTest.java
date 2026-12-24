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

package ai.metaheuristic.ai.dispatcher.task;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.MhSharedItTest;
import ai.metaheuristic.ai.dispatcher.event.events.InitVariablesEvent;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins how many initializations of InitVariablesEvent {@link TaskVariableInitService#intiVariables} runs at once.
 * MultiTenantedQueue runs a thread per Task with no cap of its own, and an initialization holds a db connection for
 * its reads and for its transaction - ExecContext 16404 exhausted the pool that way.
 *
 * The test holds the lock of every Task, so a worker past the cap parks on the lock of its Task (lock() called by
 * TaskSyncService.getWithSyncVoid), and a worker held back parks in intiVariables before it. The ids are of no
 * ExecContext and no Task: once the locks are released, every worker finds no ExecContext and returns.
 *
 * @author Sergio Lissner
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class TaskVariableInitServiceParallelCapTest extends MhSharedItTest {

    private static final long NO_SUCH_EXEC_CONTEXT_ID = 9_000_000_000L;
    private static final long NO_SUCH_TASK_ID_BASE = 9_000_000_000L;
    private static final int WORKERS = 100;

    private enum Parked { AT_TASK_LOCK, BEFORE_TASK_LOCK }

    @Autowired private TaskVariableInitService taskVariableInitService;

    @Test
    public void test_intiVariables_runsAtMost75AtOnce() throws InterruptedException {
        final List<Long> taskIds = LongStream.range(0, WORKERS).mapToObj(i -> NO_SUCH_TASK_ID_BASE + i).toList();
        final Queue<Throwable> failures = new ConcurrentLinkedQueue<>();
        final List<Thread> workers = new ArrayList<>();
        final Map<Parked, Long> parked;

        // exactly one unlock() per getWriteLock(): CommonSync counts a user of the id per call
        final List<ReentrantReadWriteLock.WriteLock> locks = taskIds.stream().map(TaskSyncService::getWriteLock).toList();
        locks.forEach(Lock::lock);
        try {
            taskIds.forEach(taskId -> workers.add(Thread.ofPlatform()
                    .name("init-cap-" + taskId)
                    .uncaughtExceptionHandler((t, th) -> failures.add(th))
                    .start(() -> taskVariableInitService.intiVariables(new InitVariablesEvent(NO_SUCH_EXEC_CONTEXT_ID, taskId)))));

            await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(50))
                    .until(() -> workers.stream().allMatch(w -> parkedAt(w) != null));
            parked = workers.stream().collect(Collectors.groupingBy(
                    w -> Objects.requireNonNull(parkedAt(w)), () -> new EnumMap<>(Parked.class), Collectors.counting()));
        } finally {
            locks.forEach(Lock::unlock);
        }
        for (Thread w : workers) {
            w.join(Duration.ofSeconds(30));
        }

        assertTrue(workers.stream().noneMatch(Thread::isAlive), "every worker must return once the lock of its Task is released");
        assertTrue(failures.isEmpty(), () -> "a worker failed: " + failures);
        // the cap of TaskVariableInitService: 75, of 100 workers
        assertEquals(75L, parked.getOrDefault(Parked.AT_TASK_LOCK, 0L), "workers past the cap, at the lock of their Task");
        assertEquals(25L, parked.getOrDefault(Parked.BEFORE_TASK_LOCK, 0L), "workers held back by the cap");
    }

    // where a worker is parked: at the lock of its Task - the lock() getWithSyncVoid calls itself, not the lock of
    // CommonSync's map it passes on the way - or in intiVariables before getWithSyncVoid; null while it still runs
    private static @Nullable Parked parkedAt(Thread w) {
        if (w.getState() != Thread.State.WAITING) {
            return null;
        }
        final StackTraceElement[] frames = w.getStackTrace();
        for (int i = 1; i < frames.length; i++) {
            if (isFrame(frames[i], TaskSyncService.class.getName(), "getWithSyncVoid")) {
                return isFrame(frames[i - 1], ReentrantReadWriteLock.WriteLock.class.getName(), "lock") ? Parked.AT_TASK_LOCK : null;
            }
        }
        // the topmost frame out of the JDK
        return Arrays.stream(frames)
                .filter(f -> !f.getClassName().startsWith("java.") && !f.getClassName().startsWith("jdk."))
                .findFirst()
                .filter(f -> isFrame(f, TaskVariableInitService.class.getName(), "intiVariables"))
                .map(f -> Parked.BEFORE_TASK_LOCK)
                .orElse(null);
    }

    private static boolean isFrame(StackTraceElement f, String className, String methodName) {
        return f.getClassName().equals(className) && f.getMethodName().equals(methodName);
    }
}
