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

package ai.metaheuristic.ai.yaml.exec_context_segment;

import ai.metaheuristic.api.data.BaseParams;
import lombok.Data;

import java.util.HashMap;
import java.util.Map;

/**
 * V3 of {@link ExecContextSegmentParams} (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 9): the segment record keeps only
 * the tries of its Tasks. Its lines live in the graph record, its states and registered lines in the task-state record,
 * its variable-state entries in the variable-state record.
 */
@Data
public class ExecContextSegmentParamsV3 implements BaseParams {

    public final int version = 3;

    @Override
    public boolean checkIntegrity() {
        return true;
    }

    public final Map<Long, Integer> triesWasMade = new HashMap<>();
}
