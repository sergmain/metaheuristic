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

package ai.metaheuristic.ai.dispatcher.exec_context_variable_state;

import ai.metaheuristic.ai.dispatcher.commons.CommonSync;
import ai.metaheuristic.ai.utils.TxUtils;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/**
 * it's a Spring based implementation because we need singleton
 *
 * @author Serge
 * Date: 8/11/2019
 * Time: 10:56 AM
 */
public class ExecContextVariableStateSyncService {

    private static final CommonSync<Long> commonSync = new CommonSync<>();

    public static void checkWriteLockPresent(Long execContextVariableStateId) {
        // 2026-12-08: getWriteLock() counts a user of id in CommonSync, and nothing here unlocks it. Was:
        // if (!getWriteLock(execContextVariableStateId).isHeldByCurrentThread()) {
        if (!commonSync.isWriteLockedByCurrentThread(execContextVariableStateId)) {
            throw new IllegalStateException("976.020 Must be locked by WriteLock");
        }
    }

    public static void checkWriteLockNotPresent(Long execContextVariableStateId) {
        // 2026-12-08: getWriteLock() counts a user of id in CommonSync, and nothing here unlocks it. Was:
        // if (getWriteLock(execContextVariableStateId).isHeldByCurrentThread()) {
        if (commonSync.isWriteLockedByCurrentThread(execContextVariableStateId)) {
            throw new IllegalStateException("976.025 The thread was already locked by WriteLock");
        }
    }

    @SuppressWarnings("WeakerAccess")
    public static ReentrantReadWriteLock.WriteLock getWriteLock(Long execContextVariableStateId) {
        return commonSync.getWriteLock(execContextVariableStateId);
    }

    private static ReentrantReadWriteLock.ReadLock getReadLock(Long execContextVariableStateId) {
        return commonSync.getReadLock(execContextVariableStateId);
    }

    public static <T> T getWithSync(Long execContextVariableStateId, Supplier<T> supplier) {
        TxUtils.checkTxNotExists();
        checkWriteLockNotPresent(execContextVariableStateId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(execContextVariableStateId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    // ForCreation means that the presence of TX won't be checked
    @Nullable
    public static <T> T getWithSyncNullableForCreation(Long execContextVariableStateId, Supplier<T> supplier) {
        checkWriteLockNotPresent(execContextVariableStateId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(execContextVariableStateId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    @Nullable
    public static <T> T getWithSyncNullable(Long execContextVariableStateId, Supplier<T> supplier) {
        TxUtils.checkTxNotExists();
        checkWriteLockNotPresent(execContextVariableStateId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(execContextVariableStateId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    public static void getWithSyncVoid(Long execContextVariableStateId, Runnable runnable) {
        TxUtils.checkTxNotExists();
        checkWriteLockNotPresent(execContextVariableStateId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(execContextVariableStateId);
        try {
            lock.lock();
            runnable.run();
        } finally {
            lock.unlock();
        }
    }

    // 041 Phase 21: the read-only overload keyed by a whole-ExecContext record is gone with the records; every lock of
    // this service is keyed by the ExecContext id
}
