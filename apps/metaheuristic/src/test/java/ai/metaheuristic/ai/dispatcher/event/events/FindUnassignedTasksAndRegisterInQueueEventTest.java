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

package ai.metaheuristic.ai.dispatcher.event.events;

import ai.metaheuristic.api.ConstsApi;
import ai.metaheuristic.commons.utils.threads.MultiTenantedQueue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

/**
 * Scan requests waiting in the allocator's queue of {@code ExecContextTaskAssigningTopLevelService}.
 *
 * <p>The queue is built with {@code checkForDouble=true}: a request equal to one already waiting isn't queued again.
 * Every scan reads all STARTED ExecContexts, so two waiting requests of the same kind do the same work. The queue
 * runs one scan per {@code postProcessingDelay} (1 second), so every request kept on top of an equal one delays a
 * later request by one more second - a burst of requests becomes a backlog drained one scan per second, and a scan
 * requested now runs only after the backlog.
 *
 * <p>The queue here is built with the production arguments and suspended: nothing is processed, the waiting
 * requests are read through the queue's own {@code size(id)}.
 *
 * <p>Date: 12/18/2026
 */
@Execution(CONCURRENT)
public class FindUnassignedTasksAndRegisterInQueueEventTest {

    private static final Long ALLOCATOR_QUEUE_ID = new FindUnassignedTasksAndRegisterInQueueEvent().getId();

    /** The allocator's queue as ExecContextTaskAssigningTopLevelService builds it, suspended. */
    private static MultiTenantedQueue<Long, FindUnassignedTasksAndRegisterInQueueEvent> suspendedAllocatorQueue() {
        final MultiTenantedQueue<Long, FindUnassignedTasksAndRegisterInQueueEvent> queue =
                new MultiTenantedQueue<>(2, ConstsApi.SECONDS_1, true, null, event -> {});
        queue.registerProcessSuspender(() -> true);
        return queue;
    }

    @Test
    public void test_repeatedFullScanRequests_waitOnce() {
        final MultiTenantedQueue<Long, FindUnassignedTasksAndRegisterInQueueEvent> queue = suspendedAllocatorQueue();

        for (int i = 0; i < 100; i++) {
            queue.putToQueue(new FindUnassignedTasksAndRegisterInQueueEvent());
        }

        assertEquals(1, queue.size(ALLOCATOR_QUEUE_ID),
                "100 full-scan requests put while none was processed - one full scan does the work of all of them");
    }

    @Test
    public void test_repeatedInternalOnlyScanRequests_waitOnce() {
        final MultiTenantedQueue<Long, FindUnassignedTasksAndRegisterInQueueEvent> queue = suspendedAllocatorQueue();

        for (int i = 0; i < 100; i++) {
            queue.putToQueue(new FindUnassignedTasksAndRegisterInQueueEvent(true));
        }

        assertEquals(1, queue.size(ALLOCATOR_QUEUE_ID),
                "100 internal-only scan requests put while none was processed - one internal-only scan does the work of all of them");
    }

    /**
     * Positive control: an internal-only scan doesn't register an external Task, so it can't stand in for a full
     * scan - both kinds keep waiting side by side.
     */
    @Test
    public void test_fullScanRequest_isNotSwallowedByAWaitingInternalOnlyRequest() {
        final MultiTenantedQueue<Long, FindUnassignedTasksAndRegisterInQueueEvent> queue = suspendedAllocatorQueue();

        queue.putToQueue(new FindUnassignedTasksAndRegisterInQueueEvent(true));
        queue.putToQueue(new FindUnassignedTasksAndRegisterInQueueEvent(true));
        queue.putToQueue(new FindUnassignedTasksAndRegisterInQueueEvent(false));
        queue.putToQueue(new FindUnassignedTasksAndRegisterInQueueEvent(false));

        assertEquals(2, queue.size(ALLOCATOR_QUEUE_ID),
                "two internal-only and two full-scan requests put while none was processed - one of each kind waits");
    }
}
