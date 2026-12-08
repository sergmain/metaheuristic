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

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import static org.awaitility.Awaitility.await;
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
        // 2026-12-06 (the user): not any more - getLock() doesn't check whether the map holds id, a full map refuses every id. Was:
        // assertNotNull(sync.getLock(0L));
        // assertNotNull(sync.getLock(99_999L));
        assertThrows(CommonSync.CommonSyncMapIsFullException.class, () -> sync.getLock(0L));
    }

    /**
     * 2026-12-08 (the user): an id leaves the map once the last one who got its lock unlocked it - the write lock.
     * Observed through the size limit: 100,000 ids locked and unlocked one by one, then one more id.
     */
    @Test
    void test_lockedAndUnlockedWriteLocks_leaveTheMap() {
        final CommonSync<Long> sync = new CommonSync<>();
        for (long id = 0; id < CommonSync.MAX_SYNC_MAP_SIZE; id++) {
            final ReentrantReadWriteLock.WriteLock lock = sync.getWriteLock(id);
            lock.lock();
            lock.unlock();
        }
        // the characterization of the code as it was: an id stays in the map after its lock was unlocked. Was:
        // assertThrows(CommonSync.CommonSyncMapIsFullException.class, () -> sync.getWriteLock(100_000L), "the 100,001st id");
        assertDoesNotThrow(() -> sync.getWriteLock(100_000L), "the 100,001st id");
    }

    /**
     * 2026-12-08 (the user): the same for the read lock - its unlock() releases the id as well.
     */
    @Test
    void test_lockedAndUnlockedReadLocks_leaveTheMap() {
        final CommonSync<Long> sync = new CommonSync<>();
        for (long id = 0; id < CommonSync.MAX_SYNC_MAP_SIZE; id++) {
            final ReentrantReadWriteLock.ReadLock lock = sync.getReadLock(id);
            lock.lock();
            lock.unlock();
        }
        // the characterization of the code as it was: an id stays in the map after its lock was unlocked. Was:
        // assertThrows(CommonSync.CommonSyncMapIsFullException.class, () -> sync.getReadLock(100_000L), "the 100,001st id");
        assertDoesNotThrow(() -> sync.getReadLock(100_000L), "the 100,001st id");
    }

    /**
     * Removing an id on unlock must not split its lock in two: t2 got the lock of id from the map and waits on it while
     * t1 holds it; t1 unlocks, t2 enters - inside t2 the lock of id is still the one t2 holds (what
     * XxxSyncService.checkWriteLockPresent asks), and a newcomer t3 can't get the write lock of id while t2 holds it.
     * A scratch run on 2026-12-08 showed both broken when unlock() removes the id unconditionally.
     */
    @Test
    void test_aThreadWaitingOnTheLock_andANewcomer_shareOneLock() throws InterruptedException {
        final CommonSync<Long> sync = new CommonSync<>();
        final Long id = 42L;
        final ReentrantReadWriteLock.WriteLock t1 = sync.getWriteLock(id);
        t1.lock();

        final AtomicBoolean t2SeesItsLock = new AtomicBoolean();
        final CountDownLatch t2Inside = new CountDownLatch(1);
        final CountDownLatch t2MayLeave = new CountDownLatch(1);
        final Thread t2 = new Thread(() -> {
            final ReentrantReadWriteLock.WriteLock lock = sync.getWriteLock(id);
            lock.lock();
            try {
                t2SeesItsLock.set(sync.getWriteLock(id).isHeldByCurrentThread());
                t2Inside.countDown();
                t2MayLeave.await();
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            finally {
                lock.unlock();
            }
        }, "t2");
        t2.start();
        try {
            await().atMost(Duration.ofSeconds(10)).until(() -> t2.getState()==Thread.State.WAITING);
            t1.unlock();
            assertTrue(t2Inside.await(10, TimeUnit.SECONDS), "t2 got the lock released by t1");
            assertTrue(t2SeesItsLock.get(), "inside t2, the lock of id is the one t2 holds");

            final ReentrantReadWriteLock.WriteLock t3 = sync.getWriteLock(id);
            final boolean t3Got = t3.tryLock();
            if (t3Got) {
                t3.unlock();
            }
            assertFalse(t3Got, "a newcomer can't get the write lock of id while t2 holds it");
        }
        finally {
            t2MayLeave.countDown();
            t2.join(10_000);
        }
    }

    /**
     * A read lock is shared: r1 and r2 hold the read lock of id at once; r1 unlocks - while r2 still reads, a writer
     * can't get the write lock of id. A scratch run on 2026-12-08 showed it broken when the read lock's unlock() removes
     * the id unconditionally.
     */
    @Test
    void test_aSecondReader_keepsTheLockOfTheId() throws InterruptedException {
        final CommonSync<Long> sync = new CommonSync<>();
        final Long id = 42L;
        final CountDownLatch bothReading = new CountDownLatch(2);
        final CountDownLatch r1MayLeave = new CountDownLatch(1);
        final CountDownLatch r1Left = new CountDownLatch(1);
        final CountDownLatch r2MayLeave = new CountDownLatch(1);
        final Thread r1 = reader(sync, id, bothReading, r1MayLeave, r1Left, "r1");
        final Thread r2 = reader(sync, id, bothReading, r2MayLeave, new CountDownLatch(1), "r2");
        r1.start();
        r2.start();
        try {
            assertTrue(bothReading.await(10, TimeUnit.SECONDS), "r1 and r2 hold the read lock of id at once");
            r1MayLeave.countDown();
            assertTrue(r1Left.await(10, TimeUnit.SECONDS), "r1 unlocked");

            final ReentrantReadWriteLock.WriteLock w = sync.getWriteLock(id);
            final boolean wGot = w.tryLock();
            if (wGot) {
                w.unlock();
            }
            assertFalse(wGot, "a writer can't get the write lock of id while r2 still holds the read lock");
        }
        finally {
            r1MayLeave.countDown();
            r2MayLeave.countDown();
            r1.join(10_000);
            r2.join(10_000);
        }
    }

    private static Thread reader(CommonSync<Long> sync, Long id, CountDownLatch reading, CountDownLatch mayLeave,
                                 CountDownLatch left, String name) {
        return new Thread(() -> {
            final ReentrantReadWriteLock.ReadLock lock = sync.getReadLock(id);
            lock.lock();
            try {
                reading.countDown();
                mayLeave.await();
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            finally {
                lock.unlock();
                left.countDown();
            }
        }, name);
    }
}
