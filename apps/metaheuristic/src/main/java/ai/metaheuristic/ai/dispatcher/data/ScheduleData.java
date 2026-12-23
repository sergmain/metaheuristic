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

package ai.metaheuristic.ai.dispatcher.data;

import ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import ai.metaheuristic.api.data.BaseDataClass;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Slice;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Requests and answers of the scheduler. Times come in as date and time of the schedule's zone and go out as epoch millis,
 * so the way a local time becomes an instant is known to MH only.
 *
 * <p>❗ The messages of a result get into its JSON only because of its constructor with {@code @JsonCreator}, see
 * {@link BaseDataClass}.
 *
 * <p>Date: 12/22/2026
 */
@NullMarked
public final class ScheduleData {

    /** startAt and endAt are local to timeZone. */
    public record CadenceRequest(
            ScheduleEnums.@Nullable CadenceKind kind, String timeZone, @Nullable String cron, @Nullable Integer everyMinutes,
            @Nullable LocalDateTime startAt, @Nullable LocalDateTime endAt) {}

    /**
     * @param id null - the schedule of the company with this name, or a new one when there is none
     * @param enabled a new schedule is saved ENABLED, unless it's a production one; an existing one is never enabled by a
     *                save, only disabled
     */
    public record SaveRequest(
            @Nullable Long id, String name, String sourceCodeUid, ScheduleEnums.UidMatch uidMatch, CadenceRequest cadence,
            Map<String, ScheduleParams.InputValue> inputs, int instances, ScheduleEnums.Missed missed, int missedGraceSeconds,
            int disableAfterFailures, int keepRuns, @Nullable String desc, boolean enabled) {

        // a request comes from outside: what was left out gets the default, or is refused by a check and not by an exception
        @SuppressWarnings("ConstantValue")
        public SaveRequest {
            uidMatch = uidMatch == null ? ScheduleEnums.UidMatch.EXACT : uidMatch;
            missed = missed == null ? ScheduleEnums.Missed.FIRE_ONCE : missed;
            inputs = inputs == null ? Map.of() : inputs;
            cadence = cadence == null ? new CadenceRequest(null, "", null, null, null, null) : cadence;
        }
    }

    /**
     * @param execContextDeleted the run was launched, and its ExecContext doesn't exist any more
     * @param sourceCodeIds of execContextId and activeExecContextIds, id of the ExecContext - id of its SourceCode; without the
     *                      ones which don't exist any more
     */
    public record RunItem(
            Long id, ScheduleEnums.RunKind kind, ScheduleEnums.RunState state, long scheduledOn, int count, @Nullable Long lastScheduledOn,
            @Nullable Long firedOn, @Nullable Long finishedOn, @Nullable Long execContextId, boolean execContextDeleted, int attempts,
            List<String> errors, int errorTasks, List<Long> activeExecContextIds, Map<Long, Long> sourceCodeIds) {}

    /**
     * @param cadence in words, "every 5 min"
     * @param nextFireOn of a DISABLED schedule - the time it would have had
     */
    public record ScheduleItem(
            Long id, String name, String sourceCodeUid, ScheduleEnums.State state, @Nullable String disabledReason,
            boolean production, ScheduleEnums.CadenceKind kind, String cadence, String timeZone, @Nullable Long nextFireOn,
            @Nullable RunItem lastRun) {}

    @Data
    @EqualsAndHashCode(callSuper = false)
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SchedulesResult extends BaseDataClass {
        public List<ScheduleItem> items;
        public boolean onHold;
        /** When the clock of the scheduler ticked last; null - it hasn't since the start of the Dispatcher. */
        @Nullable public Long lastTickOn;

        @JsonCreator
        public SchedulesResult(
                @JsonProperty("errorMessages") @Nullable List<String> errorMessages,
                @JsonProperty("infoMessages") @Nullable List<String> infoMessages) {
            this.errorMessages = errorMessages;
            this.infoMessages = infoMessages;
        }
    }

    @Data
    @EqualsAndHashCode(callSuper = false)
    @NoArgsConstructor
    public static class ScheduleResult extends BaseDataClass {
        public ScheduleItem schedule;
        public ScheduleParams params;
        /** 5 at most; of a DISABLED schedule - the times it would have if it were enabled now. */
        public List<Long> nextTimes;

