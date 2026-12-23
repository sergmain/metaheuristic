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

package ai.metaheuristic.ai.yaml.schedule;

import ai.metaheuristic.commons.exceptions.DowngradeNotSupportedException;
import ai.metaheuristic.commons.exceptions.ParamsProcessingException;
import ai.metaheuristic.commons.json.versioning_json.AbstractParamsJsonUtils;
import ai.metaheuristic.commons.json.versioning_json.BaseJsonUtils;
import org.jspecify.annotations.NonNull;
import tools.jackson.core.JacksonException;

/**
 * V1 of the ScheduleParams JSON chain, and currently its head: it upgrades V1 straight to the version-less
 * {@link ScheduleParams}, so {@link #nextUtil()} ends the chain.
 *
 * <p>Error code prefix: {@code 01.880.} (unique to this class).
 *
 * <p>Date: 12/22/2026
 */
public class ScheduleParamsUtilsV1
        extends AbstractParamsJsonUtils<
        ScheduleParamsV1, ScheduleParams, Void,
        Void, Void, Void> {

    @Override
    public int getVersion() {
        return 1;
    }

    @NonNull
    @Override
    public ScheduleParams upgradeTo(@NonNull ScheduleParamsV1 v1) {
        ScheduleParams t = new ScheduleParams();
        t.sourceCodeUid = v1.sourceCodeUid;
        t.uidMatch = v1.uidMatch;
        t.cadence = new ScheduleParams.Cadence(
                v1.cadence.kind, v1.cadence.timeZone, v1.cadence.cron, v1.cadence.everyMinutes, v1.cadence.startOn);
        v1.inputs.forEach((name, o) -> t.inputs.put(name, new ScheduleParams.InputValue(o.value, o.fireValue)));
        t.instances = v1.instances;
        t.missed = v1.missed;
        t.missedGraceSeconds = v1.missedGraceSeconds;
        t.disableAfterFailures = v1.disableAfterFailures;
        t.keepRuns = v1.keepRuns;
        t.endOn = v1.endOn;
        t.desc = v1.desc;
        t.failuresInRow = v1.failuresInRow;
        t.disabledReason = v1.disabledReason;
        return t;
    }

    @Override
    public Void downgradeTo(@NonNull Void unused) {
        throw new DowngradeNotSupportedException();
    }

    @Override
    public Void nextUtil() {
        return null;
    }

    @Override
    public Void prevUtil() {
        return null;
    }

    @NonNull
    @Override
    public String toString(@NonNull ScheduleParamsV1 json) {
        try {
            return BaseJsonUtils.getMapper().writeValueAsString(json);
        }
        catch (JacksonException e) {
            throw new ParamsProcessingException("01.880.040 Error writing ScheduleParamsV1: " + e.getMessage(), e);
        }
    }

    @NonNull
    @Override
    public ScheduleParamsV1 to(@NonNull String s) {
        try {
            return BaseJsonUtils.getMapper().readValue(s, ScheduleParamsV1.class);
        }
        catch (JacksonException e) {
            throw new ParamsProcessingException("01.880.020 Error reading ScheduleParamsV1: " + e.getMessage(), e);
        }
    }
}
