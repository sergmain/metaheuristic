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

package ai.metaheuristic.ai.dispatcher.task;

import ai.metaheuristic.ai.dispatcher.commons.CommonSync;
import ai.metaheuristic.ai.utils.TxUtils;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/**
 * @author Serge
 * Date: 7/27/2019
 * Time: 8:26 PM
 */
@Slf4j
public class TaskSyncService {

    private static final CommonSync<Long> commonSync = new CommonSync<>();

    public static void checkWriteLockPresent(Long taskId) {
        // 2026-12-08: getWriteLock() counts a user of id in CommonSync, and nothing here unlocks it. Was:
        // if (!getWriteLock(taskId).isHeldByCurrentThread()) {
        if (!commonSync.isWriteLockedByCurrentThread(taskId)) {
            throw new IllegalStateException("978.020 Must be locked by WriteLock");
        }
    }

    public static void checkWriteLockNotPresent(Long taskId) {
        // 2026-12-08: getWriteLock() counts a user of id in CommonSync, and nothing here unlocks it. Was:
        // if (getWriteLock(taskId).isHeldByCurrentThread()) {
        if (commonSync.isWriteLockedByCurrentThread(taskId)) {
            throw new IllegalStateException("978.025 The thread was already locked by WriteLock");
        }
    }

    @SuppressWarnings("WeakerAccess")
    public static ReentrantReadWriteLock.WriteLock getWriteLock(Long taskId) {
        return commonSync.getWriteLock(taskId);
    }

    private static ReentrantReadWriteLock.ReadLock getReadLock(Long taskId) {
        return commonSync.getReadLock(taskId);
    }

    public static <T> T getWithSync(Long taskId, Supplier<T> supplier) {
        TxUtils.checkTxNotExists();
        checkWriteLockNotPresent(taskId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(taskId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    // ForCreation means that the presence of TX won't be checked
    public static <T> T getWithSyncForCreation(Long taskId, Supplier<T> supplier) {
        checkWriteLockNotPresent(taskId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(taskId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    // ForCreation means that the presence of TX won't be checked
    @Nullable
    public static <T> T getWithSyncNullableForCreation(Long taskId, Supplier<T> supplier) {
        checkWriteLockNotPresent(taskId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(taskId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    public static <T> @Nullable T getWithSyncNullable(Long taskId, Supplier<@Nullable T> supplier) {
        checkWriteLockNotPresent(taskId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(taskId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    public static void getWithSyncVoid(Long taskId, Runnable runnable) {
        checkWriteLockNotPresent(taskId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(taskId);
        try {
            lock.lock();
            runnable.run();
        } finally {
            lock.unlock();
        }
    }
}
