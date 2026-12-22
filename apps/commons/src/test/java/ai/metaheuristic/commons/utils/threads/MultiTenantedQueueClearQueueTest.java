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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link MultiTenantedQueue#clearQueue}: the events still waiting in the queue are dropped, and the thread busy with an
 * event is left to finish that event - it isn't interrupted.
 *
 * @author Serge
 * Date: 12/18/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class MultiTenantedQueueClearQueueTest {

    public record Event(Long id, String name) implements EventWithId<Long> {
        @Override
        public Long getId() {
            return id;
        }
    }

    private static MultiTenantedQueue<Long, Event> queue(Consumer<Event> processFunc) {
        return new MultiTenantedQueue<>(100, Duration.ZERO, true, null, processFunc);
    }

    @Test
    public void test_threadBusyWithEvent_isNotInterrupted() throws InterruptedException {
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicBoolean interrupted = new AtomicBoolean(false);
        final MultiTenantedQueue<Long, Event> q = queue(e -> {
            started.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            }
            catch (InterruptedException ex) {
                interrupted.set(true);
            }
            finally {
                if (Thread.currentThread().isInterrupted()) {
                    interrupted.set(true);
                }
                finished.countDown();
            }
        });
        q.putToQueue(new Event(1L, "running"));
        assertTrue(started.await(10, TimeUnit.SECONDS), "the thread of id 1 must have taken the event");

        q.clearQueue();
        release.countDown();

        assertTrue(finished.await(10, TimeUnit.SECONDS), "the event must have been processed to its end");
        assertFalse(interrupted.get(), "clearQueue must not interrupt the thread busy with an event");
    }

    @Test
    public void test_waitingEvent_isDropped_threadEndsAfterItsEvent() throws InterruptedException {
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicReference<Thread> worker = new AtomicReference<>();
        final List<String> processed = new CopyOnWriteArrayList<>();
        final MultiTenantedQueue<Long, Event> q = queue(e -> {
            processed.add(e.name());
            if ("running".equals(e.name())) {
                worker.set(Thread.currentThread());
                started.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                }
                catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        q.putToQueue(new Event(1L, "running"));
        assertTrue(started.await(10, TimeUnit.SECONDS), "the thread of id 1 must have taken the first event");
        q.putToQueueInternal(new Event(1L, "waiting"));
        assertEquals(1, q.size(1L));

        q.clearQueue();
        release.countDown();

        final Thread t = worker.get();
        assertNotNull(t);
        assertTrue(t.join(Duration.ofSeconds(10)), "the thread must end after its current event");
        assertEquals(List.of("running"), processed);
        assertTrue(q.queue.isEmpty());
    }
}
