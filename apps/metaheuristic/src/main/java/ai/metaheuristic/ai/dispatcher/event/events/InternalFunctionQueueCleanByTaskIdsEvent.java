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

import java.util.Set;

/**
 * Tasks of an ExecContext were reset (set back to INIT / PRE_INIT): a hand-out of one of them - its event waiting in
 * the internal-function queue, its registration in TaskQueue - is stale and is taken back.
 * Lands at {@code TaskWithInternalContextEventService.handleInternalFunctionQueueCleanByTaskIdsEvent}.
 *
 * <p>Date: 12/18/2026
 */
public record InternalFunctionQueueCleanByTaskIdsEvent(Long execContextId, Set<Long> taskIds) {
}
