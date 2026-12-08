/*
/*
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

package ai.metaheuristic.ai.dispatcher.commons;

import lombok.Data;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * @author Serge
 * Date: 8/14/2020
 * Time: 3:24 PM
 */
public class CommonSync<T> {

    // 2026-12-06 (NRVV CRITERIA #13673, ExecContext 16332): the 10,001st entry evicted the eldest one even while its
    // lock was held - "978.020 Must be locked by WriteLock" on 36 Tasks. The map holds only active entries: nothing is
    // evicted by the number of entries; a new id past MAX_SYNC_MAP_SIZE is refused with CommonSyncMapIsFullException.
    // Was: private static final int MAX_SYNC_MAP_SIZE = 10000;
    public static final int MAX_SYNC_MAP_SIZE = 100_000;

    /** Error code prefix: {@code 01.990.} (unique to this class). */
    public static class CommonSyncMapIsFullException extends IllegalStateException {
        public CommonSyncMapIsFullException(String message) {
            super(message);
        }
    }

    /**
     * 2026-12-08 (the user): the write lock of one id, as {@link #getWriteLock} hands it out. Its unlock() releases the id
     * ({@link #release}) before the actual release of the lock - the id leaves the map once nobody who got it from
     * {@link #getLock} still uses it.
     */
    public static class CommonSyncWriteLock<T> extends ReentrantReadWriteLock.WriteLock {
        public final T key;
        private final Runnable release;

        CommonSyncWriteLock(T key, ReentrantReadWriteLock lock, Runnable release) {
            super(lock);
            this.key = key;
            this.release = release;
        }

        @Override
        public void unlock() {
            // not held by the current thread - ReentrantReadWriteLock throws IllegalMonitorStateException, nothing is released
            // 2026-12-08 (the user): exactly one unlock() per getWriteLock() - it releases its user unconditionally. Was:
            // if (isHeldByCurrentThread()) {
            //     release.run();
            // }
            release.run();
            super.unlock();
        }
    }

    /**
     * 2026-12-08 (the user): the read lock of one id, as {@link #getReadLock} hands it out - released the same way as
     * {@link CommonSyncWriteLock}. A read lock is shared: the id stays while another reader still holds it.
     */
    public static class CommonSyncReadLock<T> extends ReentrantReadWriteLock.ReadLock {
        public final T key;
        private final Runnable release;

        CommonSyncReadLock(T key, ReentrantReadWriteLock lock, Runnable release) {
            super(lock);
            this.key = key;
            this.release = release;
        }

        @Override
        public void unlock() {
            // not held by the current thread - ReentrantReadWriteLock throws IllegalMonitorStateException, nothing is released
            // 2026-12-08 (the user): exactly one unlock() per getReadLock() - it releases its user unconditionally. Was:
            // if (lock.getReadHoldCount() > 0) {
            //     release.run();
            // }
            release.run();
            super.unlock();
        }
    }

    // 2026-12-08: no @Data - a lock holder is equal only to itself, and users must not get a public setter. Was:
    // @Data
    public static class TimedLock<T> {
        public volatile long mills;
        public final ReentrantReadWriteLock lock;
        public final CommonSyncWriteLock<T> writeLock;
        public final CommonSyncReadLock<T> readLock;
        // guarded by CommonSync.writeLock: getLock() calls whose write or read lock wasn't unlocked yet
        private int users;

        // 2026-12-08: an entry of the map is made only by getLock(). Was:
        // public TimedLock() {
        //     this.mills = System.currentTimeMillis();
        //     this.lock = new ReentrantReadWriteLock();
        // }
        // public TimedLock(ReentrantReadWriteLock lock) {
        //     this.mills = System.currentTimeMillis();
        //     this.lock = lock;
        // }
        TimedLock(T key, CommonSync<T> commonSync) {
            this.mills = System.currentTimeMillis();
            this.lock = new ReentrantReadWriteLock();
            this.writeLock = new CommonSyncWriteLock<>(key, lock, () -> commonSync.release(key, this));
            this.readLock = new CommonSyncReadLock<>(key, lock, () -> commonSync.release(key, this));
        }
    }

