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

package ai.metaheuristic.ai.dispatcher.task;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link TaskTxService#idChunks}: the ids of one findByIds call. NRVV CRITERIA #13674 (ExecContext 16334, 70,582 Tasks,
 * 2026-12-06): getExecStateOfTasks bound every Task id of the ExecContext in one IN list, and PostgreSQL's JDBC driver
 * refuses a statement past 65,535 parameters - the reconciliation, the state page and the readiness check at start failed.
 */
@Execution(ExecutionMode.CONCURRENT)
class TaskTxServiceIdChunksTest {

    private static List<Long> ids(long n) {
        return LongStream.rangeClosed(1, n).boxed().toList();
    }

    @Test
    void test_theIdsOfALargeExecContext() {
        final List<Long> ids = ids(70_582);
        final List<List<Long>> chunks = TaskTxService.idChunks(ids);
        // the characterization of the code as it was: every id in one list. Was:
        // assertEquals(1, chunks.size());
        // assertEquals(ids, chunks.getFirst());
        assertEquals(8, chunks.size(), "70,582 ids in chunks of at most 10,000");
        final List<Long> joined = new ArrayList<>();
        for (List<Long> chunk : chunks) {
            assertFalse(chunk.isEmpty());
            assertTrue(chunk.size() <= 10_000, "a chunk of " + chunk.size());
            joined.addAll(chunk);
        }
        assertEquals(ids, joined, "every id once, in its order");
    }

    @Test
    void test_theChunkBoundary() {
        assertEquals(List.of(), TaskTxService.idChunks(List.of()));
        assertEquals(1, TaskTxService.idChunks(ids(10_000)).size());
        final List<List<Long>> two = TaskTxService.idChunks(ids(10_001));
        assertEquals(2, two.size());
        assertEquals(List.of(10_001L), two.get(1));
    }
}
