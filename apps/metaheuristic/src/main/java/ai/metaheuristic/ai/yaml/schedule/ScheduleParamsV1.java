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

import ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums;
import ai.metaheuristic.api.data.BaseParams;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Date: 12/22/2026
 */
@Data
public class ScheduleParamsV1 implements BaseParams {

    public final int version = 1;

    @Override
    public boolean checkIntegrity() {
        return true;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CadenceV1 {
        public ScheduleEnums.CadenceKind kind;
        public String timeZone;
        @Nullable public String cron;
        @Nullable public Integer everyMinutes;
        @Nullable public Long startOn;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InputValueV1 {
        @Nullable public String value;
        public ScheduleEnums.@Nullable FireValue fireValue;
    }

    public String sourceCodeUid;
    public ScheduleEnums.UidMatch uidMatch = ScheduleEnums.UidMatch.EXACT;
    public CadenceV1 cadence = new CadenceV1();
    public Map<String, InputValueV1> inputs = new LinkedHashMap<>();
    public int instances = 1;
    public ScheduleEnums.Missed missed = ScheduleEnums.Missed.FIRE_ONCE;
    public int missedGraceSeconds = 120;
    public int disableAfterFailures = 5;
    public int keepRuns = 0;
    @Nullable public Long endOn;
    @Nullable public String desc;
    public int failuresInRow;
    @Nullable public String disabledReason;
}