    // 2026-12-08 (the user): the map cleans itself - an id leaves it with the release of its last user, so no eviction
    // by age either. Was:
    // private final LinkedHashMap<T, TimedLock<T>> map = new LinkedHashMap<>(100) {
    //     protected boolean removeEldestEntry(Map.Entry<T, TimedLock<T>> eldest) {
            // TODO p0 2023-07-30 there is a possible situation
            //  when a number of active locks greater than MAX_SYNC_MAP_SIZE and the last lock is active,
            //  then deleting this lock (the last lock in map) and in the same time requesting a new lock for the same T
            //  will lead to situation when there are 2 WriteLock for one T
            // 2026-12-06: no eviction by size - getLock refuses a new id once the map is full. Was:
            // return this.size()>MAX_SYNC_MAP_SIZE || System.currentTimeMillis() - eldest.getValue().mills > ONE_HOUR_TO_MILLS;
    //         return System.currentTimeMillis() - eldest.getValue().mills > ONE_HOUR_TO_MILLS;
    //     }
    // };
    private final HashMap<T, TimedLock<T>> map = new HashMap<>(1000);

    // 2026-12-08: the caller is a user of id until it unlocks the returned lock - exactly one unlock() per call. Was:
    // return getLock(id).writeLock();
    public ReentrantReadWriteLock.WriteLock getWriteLock(T id) {
        return getLock(id).writeLock;
    }

    // 2026-12-08: the caller is a user of id until it unlocks the returned lock - exactly one unlock() per call. Was:
    // return getLock(id).readLock();
    public ReentrantReadWriteLock.ReadLock getReadLock(T id) {
        return getLock(id).readLock;
    }

    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final ReentrantReadWriteLock.WriteLock writeLock = lock.writeLock();

    // 2026-12-08: returns the entry of id with its write and read lock, and counts the caller as a user of id. Was:
    // public ReentrantReadWriteLock getLock(T id) {
    public TimedLock<T> getLock(T id) {
        writeLock.lock();
        try {
            if (map.size() >= MAX_SYNC_MAP_SIZE*2) {
                throw new CommonSyncMapIsFullException("01.990.010 CommonSync.map is full: " + map.size()
                        + " entries, MAX_SYNC_MAP_SIZE " + MAX_SYNC_MAP_SIZE + " - looks like it is a leak for locks");
            }
            // Was: final TimedLock timedLock = map.computeIfAbsent(id, (o) ->new TimedLock());
            final TimedLock<T> timedLock = map.computeIfAbsent(id, (o) -> new TimedLock<>(o, this));
            timedLock.mills = System.currentTimeMillis();
            timedLock.users++;
            // Was: return timedLock.lock;
            return timedLock;
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * 2026-12-08 (the user): called by the unlock() of the write or read lock of id, before the actual release of the
     * lock. The caller is no longer a user of id; the last user takes id out of the map. A thread waiting on the lock,
     * or one between getWriteLock() and lock(), is still a user - id stays, and a newcomer gets the same lock.
     * remove(id, timedLock): an entry evicted by removeEldestEntry() never takes a newer entry of id with it.
     */
    void release(T id, TimedLock<T> timedLock) {
        writeLock.lock();
        try {
            if (--timedLock.users <= 0) {
                map.remove(id, timedLock);
            }
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * 2026-12-08: whether the current thread holds the write lock of id - for XxxSyncService.checkWriteLockPresent() /
     * checkWriteLockNotPresent(). It neither makes an entry nor counts a user: getWriteLock(id) there counts a user that
     * is never unlocked, and id would never leave the map. A thread holding the write lock of id is its user, so the
     * entry of id is in the map.
     */
    public boolean isWriteLockedByCurrentThread(T id) {
        writeLock.lock();
        try {
            final TimedLock<T> timedLock = map.get(id);
            return timedLock != null && timedLock.lock.isWriteLockedByCurrentThread();
        } finally {
            writeLock.unlock();
        }
    }


}
