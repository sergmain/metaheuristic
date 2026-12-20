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

import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.BaseParams;
import lombok.Data;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * V1 of {@link ExecContextSegmentTaskStateParams} (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 2): {@code states} as
 * {@code ExecContextSegmentParamsV2} names it (decision 2.2.4), plus {@code registeredLines} (decision 2.3.3).
 */
@Data
public class ExecContextSegmentTaskStateParamsV1 implements BaseParams {

    public final int version = 1;

    @Override
    public boolean checkIntegrity() {
        return true;
    }

    public final Map<Long, EnumsApi.TaskExecState> states = new HashMap<>();

    public final Set<String> registeredLines = new LinkedHashSet<>();

    // plan 078 Phase 0: optional, absent from records written before it - no new version is needed
    public final Set<Long> skippedByCondition = new LinkedHashSet<>();
}
