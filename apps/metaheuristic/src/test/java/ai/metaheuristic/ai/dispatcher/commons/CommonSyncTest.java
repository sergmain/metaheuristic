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

package ai.metaheuristic.ai.dispatcher.commons;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.concurrent.locks.ReentrantReadWriteLock;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The size of {@link CommonSync}'s lock map. NRVV's CRITERIA #13673 (ExecContext 16332, 2026-12-06): ~24 inner
 * splitters at once made thousands of Task locks, the entry of a Task created early became the eldest of the
 * insertion-ordered map while the Task was processed and was evicted while held - the next getWriteLock(id) made a new,
 * unheld lock and TaskSyncService.checkWriteLockPresent threw "978.020 Must be locked by WriteLock".
 * <p>The fix (the user, 2026-12-06): the map holds only active entries - nothing is evicted by the number of entries;
 * MAX_SYNC_MAP_SIZE is 100,000, and a new id past it is refused with an explicit exception that CommonSync.map is full.
 */
@Execution(ExecutionMode.CONCURRENT)
class CommonSyncTest {

    @Test
    void test_aHeldLock_andNewerEntries() {
        final CommonSync<Long> sync = new CommonSync<>();
        final ReentrantReadWriteLock.WriteLock held = sync.getWriteLock(0L);
        held.lock();
        try {
            for (long id = 1; id <= 50_000; id++) {
                sync.getLock(id);
            }
            // the characterization of the code as it was: the 10,001st entry evicts the eldest, held or not. Was:
            // assertFalse(sync.getWriteLock(0L).isHeldByCurrentThread(), "the held lock of id 0 was evicted");
            assertSame(held, sync.getWriteLock(0L), "id 0 keeps its lock");
            assertTrue(sync.getWriteLock(0L).isHeldByCurrentThread(), "the held lock of id 0 is not evicted");
        }
        finally {
            held.unlock();
        }
    }

    @Test
    void test_aFullMap_refusesANewId_withAnExplicitException() {
        final CommonSync<Long> sync = new CommonSync<>();
        for (long id = 0; id < 100_000; id++) {
            sync.getLock(id);
        }
        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> sync.getLock(100_000L),
            "the 100,001st id");
        assertEquals("CommonSyncMapIsFullException", e.getClass().getSimpleName());
        assertTrue(e.getMessage().contains("CommonSync.map is full"), e.getMessage());
        // an id the map holds is still served
        assertNotNull(sync.getLock(0L));
        assertNotNull(sync.getLock(99_999L));
    }

    @Test
    void test_remove_theEntryOfAnIdIsGone() {
        // for a caller which is the only user of its ids, see ProcessorTaskSyncService.getWithSync()
        final CommonSync<Long> sync = new CommonSync<>();
        final ReentrantReadWriteLock first = sync.getLock(1L);
        sync.getLock(2L);
        assertTrue(sync.contains(1L));

        sync.remove(1L);

        assertFalse(sync.contains(1L));
        assertTrue(sync.contains(2L), "only the removed id is gone");
        assertNotSame(first, sync.getLock(1L), "a removed id gets a new lock");
    }

    @Test
    void test_aFullMap_freedByRemove_servesANewIdAgain() {
        final CommonSync<Long> sync = new CommonSync<>();
        for (long id = 0; id < 100_000; id++) {
            sync.getLock(id);
        }
        assertThrows(IllegalStateException.class, () -> sync.getLock(100_000L));

        sync.remove(0L);

        assertNotNull(sync.getLock(100_000L));
    }
}
