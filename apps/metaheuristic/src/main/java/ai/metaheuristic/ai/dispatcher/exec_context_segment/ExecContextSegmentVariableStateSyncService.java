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

import org.jspecify.annotations.Nullable;

import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/**
 * 076 Phase 7 (decision 2.1.9): the write lock of one variable-state record, keyed by
 * {@code ExecContextSegmentVariableState.id}. It guards that record's variable-state entries. A variable-state batch is
 * written per record, under that record's lock only (2.3.11).
 *
 * <p>Error code prefix: {@code 01.932.}
 */
public class ExecContextSegmentVariableStateSyncService {

    private static final PartRecordSync sync = new PartRecordSync("01.932.", "variable-state");

    static PartRecordSync sync() {
        return sync;
    }

    public static void checkWriteLockPresent(Long variableStateId) {
        sync.checkWriteLockPresent(variableStateId);
    }

    public static void checkWriteLockNotPresent(Long variableStateId) {
        sync.checkWriteLockNotPresent(variableStateId);
    }

    public static ReentrantReadWriteLock.WriteLock getWriteLock(Long variableStateId) {
        return sync.getWriteLock(variableStateId);
    }

    public static <T> T getWithSync(Long variableStateId, Supplier<T> supplier) {
        return sync.getWithSync(variableStateId, supplier);
    }

    @Nullable
    public static <T> T getWithSyncNullable(Long variableStateId, Supplier<T> supplier) {
        return sync.getWithSyncNullable(variableStateId, supplier);
    }

    public static void getWithSyncVoid(Long variableStateId, Runnable runnable) {
        sync.getWithSyncVoid(variableStateId, runnable);
    }
}
