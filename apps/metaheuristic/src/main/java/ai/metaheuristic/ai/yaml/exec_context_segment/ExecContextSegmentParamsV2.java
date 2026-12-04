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
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * V2 of {@link ExecContextSegmentParams} (072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN, Phase 2): V1 plus, on a Task entry,
 * {@code ref} - the entry's Task record belongs to another ExecContext (a reference) - and {@code anchor} - the name of
 * the anchor the entry carries.
 */
@Data
public class ExecContextSegmentParamsV2 implements BaseParams {

    public final int version = 2;

    @Override
    public boolean checkIntegrity() {
        return true;
    }

    @Data
    @NoArgsConstructor
    public static class LineV2 {
        public String ctx;
        @Nullable
        public Long forkTaskId;
        public List<VertexV2> tasks = new ArrayList<>();
        /** 041 Phase 11: counted in its derived join's record; see {@code ExecContextSegmentParams.Line#registered}. */
        public boolean registered;
    }

    @Data
    @NoArgsConstructor
    public static class VertexV2 {
        public Long taskId;
        @Nullable
        public String tag;
        /** 072: the Task record named by {@code taskId} is another ExecContext's; absent in JSON means false. */
        public boolean ref;
        /** 072: the anchor's name this entry carries; absent in JSON means none. */
        @Nullable
        public String anchor;
    }

    public final List<LineV2> lines = new ArrayList<>();

    public final Map<Long, EnumsApi.TaskExecState> states = new HashMap<>();

    public final Map<Long, Integer> triesWasMade = new HashMap<>();

    public final List<ExecContextApiData.VariableState> variableStates = new ArrayList<>();
}
