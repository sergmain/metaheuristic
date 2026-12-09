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

import ai.metaheuristic.commons.exceptions.DowngradeNotSupportedException;
import ai.metaheuristic.commons.exceptions.ParamsProcessingException;
import ai.metaheuristic.commons.json.versioning_json.AbstractParamsJsonUtils;
import ai.metaheuristic.commons.json.versioning_json.BaseJsonUtils;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;

/**
 * V1 of the ExecContextSegmentGraphParams JSON chain, and currently its head (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN,
 * Phase 2): it upgrades V1 to the version-less {@link ExecContextSegmentGraphParams}, so {@link #nextUtil()} ends the
 * chain.
 *
 * <p>Error code prefix: {@code 01.925.} (unique to this class).
 */
public class ExecContextSegmentGraphParamsUtilsV1
        extends AbstractParamsJsonUtils<
        ExecContextSegmentGraphParamsV1, ExecContextSegmentGraphParams, Void,
        Void, Void, Void> {

    @Override
    public int getVersion() {
        return 1;
    }

    @Override
    public ExecContextSegmentGraphParams upgradeTo(ExecContextSegmentGraphParamsV1 v1) {
        ExecContextSegmentGraphParams t = new ExecContextSegmentGraphParams();
        for (ExecContextSegmentGraphParamsV1.LineV1 lineV1 : v1.lines) {
            ExecContextSegmentGraphParams.Line line = new ExecContextSegmentGraphParams.Line(lineV1.ctx, lineV1.forkTaskId);
            for (ExecContextSegmentGraphParamsV1.VertexV1 vertexV1 : lineV1.tasks) {
                line.tasks.add(new ExecContextSegmentGraphParams.Vertex(vertexV1.taskId, vertexV1.tag, vertexV1.ref, vertexV1.anchor));
            }
            t.lines.add(line);
        }
        return t;
    }

    @Override
    public Void downgradeTo(Void unused) {
        throw new DowngradeNotSupportedException();
    }

    @Override
    public @Nullable Void nextUtil() {
        return null;
    }

    @Override
    public @Nullable Void prevUtil() {
        return null;
    }

    @Override
    public String toString(ExecContextSegmentGraphParamsV1 json) {
        try {
            return BaseJsonUtils.getMapper().writeValueAsString(json);
        }
        catch (JacksonException e) {
            throw new ParamsProcessingException("01.925.040 Error writing ExecContextSegmentGraphParamsV1: " + e.getMessage(), e);
        }
    }

    @Override
    public ExecContextSegmentGraphParamsV1 to(String s) {
        try {
            return BaseJsonUtils.getMapper().readValue(s, ExecContextSegmentGraphParamsV1.class);
        }
        catch (JacksonException e) {
            throw new ParamsProcessingException("01.925.020 Error reading ExecContextSegmentGraphParamsV1: " + e.getMessage(), e);
        }
    }
}
