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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 7 of 076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN: {@link SegmentLocks} - the one lock order, the retry with the union, and
 * no deadlock under random overlapping lock sets. Each test uses record ids of its own, so the tests run concurrently.
 */
@Execution(ExecutionMode.CONCURRENT)
public class SegmentLocksTest {

    private static Map<Part, List<Long>> set(Object... partsAndIds) {
        final Map<Part, List<Long>> m = new EnumMap<>(Part.class);
        Part part = null;
        for (Object o : partsAndIds) {
            if (o instanceof Part p) {
                part = p;
            }
            else {
                m.computeIfAbsent(Objects.requireNonNull(part), k -> new ArrayList<>()).add(((Number) o).longValue());
            }
        }
        return m;
    }

    private static Set<SegmentLocks.PartRecord> heldOf(Map<Part, List<Long>> records) {
        return SegmentLocks.lockOrder(records).stream()
                .filter(r -> SegmentLocks.isWriteLockedByCurrentThread(r.part(), r.id()))
                .collect(Collectors.toSet());
    }

    @Test
    public void test_lockOrder_byPartThenId_whateverTheRequestOrder() {
        final Map<Part, List<Long>> request = new LinkedHashMap<>();
        request.put(VARIABLE_STATE, List.of(3L, 1L));
        request.put(TASK_STATE, List.of(5L, 5L));
        request.put(GRAPH, List.of(9L, 2L));
        assertEquals(List.of(new SegmentLocks.PartRecord(GRAPH, 2L), new SegmentLocks.PartRecord(GRAPH, 9L),
                        new SegmentLocks.PartRecord(TASK_STATE, 5L),
                        new SegmentLocks.PartRecord(VARIABLE_STATE, 1L), new SegmentLocks.PartRecord(VARIABLE_STATE, 3L)),
                SegmentLocks.lockOrder(request));
    }

    @Test
    public void test_withLocks_holdsEveryRecordDuringTheAction_andNoneAfter() {
        final Map<Part, List<Long>> records = set(TASK_STATE, 1003, 1001, GRAPH, 1002, VARIABLE_STATE, 1001);
        final String result = SegmentLocks.withLocks(records, () -> {
            assertEquals(Set.copyOf(SegmentLocks.lockOrder(records)), heldOf(records), "every requested record is held");
            return "done";
        });
        assertEquals("done", result);
        assertEquals(Set.of(), heldOf(records), "no record is held after withLocks returns");
    }

    @Test
    public void test_lockSetTooSmall_retriesOnceWithTheUnion() {
        final Map<Part, List<Long>> asked = set(GRAPH, 2001, TASK_STATE, 2002);
        final Map<Part, List<Long>> union = set(GRAPH, 2001, TASK_STATE, 2002, VARIABLE_STATE, 2003, 2004);
        final AtomicInteger attempts = new AtomicInteger();
        final Integer result = SegmentLocks.withLocks(asked, () -> {
            if (attempts.incrementAndGet() == 1) {
                assertEquals(Set.copyOf(SegmentLocks.lockOrder(asked)), heldOf(union), "the first attempt holds what was asked");
                throw new SegmentLocks.LockSetTooSmallException(set(VARIABLE_STATE, 2004, 2003));
            }
            assertEquals(Set.copyOf(SegmentLocks.lockOrder(union)), heldOf(union), "the retry holds the union");
            return attempts.get();
        });
        assertEquals(2, result, "one retry");
        assertEquals(Set.of(), heldOf(union), "no record is held after withLocks returns");
    }

