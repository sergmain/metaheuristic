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

import ai.metaheuristic.ai.dispatcher.commons.CommonSync;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/**
 * The lock of a Task at the Processor. The key is the absolute path to the Task's task.yaml, see {@link #key(Path)},
 * so one Task has one lock whichever core and Dispatcher it belongs to, and Tasks don't wait for each other.
 * A Task is changed and written to its task.yaml under its write lock; a state of a Task made of several fields is read
 * under its read lock. A nested lock of the same Task by the same thread isn't allowed - see {@link #checkWriteLockNotPresent}.
 * Reference: ai.metaheuristic.ai.dispatcher.task.TaskSyncService.
 *
 * <p>2026-12-06 (the user): used only by ProcessorTaskService.applyCleaning() - the processFunc of the cleaning queue,
 * an MTQ with one queue per core - and only via the lambda-based {@link #getWithSync}, which removes the key once the
 * lock is released. A core cleans one Task dir at a time and a task.yaml path belongs to one core, so no other thread
 * holds or waits for that key, and the map holds only the keys being cleaned right now - one per core at most.
 * Before, every Task dir the cleaning touched left its key in the map for an hour and filled it.
 *
 * <p>Error code prefix: {@code 01.718.} (unique to this class).
 */
@Slf4j
public class ProcessorTaskSyncService {

    private static final CommonSync<String> commonSync = new CommonSync<>();

    /** @return the key of the lock of a Task - the absolute, normalized path to its task.yaml */
    public static String key(Path taskYaml) {
        return taskYaml.toAbsolutePath().normalize().toString();
    }

    // Was: public static void checkWriteLockPresent(String key) - "01.718.020 Must be locked by WriteLock"; nothing but
    // applyCleaning() takes the lock now, so there's nothing to check it for (the user, 2026-12-06)

    private static void checkWriteLockNotPresent(String key) {
        if (getWriteLock(key).isHeldByCurrentThread()) {
            throw new IllegalStateException("01.718.040 The thread was already locked by WriteLock, key: " + key);
        }
    }

    private static ReentrantReadWriteLock.WriteLock getWriteLock(String key) {
        return commonSync.getWriteLock(key);
    }

    // Was: public static ReentrantReadWriteLock.ReadLock getReadLock(String key) - the read locks are gone, see below

    /** @return true while the key is in the map - i.e. while its Task dir is being cleaned. For tests. */
    static boolean isInMap(String key) {
        return commonSync.contains(key);
    }

    // Was: getWriteLockNotHeld(key) - "@return the write lock of a Task for locking it - after checking that the current
    // thread doesn't hold it already". Removed (the user, 2026-12-06): the write lock of a Task is taken only by
    // getWithSync(), getWithSyncNullable() and getWithSyncVoid(), which check it themselves, as TaskSyncService does.

    /**
     * Runs supplier under the write lock of key, then removes key from the map - see the class's comment: the only user
     * is ProcessorTaskService.applyCleaning(), so no other thread holds or waits for the key when it's removed.
     */
    public static <T> T getWithSync(String key, Supplier<T> supplier) {
        checkWriteLockNotPresent(key);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(key);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
            commonSync.remove(key);
        }
    }

    // Was: getWithSyncNullable(key, supplier), getWithSyncVoid(key, runnable), getWithReadSync(key, supplier) - "Reads a
    // state of a Task under its read lock. Reading while holding its write lock is allowed." - and getWithReadSyncVoid(key,
    // runnable). Removed (the user, 2026-12-06): ProcessorTaskSyncService is used only by applyCleaning(), via getWithSync().
}
