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

package ai.metaheuristic.ai.dispatcher.variable;

import ai.metaheuristic.ai.dispatcher.commons.CommonSync;
import ai.metaheuristic.ai.utils.TxUtils;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/**
 * @author Serge
 * Date: 2/26/2021
 * Time: 11:35 PM
 */
@Slf4j
public class VariableSyncService {

    private static final CommonSync<Long> commonSync = new CommonSync<>();

    public static void checkWriteLockPresent(Long variableId) {
        // 2026-12-08: getWriteLock() counts a user of id in CommonSync, and nothing here unlocks it. Was:
        // if (!getWriteLock(variableId).isHeldByCurrentThread()) {
        if (!commonSync.isWriteLockedByCurrentThread(variableId)) {
            throw new IllegalStateException("973.020 Must be locked by WriteLock");
        }
    }

    public static void checkWriteLockNotPresent(Long variableId) {
        // 2026-12-08: getWriteLock() counts a user of id in CommonSync, and nothing here unlocks it. Was:
        // if (getWriteLock(variableId).isHeldByCurrentThread()) {
        if (commonSync.isWriteLockedByCurrentThread(variableId)) {
            throw new IllegalStateException("973.025 The thread was already locked by WriteLock");
        }
    }

    @SuppressWarnings("WeakerAccess")
    public static ReentrantReadWriteLock.WriteLock getWriteLock(Long taskId) {
        return commonSync.getWriteLock(taskId);
    }

    private static ReentrantReadWriteLock.ReadLock getReadLock(Long taskId) {
        return commonSync.getReadLock(taskId);
    }

    public static <T> T getWithSync(Long variableId, Supplier<T> supplier) {
        TxUtils.checkTxNotExists();
        checkWriteLockNotPresent(variableId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(variableId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    // ForCreation means that the presence of TX won't be checked
    public static <T> T getWithSyncForCreation(Long variableId, Supplier<T> supplier) {
        checkWriteLockNotPresent(variableId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(variableId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    // ForCreation means that the presence of TX won't be checked
    @Nullable
    public static <T> T getWithSyncNullableForCreation(Long variableId, Supplier<T> supplier) {
        checkWriteLockNotPresent(variableId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(variableId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    public static void getWithSyncVoidForCreation(Long variableId, Runnable runnable) {
        checkWriteLockNotPresent(variableId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(variableId);
        try {
            lock.lock();
            runnable.run();
        } finally {
            lock.unlock();
        }
    }

    public static void getWithSyncVoid(Long variableId, Runnable runnable) {
        TxUtils.checkTxNotExists();
        checkWriteLockNotPresent(variableId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(variableId);
        try {
            lock.lock();
            runnable.run();
        } finally {
            lock.unlock();
        }
    }

    @Nullable
    public static <T> T getWithSyncNullable(Long variableId, Supplier<T> supplier) {
        checkWriteLockNotPresent(variableId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(variableId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }
}
