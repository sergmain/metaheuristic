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
 * V3 of the ExecContextSegmentParams JSON chain, and currently its head (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 9):
 * it upgrades V3 to the version-less {@link ExecContextSegmentParams}, so {@link #nextUtil()} ends the chain.
 *
 * <p>Error code prefix: {@code 01.928.} (unique to this class).
 */
public class ExecContextSegmentParamsUtilsV3
        extends AbstractParamsJsonUtils<
        ExecContextSegmentParamsV3, ExecContextSegmentParams, Void,
        Void, Void, Void> {

    @Override
    public int getVersion() {
        return 3;
    }

    @Override
    public ExecContextSegmentParams upgradeTo(ExecContextSegmentParamsV3 v3) {
        final ExecContextSegmentParams t = new ExecContextSegmentParams();
        t.triesWasMade.putAll(v3.triesWasMade);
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
    public String toString(ExecContextSegmentParamsV3 json) {
        try {
            return BaseJsonUtils.getMapper().writeValueAsString(json);
        }
        catch (JacksonException e) {
            throw new ParamsProcessingException("01.928.040 Error writing ExecContextSegmentParamsV3: " + e.getMessage(), e);
        }
    }

    @Override
    public ExecContextSegmentParamsV3 to(String s) {
        try {
            return BaseJsonUtils.getMapper().readValue(s, ExecContextSegmentParamsV3.class);
        }
        catch (JacksonException e) {
            throw new ParamsProcessingException("01.928.020 Error reading ExecContextSegmentParamsV3: " + e.getMessage(), e);
        }
    }
}
