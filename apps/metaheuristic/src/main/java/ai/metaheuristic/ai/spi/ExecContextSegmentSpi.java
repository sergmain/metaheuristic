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

package ai.metaheuristic.ai.spi;

import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 076 (decisions 2.1.14, 2.3.12): the entry point through which a plugin writes into an existing ExecContext - it names
 * Tasks and parts, MH resolves the part records, owns the lock order and the retry.
 *
 * <p>Phase 7 brings only {@link Part}, which MH's own code uses as well ({@code SegmentLocks}); the entry point comes in
 * Phase 8.
 * <p>076 Phase 8: the entry point - {@link #writeTasks}.
 */
@Service
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class ExecContextSegmentSpi {

    /** The parts of a segment, each a record with a lock of its own - in the order their locks are taken (2.1.10). */
    public enum Part { GRAPH, TASK_STATE, VARIABLE_STATE }

    private final ExecContextSegmentReadService segmentReadService;

    /**
     * Locks the given parts of the segments holding taskIds, in MH's order, then runs action - which opens and commits
     * its own transaction. When MH's writes inside it reach a part record not yet locked, the transaction rolls back and
     * MH runs action again with the larger set. action must have no effect outside its transaction.
     *
     * <p>Called with no transaction open; every lock is released when it returns. A Task that no longer exists, or that
     * no segment holds, adds no record. An exception of action itself is not retried and reaches the caller.
     */
    public <T> T writeTasks(Long execContextId, Collection<Long> taskIds, Set<Part> parts, Supplier<T> action) {
        return SegmentLocks.withLocks(segmentReadService.partRecordIdsOfTasks(execContextId, taskIds, parts), action);
    }
}
