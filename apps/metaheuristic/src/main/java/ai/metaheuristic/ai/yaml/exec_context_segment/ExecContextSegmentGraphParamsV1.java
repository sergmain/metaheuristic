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
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * V1 of {@link ExecContextSegmentGraphParams} (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 2): a segment's lines, field
 * names as {@code ExecContextSegmentParamsV2} (decision 2.2.4). A line entry taken from a V1 segment carries no
 * {@code ref} / {@code anchor} and reads as false / null; its {@code registered} is not read here.
 */
@Data
public class ExecContextSegmentGraphParamsV1 implements BaseParams {

    public final int version = 1;

    @Override
    public boolean checkIntegrity() {
        return true;
    }

    @Data
    @NoArgsConstructor
    public static class LineV1 {
        public String ctx;
        @Nullable
        public Long forkTaskId;
        public List<VertexV1> tasks = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    public static class VertexV1 {
        public Long taskId;
        @Nullable
        public String tag;
        /** absent in JSON means false */
        public boolean ref;
        /** absent in JSON means none */
        @Nullable
        public String anchor;
    }

    public final List<LineV1> lines = new ArrayList<>();
}
