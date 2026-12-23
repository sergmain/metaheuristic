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

import ai.metaheuristic.commons.utils.threads.EventWithId;

/**
 * A CLAIMED run of a schedule waits for its launch. The id is the schedule's: runs of one schedule are launched one after
 * another, runs of different ones in parallel.
 *
 * <p>Date: 12/22/2026
 */
public record LaunchScheduleRunEvent(Long scheduleId, Long runId) implements EventWithId<Long> {
    @Override
    public Long getId() {
        return scheduleId;
    }
}
