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
import org.jspecify.annotations.Nullable;

import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/**
 * @author Serge
 * Date: 11/1/2021
 * Time: 8:01 PM
 */
public class TaskQueueSyncStaticService {

    private static final CommonSync<Integer> commonSync = new CommonSync<>();
    private static final Integer ID = 1;

    private static ReentrantReadWriteLock.WriteLock getWriteLock() {
        return commonSync.getWriteLock(ID);
    }
    private static ReentrantReadWriteLock.ReadLock getReadLock() {
        return commonSync.getReadLock(ID);
    }

    public static void checkWriteLockPresent() {
        // 2026-12-08: getWriteLock() counts a user of ID in CommonSync, and nothing here unlocks it. Was:
        // if (!getWriteLock().isHeldByCurrentThread()) {
        if (!commonSync.isWriteLockedByCurrentThread(ID)) {
            throw new IllegalStateException("975.020 Must be locked by WriteLock");
        }
    }

    public static void checkWriteLockNotPresent() {
        // 2026-12-08: getWriteLock() counts a user of ID in CommonSync, and nothing here unlocks it. Was:
        // if (getWriteLock().isHeldByCurrentThread()) {
        if (commonSync.isWriteLockedByCurrentThread(ID)) {
            throw new IllegalStateException("975.025 The thread was already locked by WriteLock");
        }
    }

    public static void getWithSyncVoid(Runnable runnable) {
        checkWriteLockNotPresent();

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock();
        try {
            lock.lock();
            runnable.run();
        } finally {
            lock.unlock();
        }
    }

    public static <T> T getWithReadSync(Supplier<T> supplier) {
        checkWriteLockNotPresent();

        final ReentrantReadWriteLock.ReadLock lock = getReadLock();
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    public static <T> T getWithSync(Supplier<T> supplier) {
        checkWriteLockNotPresent();

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock();
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    @Nullable
    public static <T> T getWithSyncNullable(Supplier<@Nullable T> supplier) {
        checkWriteLockNotPresent();

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock();
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }
}
