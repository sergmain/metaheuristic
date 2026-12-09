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
 * 076 Phase 7 (decision 2.1.9): the write lock of one graph record, keyed by {@code ExecContextSegmentGraph.id} - never by
 * the ExecContext, never by the segment as a whole. It guards that record's lines and STRUCTURE_HASH (2.2.6). Several
 * records are locked in one operation through {@link SegmentLocks#withLocks}.
 *
 * <p>Error code prefix: {@code 01.930.}
 */
public class ExecContextSegmentGraphSyncService {

    private static final PartRecordSync sync = new PartRecordSync("01.930.", "graph");

    static PartRecordSync sync() {
        return sync;
    }

    public static void checkWriteLockPresent(Long graphId) {
        sync.checkWriteLockPresent(graphId);
    }

    public static void checkWriteLockNotPresent(Long graphId) {
        sync.checkWriteLockNotPresent(graphId);
    }

    public static ReentrantReadWriteLock.WriteLock getWriteLock(Long graphId) {
        return sync.getWriteLock(graphId);
    }

    public static <T> T getWithSync(Long graphId, Supplier<T> supplier) {
        return sync.getWithSync(graphId, supplier);
    }

    @Nullable
    public static <T> T getWithSyncNullable(Long graphId, Supplier<T> supplier) {
        return sync.getWithSyncNullable(graphId, supplier);
    }

    public static void getWithSyncVoid(Long graphId, Runnable runnable) {
        sync.getWithSyncVoid(graphId, runnable);
    }
}