    @Test
    public void test_lockSetTooSmall_namingOnlyHeldRecords_isAnError() {
        final Map<Part, List<Long>> asked = set(TASK_STATE, 2501, 2502);
        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> SegmentLocks.withLocks(asked, () -> {
            throw new SegmentLocks.LockSetTooSmallException(set(TASK_STATE, 2502));
        }));
        assertTrue(e.getMessage().startsWith("01.933.020"), e.getMessage());
        assertEquals(Set.of(), heldOf(asked));
    }

    @Test
    public void test_actionsOwnException_isNotRetried_andReachesTheCaller() {
        final Map<Part, List<Long>> asked = set(GRAPH, 2601, VARIABLE_STATE, 2602);
        final AtomicInteger attempts = new AtomicInteger();
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> SegmentLocks.withLocks(asked, () -> {
            attempts.incrementAndGet();
            throw new IllegalArgumentException("the action's own failure");
        }));
        assertEquals("the action's own failure", e.getMessage());
        assertEquals(1, attempts.get(), "an exception of the action itself is not retried");
        assertEquals(Set.of(), heldOf(asked));
    }

    @Test
    public void test_checkLocked_namesEveryRecordNotHeld() {
        // the action swallows the signal of checkLocked, so withLocks fails after it (01.933.060)
        final IllegalStateException swallowed = assertThrows(IllegalStateException.class, () -> SegmentLocks.withLocksVoid(set(GRAPH, 3001), () -> {
            SegmentLocks.checkLocked(set(GRAPH, 3001));
            final SegmentLocks.LockSetTooSmallException e = assertThrows(SegmentLocks.LockSetTooSmallException.class,
                    () -> SegmentLocks.checkLocked(set(GRAPH, 3001, 3002, TASK_STATE, 3003)));
            assertEquals(Map.of(GRAPH, Set.of(3002L), TASK_STATE, Set.of(3003L)), e.needed);
        }));
        assertTrue(swallowed.getMessage().startsWith("01.933.060"), swallowed.getMessage());
        assertEquals(Set.of(), heldOf(set(GRAPH, 3001, 3002, TASK_STATE, 3003)));
    }

    @Test
    public void test_lockSetTooSmall_wrappedByTheAction_stillRetriesWithTheUnion() {
        final Map<Part, List<Long>> asked = set(TASK_STATE, 3501);
        final Map<Part, List<Long>> union = set(TASK_STATE, 3501, 3502, VARIABLE_STATE, 3503);
        final AtomicInteger attempts = new AtomicInteger();
        final Integer result = SegmentLocks.withLocks(asked, () -> {
            if (attempts.incrementAndGet() == 1) {
                try {
                    SegmentLocks.checkLocked(set(TASK_STATE, 3501, 3502, VARIABLE_STATE, 3503));
                }
                catch (SegmentLocks.LockSetTooSmallException e) {
                    // a catch-all of the action turns the signal into an exception of its own, without a cause
                    throw new IllegalStateException("a general processing error: " + e.getMessage());
                }
                fail("checkLocked must throw");
            }
            assertEquals(Set.copyOf(SegmentLocks.lockOrder(union)), heldOf(union), "the retry holds the union");
            SegmentLocks.checkLocked(union);
            return attempts.get();
        });
        assertEquals(2, result, "one retry");
        assertEquals(Set.of(), heldOf(union), "no record is held after withLocks returns");
    }

    @Test
    public void test_nestedLockSet_afterTheHeldOnes_isTaken_againstTheOrder_isRefused() {
        SegmentLocks.withLocksVoid(set(GRAPH, 4001), () -> {
            SegmentLocks.withLocksVoid(set(GRAPH, 4001, TASK_STATE, 4005), () ->
                    assertEquals(2, heldOf(set(GRAPH, 4001, TASK_STATE, 4005)).size(), "the nested set adds a later record"));
            assertTrue(SegmentLocks.isWriteLockedByCurrentThread(GRAPH, 4001L), "the outer record is still held");
            assertFalse(SegmentLocks.isWriteLockedByCurrentThread(TASK_STATE, 4005L), "the nested record is released");
        });
        SegmentLocks.withLocksVoid(set(TASK_STATE, 4005), () -> {
            final IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> SegmentLocks.withLocksVoid(set(GRAPH, 4001), () -> fail("must not run")));
            assertTrue(e.getMessage().startsWith("01.933.040"), e.getMessage());
        });
        assertEquals(Set.of(), heldOf(set(GRAPH, 4001, TASK_STATE, 4005)));
    }

    @Test
    public void test_sixteenThreads_randomOverlappingSetsOfTwentyRecords_finishWithoutDeadlock() throws Exception {
        final long base = 10_000;
        final List<SegmentLocks.PartRecord> pool = new ArrayList<>();
        for (Part part : Part.values()) {
            LongStream.range(base, base + 20).forEach(id -> pool.add(new SegmentLocks.PartRecord(part, id)));
        }
        final Map<SegmentLocks.PartRecord, AtomicInteger> inside = new ConcurrentHashMap<>();
        pool.forEach(r -> inside.put(r, new AtomicInteger()));
        final AtomicInteger actions = new AtomicInteger();
        final AtomicInteger retries = new AtomicInteger();

        final ExecutorService executor = Executors.newFixedThreadPool(16);
        try {
            final List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < 16; t++) {
                final long seed = 7919L * (t + 1);
                futures.add(executor.submit(() -> {
                    final Random random = new Random(seed);
                    for (int i = 0; i < 40; i++) {
                        final List<SegmentLocks.PartRecord> shuffled = new ArrayList<>(pool);
                        Collections.shuffle(shuffled, random);
                        final Map<Part, List<Long>> asked = new EnumMap<>(Part.class);
                        shuffled.subList(0, 20).forEach(r -> asked.computeIfAbsent(r.part(), k -> new ArrayList<>()).add(r.id()));
                        final SegmentLocks.PartRecord extra = shuffled.get(20 + random.nextInt(shuffled.size() - 20));
                        final boolean grow = random.nextBoolean();
                        final AtomicInteger attempt = new AtomicInteger();
                        SegmentLocks.withLocksVoid(asked, () -> {
                            if (grow && attempt.incrementAndGet() == 1) {
                                retries.incrementAndGet();
                                throw new SegmentLocks.LockSetTooSmallException(Map.of(extra.part(), List.of(extra.id())));
                            }
                            final List<SegmentLocks.PartRecord> mine = SegmentLocks.lockOrder(asked);
                            mine.forEach(r -> assertEquals(1, inside.get(r).incrementAndGet(), "two threads inside the lock of " + r));
                            Thread.onSpinWait();
                            mine.forEach(r -> inside.get(r).decrementAndGet());
                            actions.incrementAndGet();
                        });
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get(60, TimeUnit.SECONDS);
            }
        }
        finally {
            executor.shutdownNow();
        }
        assertEquals(16 * 40, actions.get(), "every action completed");
        assertTrue(retries.get() > 0, "FIXTURE: some actions grew their lock set");
        inside.forEach((r, n) -> assertEquals(0, n.get(), "nobody left inside " + r));
    }
}
