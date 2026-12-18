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

package ai.metaheuristic.ai.dispatcher.event.events;

import ai.metaheuristic.commons.utils.threads.EventWithId;

/**
 * @author Sergio Lissner
 * Date: 5/16/2023
 * Time: 9:16 PM
 */
public class FindUnassignedTasksAndRegisterInQueueEvent implements EventWithId<Long> {

    // true - the scan registers only Tasks with an internal Function; an external Task isn't registered, it waits for
    // a Processor. Set by ExecContextTaskAssigningTopLevelService.handleEvaluateProviderEvent while no Processor has
    // sent a keep-alive since the Dispatcher's start
    public final boolean internalOnly;

    public FindUnassignedTasksAndRegisterInQueueEvent() {
        this(false);
    }

    public FindUnassignedTasksAndRegisterInQueueEvent(boolean internalOnly) {
        this.internalOnly = internalOnly;
    }

    @Override
    public Long getId() {
        return 1L;
    }

    // the allocator's queue is built with checkForDouble=true and drops a request equal to one already waiting. A scan
    // reads every STARTED ExecContext, so two waiting requests of the same kind do the same work; without equals()
    // each request stayed in the queue and a burst became a backlog drained one scan per second, with a new request
    // waiting behind it. An internal-only scan doesn't register an external Task, so the two kinds aren't equal
    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        return o instanceof FindUnassignedTasksAndRegisterInQueueEvent that && internalOnly == that.internalOnly;
    }

    @Override
    public int hashCode() {
        return Boolean.hashCode(internalOnly);
    }
}
