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
}
