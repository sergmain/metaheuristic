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
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * <b>!!! BEFORE MAKING ANY EDITION IN THIS CLASS, READ <a href="https://github.com/sergmain/metaheuristic/wiki/multi-versioning-mechanic">...</a></b>
 * <br/>
 * The params of the variable-state record of one ExecContext segment (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, decision
 * 2.1.1): the variable-state entries of the segment's Tasks, as {@code ExecContextSegmentParams} V2 held them.
 */
@Data
@JsonPropertyOrder({"version"})
public class ExecContextSegmentVariableStateParams implements BaseParams {

    public final int version = 1;

    @Override
    public boolean checkIntegrity() {
        return true;
    }

    public final List<ExecContextApiData.VariableState> variableStates = new ArrayList<>();
}
