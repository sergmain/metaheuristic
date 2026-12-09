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

package ai.metaheuristic.commons.utils.threads;

import ai.metaheuristic.commons.S;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * @author Sergio Lissner
 * Date: 9/21/2023
 * Time: 2:11 PM
 */
@Slf4j
public class MultiTenantedQueue<T, P extends EventWithId<T>> {

    public final int softMaxCapacity;
    public final long postProcessingDelay;
    public final boolean checkForDouble;
    public final String namePrefix;
    public final Consumer<P> processFunc;

    public final LinkedHashMap<T, QueueWithThread<P>> queue;

    private final ReentrantReadWriteLock queueLock = new ReentrantReadWriteLock();
    private final ReentrantReadWriteLock.ReadLock queueReadLock = queueLock.readLock();
    private final ReentrantReadWriteLock.WriteLock queueWriteLock = queueLock.writeLock();

    @Nullable
    private Supplier<Boolean> processSuspenderFunc = null;

    protected boolean shutdown = false;

    // It doesn't matter which maxCapacity is,
    // because all tasks in MultiTenantedQueue are executed in one-threaded way
    // i.e. one active task per <T> type

    // if softMaxCapacity==-1 then max size is unbound
    // softMaxCapacity - is about a size of queue when all tasks processed and it's a time to shrink a queue
    //  because this implementation is based on virtual thread there isn't upper limit of number of tasks in queue
    // softMaxCapacity - is a soft limit for triggering removing in removeEldestEntry(), it isn't hard limit
    public MultiTenantedQueue(int softMaxCapacity, Duration postProcessingDelay, boolean checkForDouble, @Nullable String namePrefix, Consumer<P> processFunc) {
        this.softMaxCapacity = softMaxCapacity;
        this.checkForDouble = checkForDouble;
        this.namePrefix = S.b(namePrefix) ? "v-tread-" : namePrefix;
        this.processFunc = processFunc;

        if (softMaxCapacity == -1) {
            // Unbounded: never evict via removeEldestEntry. The previous implementation
            // returned canBeRemoved() unconditionally, which evicted a freshly-inserted
            // (empty, thread==null) entry created by computeIfAbsent right before .add(event)
            // could land on it, silently losing the very first event for any new id.
            queue = new LinkedHashMap<>() {
                protected boolean removeEldestEntry(Map.Entry<T, QueueWithThread<P>> entry) {
                    return false;
                }
            };
        }
        else {
            queue = new LinkedHashMap<>(softMaxCapacity) {
                protected boolean removeEldestEntry(Map.Entry<T, QueueWithThread<P>> entry) {
                    return this.size() > softMaxCapacity && entry.getValue().canBeRemoved();
                }
            };
        }
        this.postProcessingDelay = postProcessingDelay.toMillis();
    }

    public synchronized void shutdown() {
        if (shutdown) {
            return;
        }
        shutdown = true;
        Thread.startVirtualThread(this::clearQueue);
    }

    public boolean isShutdown() {
        return shutdown;
    }

    public void registerProcessSuspender(Supplier<Boolean> processSuspenderFunc) {
        this.processSuspenderFunc = processSuspenderFunc;
    }

    public void deRegisterProcessSuspender() {
        this.processSuspenderFunc = null;
    }

    public void putToQueue(final P event) {
        if (shutdown) {
            return;
        }
        putToQueueInternal(event);
        processPoolOfExecutors(event.getId());
    }

    public void clearQueue() {
        queueWriteLock.lock();
        try {
            for (Map.Entry<T, QueueWithThread<P>> entry : queue.entrySet()) {
                final QueueWithThread<P> twe = entry.getValue();
                if (twe.thread != null) {
                    try {
                        twe.thread.interrupt();
                    } catch (Throwable th) {
                        //
                    }
                }
                twe.clear();
            }
            queue.clear();
        } finally {
            queueWriteLock.unlock();
        }
    }

    // removes every event still waiting in the queue for which the predicate holds - an event already taken by its
    // thread isn't in the queue any more. An entry left by this call without events and without an active thread is
    // removed as well. Returns the removed events
    public List<P> removeEvents(Predicate<P> predicate) {
        queueWriteLock.lock();
        try {
            final List<P> removed = new ArrayList<>();
            queue.values().removeIf(twe -> {
                final List<P> removedFromEntry = twe.removeIf(predicate);
                removed.addAll(removedFromEntry);
                return !removedFromEntry.isEmpty() && twe.canBeRemoved();
            });
            return removed;
        } finally {
            queueWriteLock.unlock();
        }
    }

    public void processPoolOfExecutors(T id) {
        queueReadLock.lock();
        try {
            QueueWithThread<P> twe = queue.get(id);
            if (twe != null && twe.thread != null) {
                return;
            }
        } finally {
            queueReadLock.unlock();
        }

        queueWriteLock.lock();
        try {
            if (processSuspenderFunc!=null && processSuspenderFunc.get()) {
                return;
            }
            QueueWithThread<P> twe = queue.get(id);
            // there is nothing for processing or processing is active rn
            if (twe == null || twe.isEmpty() || twe.thread != null) {
                return;
            }

            twe.thread = Thread.ofVirtual().name(namePrefix + ThreadUtils.nextThreadNum()).start(() -> {
                try {
                    process(id, processFunc);
                }
                catch(Throwable th) {
                    log.error("Error", th);
                }
                finally {
                    twe.thread = null;
                }
            });
        } finally {
            queueWriteLock.unlock();
        }
    }

    @SneakyThrows
    private void process(T id, Consumer<P> taskProcessor) {
        P e;
        while ((e = pullFromQueue(id)) != null) {
            taskProcessor.accept(e);
            if (postProcessingDelay>0) {
                try {
                    Thread.sleep(postProcessingDelay);
                } catch (InterruptedException ex) {
                    break;
                }
            }
        }
    }

    public void putToQueueInternal(final P event) {
        queueWriteLock.lock();
        try {
            queue.computeIfAbsent(event.getId(), (o) -> new QueueWithThread<>(this.checkForDouble)).add(event);
            int i=0;
        } finally {
            queueWriteLock.unlock();
        }
    }

    @Nullable
    private P pullFromQueue(T id) {
        queueReadLock.lock();
        try {
            final QueueWithThread<P> twe = queue.get(id);
            if (twe == null) {
                return null;
            }
            return twe.pollFirst();
        } finally {
            queueReadLock.unlock();
        }
    }

    public boolean isNotEmpty(T id) {
        return size(id)!=0;
    }

    public int size(T id) {
        queueReadLock.lock();
        try {
            final QueueWithThread<P> twe = queue.get(id);
            if (twe == null) {
                return 0;
            }
            return twe.size();
        } finally {
            queueReadLock.unlock();
        }
    }


}
