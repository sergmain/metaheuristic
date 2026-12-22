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

import ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part;
import ai.metaheuristic.ai.utils.TxUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/**
 * 076 Phase 7 (decisions 2.1.10, 2.1.12, 2.1.13): the part-record locks of one operation.
 *
 * <ul>
 *   <li>One total order: by part (graph, then task state, then variable state), within a part by record id ascending; a
 *   thread never waits for a lock that comes before one it holds.</li>
 *   <li>A writer whose records are found only while it walks (the SKIPPED closure, joins) locks what it knows; a write
 *   inside its transaction that reaches a record outside the locked set throws {@link LockSetTooSmallException}, the
 *   transaction rolls back, every lock is released and the action runs again with the union.</li>
 *   <li>A record created by the current transaction needs no lock: no other thread can know its id before commit.</li>
 *   <li>Locks are taken for one action - one transaction - and released right after it.</li>
 *   <li>A caller inside the action that turns {@link LockSetTooSmallException} into an exception of its own (the catch-all
 *   of an internal Function's transaction, say) still makes the action run again: what {@link #checkLocked} found missing
 *   is kept for the attempt. An action that swallows the signal and ends normally fails with {@code 01.933.060} - its
 *   transaction did not write what it had to.</li>
 * </ul>
 *
 * <p>Error code prefix: {@code 01.933.}
 */
public final class SegmentLocks {

    private SegmentLocks() {
    }

    /** Attempts of {@link #withLocks} before it gives up; each attempt holds strictly more records than the one before. */
    public static final int MAX_ATTEMPTS = 32;

    /** The parts a writer takes (decision 2.1.10's list in plan 076 Phase 7). */
    public static final Set<Part> PARTS_TASK_STATE = Set.copyOf(EnumSet.of(Part.TASK_STATE));
    public static final Set<Part> PARTS_VARIABLE_STATE = Set.copyOf(EnumSet.of(Part.VARIABLE_STATE));
    public static final Set<Part> PARTS_GRAPH = Set.copyOf(EnumSet.of(Part.GRAPH));
    public static final Set<Part> PARTS_GRAPH_AND_TASK_STATE = Set.copyOf(EnumSet.of(Part.GRAPH, Part.TASK_STATE));
    public static final Set<Part> PARTS_ALL = Set.copyOf(EnumSet.allOf(Part.class));

    /**
     * Thrown inside a transaction by a write to a part record whose lock the thread does not hold; names every record the
     * transaction found it needs. The transaction rolls back.
     */
    public static final class LockSetTooSmallException extends RuntimeException {
        public final Map<Part, Set<Long>> needed;

        public LockSetTooSmallException(Map<Part, ? extends Collection<Long>> needed) {
            super("01.933.010 the transaction writes part records whose locks the thread does not hold: " + needed);
            this.needed = Collections.unmodifiableMap(normalize(needed));
        }
    }

    /** One part record, ordered by part, then id - the order locks are taken in. */
    public record PartRecord(Part part, Long id) implements Comparable<PartRecord> {
        @Override
        public int compareTo(PartRecord o) {
            final int c = part.compareTo(o.part);
            return c != 0 ? c : id.compareTo(o.id);
        }
    }

    // the records whose locks withLocks() holds on this thread, for nested calls
    private static final ThreadLocal<TreeSet<PartRecord>> HELD = ThreadLocal.withInitial(TreeSet::new);

    // the records checkLocked() found missing during the current attempt of withLocks() on this thread; null outside withLocks()
    private static final ThreadLocal<Map<Part, Set<Long>>> MISSING = new ThreadLocal<>();

    // TransactionSynchronizationManager resource: the part records created by the current transaction
    private static final Object CREATED_KEY = new Object();

    static PartRecordSync syncOf(Part part) {
        return switch (part) {
            case GRAPH -> ExecContextSegmentGraphSyncService.sync();
            case TASK_STATE -> ExecContextSegmentTaskStateSyncService.sync();
            case VARIABLE_STATE -> ExecContextSegmentVariableStateSyncService.sync();
        };
    }

    /** {@code recordIds} without empty parts, each part's ids sorted and distinct. */
    public static Map<Part, Set<Long>> normalize(Map<Part, ? extends Collection<Long>> recordIds) {
        final Map<Part, Set<Long>> m = new EnumMap<>(Part.class);
        recordIds.forEach((part, ids) -> {
            if (!ids.isEmpty()) {
                m.computeIfAbsent(part, p -> new TreeSet<>()).addAll(ids);
            }
        });
        return m;
    }

    /** The records of {@code recordIds} in the one total order of decision 2.1.10. */
    public static List<PartRecord> lockOrder(Map<Part, ? extends Collection<Long>> recordIds) {
        return recordIds.entrySet().stream()
                .flatMap(e -> e.getValue().stream().map(id -> new PartRecord(e.getKey(), id)))
                .distinct().sorted().toList();
    }

    public static Map<Part, Set<Long>> union(Map<Part, ? extends Collection<Long>> a, Map<Part, ? extends Collection<Long>> b) {
        final Map<Part, Set<Long>> m = normalize(a);
        normalize(b).forEach((part, ids) -> m.computeIfAbsent(part, p -> new TreeSet<>()).addAll(ids));
        return m;
    }

    public static boolean isWriteLockedByCurrentThread(Part part, Long recordId) {
        return syncOf(part).isWriteLockedByCurrentThread(recordId);
    }

