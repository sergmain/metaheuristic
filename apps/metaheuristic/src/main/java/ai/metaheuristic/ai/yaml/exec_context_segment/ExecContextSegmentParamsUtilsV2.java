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
 * V2 of the ExecContextSegmentParams JSON chain, and currently its head (072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN,
 * Phase 2): it upgrades V2 to the version-less {@link ExecContextSegmentParams}, so {@link #nextUtil()} ends the chain.
 *
 * <p>Error code prefix: {@code 01.960.} (unique to this class).
 */
public class ExecContextSegmentParamsUtilsV2
        extends AbstractParamsJsonUtils<
        ExecContextSegmentParamsV2, ExecContextSegmentParams, Void,
        Void, Void, Void> {

    @Override
    public int getVersion() {
        return 2;
    }

    @Override
    public ExecContextSegmentParams upgradeTo(ExecContextSegmentParamsV2 v2) {
        ExecContextSegmentParams t = new ExecContextSegmentParams();
        for (ExecContextSegmentParamsV2.LineV2 lineV2 : v2.lines) {
            ExecContextSegmentParams.Line line = new ExecContextSegmentParams.Line(lineV2.ctx, lineV2.forkTaskId);
            line.registered = lineV2.registered;
            for (ExecContextSegmentParamsV2.VertexV2 vertexV2 : lineV2.tasks) {
                line.tasks.add(new ExecContextSegmentParams.Vertex(vertexV2.taskId, vertexV2.tag, vertexV2.ref, vertexV2.anchor));
            }
            t.lines.add(line);
        }
        t.states.putAll(v2.states);
        t.triesWasMade.putAll(v2.triesWasMade);
        t.variableStates.addAll(v2.variableStates);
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
    public String toString(ExecContextSegmentParamsV2 json) {
        try {
            return BaseJsonUtils.getMapper().writeValueAsString(json);
        }
        catch (JacksonException e) {
            throw new ParamsProcessingException("01.960.040 Error writing ExecContextSegmentParamsV2: " + e.getMessage(), e);
        }
    }

    @Override
    public ExecContextSegmentParamsV2 to(String s) {
        try {
            return BaseJsonUtils.getMapper().readValue(s, ExecContextSegmentParamsV2.class);
        }
        catch (JacksonException e) {
            throw new ParamsProcessingException("01.960.020 Error reading ExecContextSegmentParamsV2: " + e.getMessage(), e);
        }
    }
}
