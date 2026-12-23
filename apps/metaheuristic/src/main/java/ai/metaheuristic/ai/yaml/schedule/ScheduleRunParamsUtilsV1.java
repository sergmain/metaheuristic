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
 * V1 of the ScheduleRunParams JSON chain, and currently its head: it upgrades V1 straight to the version-less
 * {@link ScheduleRunParams}, so {@link #nextUtil()} ends the chain.
 *
 * <p>Error code prefix: {@code 01.881.} (unique to this class).
 *
 * <p>Date: 12/22/2026
 */
public class ScheduleRunParamsUtilsV1
        extends AbstractParamsJsonUtils<
        ScheduleRunParamsV1, ScheduleRunParams, Void,
        Void, Void, Void> {

    @Override
    public int getVersion() {
        return 1;
    }

    @NonNull
    @Override
    public ScheduleRunParams upgradeTo(@NonNull ScheduleRunParamsV1 v1) {
        ScheduleRunParams t = new ScheduleRunParams();
        t.attempts = v1.attempts;
        t.errors.addAll(v1.errors);
        t.count = v1.count;
        t.lastScheduledOn = v1.lastScheduledOn;
        t.sourceCodeId = v1.sourceCodeId;
        t.sourceCodeUid = v1.sourceCodeUid;
        t.firedOn = v1.firedOn;
        t.errorTasks = v1.errorTasks;
        t.activeExecContextIds.addAll(v1.activeExecContextIds);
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
    public String toString(@NonNull ScheduleRunParamsV1 json) {
        try {
            return BaseJsonUtils.getMapper().writeValueAsString(json);
        }
        catch (JacksonException e) {
            throw new ParamsProcessingException("01.881.040 Error writing ScheduleRunParamsV1: " + e.getMessage(), e);
        }
    }

    @NonNull
    @Override
    public ScheduleRunParamsV1 to(@NonNull String s) {
        try {
            return BaseJsonUtils.getMapper().readValue(s, ScheduleRunParamsV1.class);
        }
        catch (JacksonException e) {
            throw new ParamsProcessingException("01.881.020 Error reading ScheduleRunParamsV1: " + e.getMessage(), e);
        }
    }
}
