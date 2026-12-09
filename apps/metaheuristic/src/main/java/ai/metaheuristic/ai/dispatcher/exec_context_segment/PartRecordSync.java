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

package ai.metaheuristic.ai.dispatcher.exec_context_segment;

import ai.metaheuristic.ai.dispatcher.commons.CommonSync;
import ai.metaheuristic.ai.utils.TxUtils;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/**
 * 076 Phase 7 (decisions 2.1.9, 2.1.15): the write locks of one kind of part record, keyed by the record's own id, over
 * {@link CommonSync} - an id leaves the map with the release of its last user. The three part-record sync services are
 * its static faces; they keep the shape of the ExecContext-keyed services they replace, without the
 * {@code ...ForCreation} variants (decision 2.1.12: a record created by the current transaction needs no lock).
 */
final class PartRecordSync {

    private final CommonSync<Long> commonSync = new CommonSync<>();
    private final String codePrefix;
    private final String partName;

    /** @param codePrefix the error-code prefix of the service, e.g. {@code "01.930."} */
    PartRecordSync(String codePrefix, String partName) {
        this.codePrefix = codePrefix;
        this.partName = partName;
    }

    void checkWriteLockPresent(Long recordId) {
        if (!commonSync.isWriteLockedByCurrentThread(recordId)) {
            throw new IllegalStateException(codePrefix + "010 Must be locked by WriteLock, " + partName + " record #" + recordId);
        }
    }

    void checkWriteLockNotPresent(Long recordId) {
        if (commonSync.isWriteLockedByCurrentThread(recordId)) {
            throw new IllegalStateException(codePrefix + "020 The thread was already locked by WriteLock, " + partName + " record #" + recordId);
        }
    }

    boolean isWriteLockedByCurrentThread(Long recordId) {
        return commonSync.isWriteLockedByCurrentThread(recordId);
    }

    /** The caller is a user of {@code recordId} until it unlocks the returned lock - exactly one unlock() per call. */
    ReentrantReadWriteLock.WriteLock getWriteLock(Long recordId) {
        return commonSync.getWriteLock(recordId);
    }

    <T> T getWithSync(Long recordId, Supplier<T> supplier) {
        TxUtils.checkTxNotExists();
        checkWriteLockNotPresent(recordId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(recordId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    @Nullable
    <T> T getWithSyncNullable(Long recordId, Supplier<T> supplier) {
        TxUtils.checkTxNotExists();
        checkWriteLockNotPresent(recordId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(recordId);
        try {
            lock.lock();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    void getWithSyncVoid(Long recordId, Runnable runnable) {
        TxUtils.checkTxNotExists();
        checkWriteLockNotPresent(recordId);

        final ReentrantReadWriteLock.WriteLock lock = getWriteLock(recordId);
        try {
            lock.lock();
            runnable.run();
        } finally {
            lock.unlock();
        }
    }
}