        @JsonCreator
        public ScheduleResult(
                @JsonProperty("errorMessages") @Nullable List<String> errorMessages,
                @JsonProperty("infoMessages") @Nullable List<String> infoMessages) {
            this.errorMessages = errorMessages;
            this.infoMessages = infoMessages;
        }

        public ScheduleResult(List<String> errorMessages) {
            addErrorMessages(errorMessages);
        }

        public ScheduleResult(ScheduleItem schedule, ScheduleParams params, List<Long> nextTimes) {
            this.schedule = schedule;
            this.params = params;
            this.nextTimes = nextTimes;
        }
    }

    @Data
    @EqualsAndHashCode(callSuper = false)
    @NoArgsConstructor
    public static class RunsResult extends BaseDataClass {
        public Slice<RunItem> runs;

        @JsonCreator
        public RunsResult(
                @JsonProperty("errorMessages") @Nullable List<String> errorMessages,
                @JsonProperty("infoMessages") @Nullable List<String> infoMessages) {
            this.errorMessages = errorMessages;
            this.infoMessages = infoMessages;
        }

        public RunsResult(Slice<RunItem> runs) {
            this.runs = runs;
        }

        public RunsResult(String errorMessage) {
            addErrorMessage(errorMessage);
        }
    }

    @Data
    @EqualsAndHashCode(callSuper = false)
    @NoArgsConstructor
    public static class RunResult extends BaseDataClass {
        @Nullable public Long runId;

        @JsonCreator
        public RunResult(
                @JsonProperty("errorMessages") @Nullable List<String> errorMessages,
                @JsonProperty("infoMessages") @Nullable List<String> infoMessages) {
            this.errorMessages = errorMessages;
            this.infoMessages = infoMessages;
        }

        public RunResult(Long runId) {
            this.runId = runId;
        }

        public RunResult(String errorMessage) {
            addErrorMessage(errorMessage);
        }
    }

    @Data
    @EqualsAndHashCode(callSuper = false)
    @NoArgsConstructor
    public static class PreviewResult extends BaseDataClass {
        public ScheduleEnums.@Nullable CadenceKind kind;
        public List<Long> nextTimes = List.of();

        @JsonCreator
        public PreviewResult(
                @JsonProperty("errorMessages") @Nullable List<String> errorMessages,
                @JsonProperty("infoMessages") @Nullable List<String> infoMessages) {
            this.errorMessages = errorMessages;
            this.infoMessages = infoMessages;
        }

        public PreviewResult(List<String> errorMessages) {
            addErrorMessages(errorMessages);
        }

        public PreviewResult(ScheduleEnums.CadenceKind kind, List<Long> nextTimes) {
            this.kind = kind;
            this.nextTimes = nextTimes;
        }
    }

    /** A SourceCode which a schedule can start. */
    public record SourceCodeItem(Long id, String uid) {}

    @Data
    @EqualsAndHashCode(callSuper = false)
    @NoArgsConstructor
    public static class SourceCodesResult extends BaseDataClass {
        public List<SourceCodeItem> items = List.of();

        @JsonCreator
        public SourceCodesResult(
                @JsonProperty("errorMessages") @Nullable List<String> errorMessages,
                @JsonProperty("infoMessages") @Nullable List<String> infoMessages) {
            this.errorMessages = errorMessages;
            this.infoMessages = infoMessages;
        }

        public SourceCodesResult(List<SourceCodeItem> items) {
            this.items = items;
        }
    }

    /** An input Variable which a SourceCode declares. */
    public record InputItem(String name, boolean nullable) {}

    @Data
    @EqualsAndHashCode(callSuper = false)
    @NoArgsConstructor
    public static class InputsResult extends BaseDataClass {
        @Nullable public String sourceCodeUid;
        public List<InputItem> inputs = List.of();
        /** How many parallel ExecContexts the SourceCode itself allows, 0 - any number. */
        public int instances;

        @JsonCreator
        public InputsResult(
                @JsonProperty("errorMessages") @Nullable List<String> errorMessages,
                @JsonProperty("infoMessages") @Nullable List<String> infoMessages) {
            this.errorMessages = errorMessages;
            this.infoMessages = infoMessages;
        }

        public InputsResult(String errorMessage) {
            addErrorMessage(errorMessage);
        }

        public InputsResult(String sourceCodeUid, List<InputItem> inputs, int instances) {
            this.sourceCodeUid = sourceCodeUid;
            this.inputs = inputs;
            this.instances = instances;
        }
    }

    private ScheduleData() {}
}
