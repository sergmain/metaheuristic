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

package ai.metaheuristic.commons.utils.threads;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link MultiTenantedQueue#removeEvents}: the events still waiting in the queue are removed by a predicate, an entry
 * left without events and without an active thread goes with them.
 *
 * @author Serge
 * Date: 12/9/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class MultiTenantedQueueRemoveEventsTest {

    public record Event(Long id, String group) implements EventWithId<Long> {
        @Override
        public Long getId() {
            return id;
        }
    }

    private static MultiTenantedQueue<Long, Event> queue(Consumer<Event> processFunc) {
        return new MultiTenantedQueue<>(100, Duration.ZERO, true, null, processFunc);
    }

    @Test
    public void test_removesOnlyMatchingEvents_andReturnsThem() {
        final MultiTenantedQueue<Long, Event> q = queue(e -> { });
        try {
            final Event e1 = new Event(1L, "drop");
            final Event e2 = new Event(2L, "drop");
            final Event e3 = new Event(3L, "keep");
            final Event e4 = new Event(2L, "keep");
            q.putToQueueInternal(e1);
            q.putToQueueInternal(e2);
            q.putToQueueInternal(e3);
            q.putToQueueInternal(e4);

            final List<Event> removed = q.removeEvents(e -> "drop".equals(e.group()));

            assertEquals(List.of(e1, e2), removed);
            assertEquals(0, q.size(1L));
            assertEquals(1, q.size(2L));
            assertEquals(e4, q.queue.get(2L).get(0));
            assertEquals(1, q.size(3L));
        }
        finally {
            q.clearQueue();
        }
    }

    @Test
    public void test_entryLeftWithoutEventsAndThread_isRemoved() {
        final MultiTenantedQueue<Long, Event> q = queue(e -> { });
        try {
            q.putToQueueInternal(new Event(1L, "drop"));
            q.putToQueueInternal(new Event(3L, "keep"));

            q.removeEvents(e -> "drop".equals(e.group()));

            assertFalse(q.queue.containsKey(1L), "an entry left empty and without a thread must be removed");
            assertTrue(q.queue.containsKey(3L));
        }
        finally {
            q.clearQueue();
        }
    }

    @Test
    public void test_nothingMatches_nothingRemoved() {
        final MultiTenantedQueue<Long, Event> q = queue(e -> { });
        try {
            final Event e1 = new Event(1L, "keep");
            q.putToQueueInternal(e1);

            final List<Event> removed = q.removeEvents(e -> false);

            assertEquals(List.of(), removed);
            assertEquals(1, q.size(1L));
            assertEquals(e1, q.queue.get(1L).get(0));
        }
        finally {
            q.clearQueue();
        }
    }

    @Test
    public void test_emptyQueue_nothingRemoved() {
        final MultiTenantedQueue<Long, Event> q = queue(e -> { });
        try {
            assertEquals(List.of(), q.removeEvents(e -> true));
            assertTrue(q.queue.isEmpty());
        }
        finally {
            q.clearQueue();
        }
    }

    @Test
    public void test_entryWithActiveThread_isKept_itsWaitingEventIsRemoved() throws InterruptedException {
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final MultiTenantedQueue<Long, Event> q = queue(e -> {
            started.countDown();
            try {
                release.await();
            }
            catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            final Event running = new Event(1L, "keep");
            final Event waiting = new Event(1L, "drop");
            q.putToQueue(running);
            assertTrue(started.await(10, TimeUnit.SECONDS), "the thread of id 1 must have taken the first event");
            q.putToQueueInternal(waiting);
            assertEquals(1, q.size(1L));

            final List<Event> removed = q.removeEvents(e -> "drop".equals(e.group()));

            assertEquals(List.of(waiting), removed);
            assertEquals(0, q.size(1L));
            assertTrue(q.queue.containsKey(1L), "the entry of an active thread must stay");
        }
        finally {
            release.countDown();
            q.clearQueue();
        }
    }
}
