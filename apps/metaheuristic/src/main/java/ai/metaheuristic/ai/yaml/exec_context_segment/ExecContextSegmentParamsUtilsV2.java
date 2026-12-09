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
 * 076 Phase 9: superseded - V2 upgrades to {@link ExecContextSegmentParamsV3} (the tries only) and {@link #nextUtil()} is
 * {@link ExecContextSegmentParamsUtilsV3}. It fails closed (decision 2.2.5): a V2 text whose {@code lines},
 * {@code states} or {@code variableStates} is not empty is refused ({@code 01.960.060}) - dropping them would lose data
 * silently; the one-time script moves them into the part records first.
 *
 * <p>Error code prefix: {@code 01.960.} (unique to this class).
 */
public class ExecContextSegmentParamsUtilsV2
        extends AbstractParamsJsonUtils<
        ExecContextSegmentParamsV2, ExecContextSegmentParamsV3, ExecContextSegmentParamsUtilsV3,
        Void, Void, Void> {

    @Override
    public int getVersion() {
        return 2;
    }

    @Override
    public ExecContextSegmentParamsV3 upgradeTo(ExecContextSegmentParamsV2 v2) {
        // 076 Phase 9 (decision 2.2.5): the lines, states and variable-state entries live in the part records now
        if (!v2.lines.isEmpty() || !v2.states.isEmpty() || !v2.variableStates.isEmpty()) {
            throw new ParamsProcessingException("01.960.060 ExecContextSegmentParamsV2 still holds " + v2.lines.size() + " line(s), "
                    + v2.states.size() + " state(s), " + v2.variableStates.size() + " variable-state entry(ies) - they belong in the "
                    + "segment's part records; run the split script (plan 076) before this code reads the record");
        }
        final ExecContextSegmentParamsV3 t = new ExecContextSegmentParamsV3();
        t.triesWasMade.putAll(v2.triesWasMade);
        return t;
    }

    @Override
    public Void downgradeTo(Void unused) {
        throw new DowngradeNotSupportedException();
    }

    @Override
    public @Nullable ExecContextSegmentParamsUtilsV3 nextUtil() {
        return (ExecContextSegmentParamsUtilsV3) ExecContextSegmentParamsUtils.BASE_UTILS.getForVersion(3);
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
