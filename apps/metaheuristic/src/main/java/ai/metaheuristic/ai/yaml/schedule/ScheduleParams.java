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
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * <b>!!! BEFORE MAKING ANY EDITION IN THIS CLASS, READ <a href="https://github.com/sergmain/metaheuristic/wiki/multi-versioning-mechanic">...</a></b>
 * <br/>
 *
 * <p>The definition of a schedule: what is launched, when, and what happens when a time was missed or a run failed. The
 * columns of MH_SCHEDULE carry only what is queried.
 *
 * <p>Date: 12/22/2026
 */
@Data
@JsonPropertyOrder({"version"})
public class ScheduleParams implements BaseParams {

    public final int version = 1;

    @Override
    public boolean checkIntegrity() {
        return true;
    }

    /** When the schedule fires. Every time is a whole minute. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Cadence {
        public ScheduleEnums.CadenceKind kind;
        /** IANA name of the time zone, e.g. America/Los_Angeles. */
        public String timeZone;
        /** CRON only: five fields - minute, hour, day of month, month, day of week. */
        @Nullable public String cron;
        /** INTERVAL and AFTER_END only. */
        @Nullable public Integer everyMinutes;
        /** Epoch millis: the time of a ONCE, the start of an INTERVAL, the earliest time of the other two. */
        @Nullable public Long startOn;
    }

    /** The value of one input Variable of the SourceCode; both fields null - an explicit null. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InputValue {
        @Nullable public String value;
        public ScheduleEnums.@Nullable FireValue fireValue;
    }

    public String sourceCodeUid;
    public ScheduleEnums.UidMatch uidMatch = ScheduleEnums.UidMatch.EXACT;

    public Cadence cadence = new Cadence();

    /** Name of an input Variable of the SourceCode - its value. */
    public Map<String, InputValue> inputs = new LinkedHashMap<>();

    /** The most active ExecContexts of the SourceCode a launch may lead to. */
    public int instances = 1;

    public ScheduleEnums.Missed missed = ScheduleEnums.Missed.FIRE_ONCE;
    public int missedGraceSeconds = 120;

    /** The schedule disables itself after so many failures in a row, 0 - never. */
    public int disableAfterFailures = 5;

    /** The newest finished runs which keep their ExecContexts, 0 - every run keeps it. */
    public int keepRuns = 0;

    /** Epoch millis. No occurrence later than that. */
    @Nullable public Long endOn;

    @Nullable public String desc;

    // written by MH

    public int failuresInRow;

    /** Why the schedule disabled itself; null when a person or an agent did it. */
    @Nullable public String disabledReason;
}
