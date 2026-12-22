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

package ai.metaheuristic.ai.dispatcher.source_code;

import ai.metaheuristic.ai.dispatcher.commons.CommonSync;
import ai.metaheuristic.ai.utils.TxUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/**
 * @author Serge
 * Date: 11/13/2020
 * Time: 5:45 PM
 */
@Slf4j
public class SourceCodeSyncService {

    private static final CommonSync<Long> commonSync = new CommonSync<>();

    public static void checkWriteLockPresent(Long sourceCodeId) {
        // 2026-12-08: getWriteLock() counts a user of id in CommonSync, and nothing here unlocks it. Was:
        // if (!getWriteLock(sourceCodeId).isHeldByCurrentThread()) {
        if (!commonSync.isWriteLockedByCurrentThread(sourceCodeId)) {
            throw new IllegalStateException("969.020 Must be locked by WriteLock");
        }
    }

    public static void checkWriteLockNotPresent(Long sourceCodeId) {
        // 2026-12-08: getWriteLock() counts a user of id in CommonSync, and nothing here unlocks it. Was:
        // if (getWriteLock(sourceCodeId).isHeldByCurrentThread()) {
        if (commonSync.isWriteLockedByCurrentThread(sourceCodeId)) {
            throw new IllegalStateException("969.025 The thread was already locked by WriteLock");
        }
    }

    @SuppressWarnings("WeakerAccess")
    public static ReentrantReadWriteLock.WriteLock getWriteLock(Long sourceCodeId) {
        return commonSync.getWriteLock(sourceCodeId);
    }

    private static ReentrantReadWriteLock.ReadLock getReadLock(Long sourceCodeId) {
        return commonSync.getReadLock(sourceCodeId);
    }

    public static <T> T getWithSync(Long sourceCodeId, Supplier<T> supplier) {
        TxUtils.checkTxNotExists();
        checkWriteLockNotPresent(sourceCodeId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(sourceCodeId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    // ForCreation means that the presence of TX won't be checked
    public static <T> T getWithSyncForCreation(Long sourceCodeId, Supplier<T> supplier) {
        checkWriteLockNotPresent(sourceCodeId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(sourceCodeId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    // ForCreation means that the presence of TX won't be checked
    @Nullable
    public static <T> T getWithSyncNullableForCreation(Long sourceCodeId, Supplier<T> supplier) {
        checkWriteLockNotPresent(sourceCodeId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(sourceCodeId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    @Nullable
    public static <T> T getWithSyncNullable(Long sourceCodeId, Supplier<T> supplier) {
        TxUtils.checkTxNotExists();
        checkWriteLockNotPresent(sourceCodeId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(sourceCodeId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    public static void getWithSyncVoid(Long sourceCodeId, Runnable runnable) {
        TxUtils.checkTxNotExists();
        checkWriteLockNotPresent(sourceCodeId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(sourceCodeId);
        try {
            lock.lock();
            runnable.run();
        } finally {
            lock.unlock();
        }
    }
}
