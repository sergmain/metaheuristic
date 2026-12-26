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

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;

/**
 * A Task was finished as ERROR_WITH_RECOVERY; after the commit its failure is analyzed at once,
 * see ExecContextTaskResettingTopLevelService.analyzeFailure().
 *
 * @author Sergio Lissner
 * Date: 12/25/2026
 */
@AllArgsConstructor
@EqualsAndHashCode(of={"taskId"})
public class TaskFailedWithRecoveryTxEvent {
    public final Long execContextId;
    public final Long taskId;

    public TaskFailedWithRecoveryEvent to() {
        return new TaskFailedWithRecoveryEvent(execContextId, taskId);
    }
}
