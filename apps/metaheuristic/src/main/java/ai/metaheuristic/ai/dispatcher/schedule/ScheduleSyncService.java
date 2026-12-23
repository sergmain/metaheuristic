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

package ai.metaheuristic.ai.dispatcher.schedule;

import ai.metaheuristic.ai.dispatcher.commons.CommonSync;
import ai.metaheuristic.ai.utils.TxUtils;

import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/**
 * The lock of a schedule: every write of the schedule and of its runs is done under it, except what a launch writes into
 * its own run. It's the outermost lock - no code which holds the lock of a SourceCode or of an ExecContext asks for it.
 *
 * <p>Error code prefix: {@code 01.882.} (unique to this class).
 *
 * <p>Date: 12/22/2026
 */
public class ScheduleSyncService {

    private static final CommonSync<Long> commonSync = new CommonSync<>();

    public static void checkWriteLockPresent(Long scheduleId) {
        if (!commonSync.isWriteLockedByCurrentThread(scheduleId)) {
            throw new IllegalStateException("01.882.020 Must be locked by WriteLock");
        }
    }

    public static void checkWriteLockNotPresent(Long scheduleId) {
        if (commonSync.isWriteLockedByCurrentThread(scheduleId)) {
            throw new IllegalStateException("01.882.040 The thread was already locked by WriteLock");
        }
    }

    public static <T> T getWithSync(Long scheduleId, Supplier<T> supplier) {
        TxUtils.checkTxNotExists();
        checkWriteLockNotPresent(scheduleId);

        final ReentrantReadWriteLock.WriteLock lock = commonSync.getWriteLock(scheduleId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    public static void getWithSyncVoid(Long scheduleId, Runnable runnable) {
        TxUtils.checkTxNotExists();
        checkWriteLockNotPresent(scheduleId);

        final ReentrantReadWriteLock.WriteLock lock = commonSync.getWriteLock(scheduleId);
        try {
            lock.lock();
            runnable.run();
        } finally {
            lock.unlock();
        }
    }
}
