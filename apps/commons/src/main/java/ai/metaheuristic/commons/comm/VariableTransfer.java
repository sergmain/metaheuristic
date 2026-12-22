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

package ai.metaheuristic.commons.comm;

import org.jspecify.annotations.Nullable;

import java.nio.file.Path;

/**
 * Transfer of Variable data between a Processor and a Dispatcher.
 * Variable data never travels as byte[] - only as a file.
 */
public interface VariableTransfer {

    /**
     * The whole data is written to target.
     * NO_CONTENT - the Variable is null, target isn't created.
     */
    CommResult<Void> download(String dispatcherUrl, String dataType, @Nullable Long taskId, String dataId, Path target);

    CommResult<UploadOutcome> upload(String dispatcherUrl, long taskId, long variableId, Path file);

    CommResult<UploadOutcome> uploadNull(String dispatcherUrl, long taskId, long variableId);

    /**
     * @return "true" / "false" / "null" - as SouthbridgeController.variableStatus answers
     */
    CommResult<String> variableStatus(String dispatcherUrl, long variableId);
}