    /** Records that the current transaction created the part record - it needs no lock until the transaction ends. */
    public static void registerCreated(Part part, Long recordId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("01.933.050 a part record is created outside a transaction: " + part + " #" + recordId);
        }
        createdInCurrentTransaction(true).add(new PartRecord(part, recordId));
    }

    public static boolean isCreatedInCurrentTransaction(Part part, Long recordId) {
        return TransactionSynchronizationManager.isSynchronizationActive()
               && createdInCurrentTransaction(false).contains(new PartRecord(part, recordId));
    }

    @SuppressWarnings("unchecked")
    private static Set<PartRecord> createdInCurrentTransaction(boolean bind) {
        final Set<PartRecord> created = (Set<PartRecord>) TransactionSynchronizationManager.getResource(CREATED_KEY);
        if (created != null || !bind) {
            return created == null ? Set.of() : created;
        }
        final Set<PartRecord> fresh = new HashSet<>();
        TransactionSynchronizationManager.bindResource(CREATED_KEY, fresh);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                TransactionSynchronizationManager.unbindResourceIfPossible(CREATED_KEY);
            }
        });
        return fresh;
    }

    /**
     * Throws {@link LockSetTooSmallException} naming every record of {@code recordIds} that the current thread neither
     * holds the lock of nor created in the current transaction.
     */
    public static void checkLocked(Map<Part, ? extends Collection<Long>> recordIds) {
        final Map<Part, Set<Long>> missing = new EnumMap<>(Part.class);
        recordIds.forEach((part, ids) -> ids.stream()
                .filter(id -> !isWriteLockedByCurrentThread(part, id) && !isCreatedInCurrentTransaction(part, id))
                .forEach(id -> missing.computeIfAbsent(part, p -> new TreeSet<>()).add(id)));
        if (!missing.isEmpty()) {
            final Map<Part, Set<Long>> attempt = MISSING.get();
            if (attempt != null) {
                missing.forEach((part, ids) -> attempt.computeIfAbsent(part, p -> new TreeSet<>()).addAll(ids));
            }
            throw new LockSetTooSmallException(missing);
        }
    }

    public static void checkLocked(Part part, Collection<Long> recordIds) {
        checkLocked(Map.of(part, recordIds));
    }

    /**
     * Takes the write locks of the part records in (part, record id) order, runs action - which opens its own
     * transaction - and, when it throws LockSetTooSmallException, releases every lock and retries with the union.
     * The same when the action throws any other exception after {@link #checkLocked} found records missing in this
     * attempt - a caller wrapped the signal; when it ends normally after that, it fails with {@code 01.933.060}.
     */
    public static <T> T withLocks(Map<Part, ? extends Collection<Long>> recordIds, Supplier<T> action) {
        TxUtils.checkTxNotExists();
        final Map<Part, Set<Long>> outerAttempt = MISSING.get();
        try {
            Map<Part, Set<Long>> wanted = normalize(recordIds);
            for (int attempt = 1; ; attempt++) {
                final Map<Part, Set<Long>> missing = new EnumMap<>(Part.class);
                MISSING.set(missing);
                final List<Runnable> releases = acquire(wanted);
                final T result;
                try {
                    result = action.get();
                }
                catch (RuntimeException e) {
                    final Map<Part, Set<Long>> needed = e instanceof LockSetTooSmallException tooSmall ? union(missing, tooSmall.needed) : missing;
                    if (needed.isEmpty()) {
                        throw e;
                    }
                    final Map<Part, Set<Long>> grown = union(wanted, needed);
                    if (grown.equals(wanted)) {
                        throw new IllegalStateException("01.933.020 the records the transaction needs are locked already: " + needed, e);
                    }
                    if (attempt >= MAX_ATTEMPTS) {
                        throw new IllegalStateException("01.933.030 the lock set kept growing for " + attempt + " attempts, last needed: " + needed, e);
                    }
                    wanted = grown;
                    continue;
                }
                finally {
                    release(releases);
                }
                if (!missing.isEmpty()) {
                    throw new IllegalStateException("01.933.060 the action ended normally after a write found its lock set too small - " +
                            "the signal was swallowed, the transaction did not write " + missing);
                }
                return result;
            }
        }
        finally {
            if (outerAttempt == null) {
                MISSING.remove();
            }
            else {
                MISSING.set(outerAttempt);
            }
        }
    }

    public static void withLocksVoid(Map<Part, ? extends Collection<Long>> recordIds, Runnable action) {
        withLocks(recordIds, () -> {
            action.run();
            return null;
        });
    }

    /** Locks the records not held yet, in order; returns their releases, in the order they must run. */
    private static List<Runnable> acquire(Map<Part, Set<Long>> wanted) {
        final TreeSet<PartRecord> held = HELD.get();
        final List<PartRecord> toTake = lockOrder(wanted).stream().filter(r -> !held.contains(r)).toList();
        if (!held.isEmpty() && !toTake.isEmpty() && toTake.getFirst().compareTo(held.last()) < 0) {
            throw new IllegalStateException("01.933.040 a nested lock set would take " + toTake.getFirst()
                    + " after " + held.last() + " - against the lock order");
        }
        final Deque<Runnable> releases = new ArrayDeque<>();
        try {
            for (PartRecord r : toTake) {
                final ReentrantReadWriteLock.WriteLock lock = syncOf(r.part()).getWriteLock(r.id());
                lock.lock();
                held.add(r);
                releases.push(() -> {
                    held.remove(r);
                    lock.unlock();
                });
            }
        }
        catch (RuntimeException e) {
            release(List.copyOf(releases));
            throw e;
        }
        return List.copyOf(releases);
    }

    private static void release(List<Runnable> releases) {
        releases.forEach(Runnable::run);
    }
}
