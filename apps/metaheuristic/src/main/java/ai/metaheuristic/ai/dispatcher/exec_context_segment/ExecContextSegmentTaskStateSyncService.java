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
 * 076 Phase 7 (decision 2.1.9): the write lock of one task-state record, keyed by {@code ExecContextSegmentTaskState.id}.
 * It guards that record's states and registered lines, the tries of its segment (2.3.13) and the join records of the join
 * Tasks of its segment (2.1.11). Several records are locked in one operation through {@link SegmentLocks#withLocks}.
 *
 * <p>Error code prefix: {@code 01.931.}
 */
public class ExecContextSegmentTaskStateSyncService {

    private static final PartRecordSync sync = new PartRecordSync("01.931.", "task-state");

    static PartRecordSync sync() {
        return sync;
    }

    public static void checkWriteLockPresent(Long taskStateId) {
        sync.checkWriteLockPresent(taskStateId);
    }

    public static void checkWriteLockNotPresent(Long taskStateId) {
        sync.checkWriteLockNotPresent(taskStateId);
    }

    public static ReentrantReadWriteLock.WriteLock getWriteLock(Long taskStateId) {
        return sync.getWriteLock(taskStateId);
    }

    public static <T> T getWithSync(Long taskStateId, Supplier<T> supplier) {
        return sync.getWithSync(taskStateId, supplier);
    }

    @Nullable
    public static <T> T getWithSyncNullable(Long taskStateId, Supplier<T> supplier) {
        return sync.getWithSyncNullable(taskStateId, supplier);
    }

    public static void getWithSyncVoid(Long taskStateId, Runnable runnable) {
        sync.getWithSyncVoid(taskStateId, runnable);
    }
}
