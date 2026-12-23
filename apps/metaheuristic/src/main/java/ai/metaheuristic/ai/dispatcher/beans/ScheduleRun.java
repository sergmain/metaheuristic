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

package ai.metaheuristic.ai.dispatcher.beans;

import ai.metaheuristic.ai.yaml.schedule.ScheduleRunParams;
import ai.metaheuristic.ai.yaml.schedule.ScheduleRunParamsUtils;
import ai.metaheuristic.commons.utils.threads.ThreadUtils;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.io.Serializable;

/**
 * One occurrence of a {@link Schedule} that came due, or one run of it started by hand. SCHEDULE_ID + KIND +
 * SCHEDULED_ON carry a unique index: an occurrence has one record, whatever the code does.
 *
 * <p>Date: 12/22/2026
 */
@Entity
@Table(name = "MH_SCHEDULE_RUN")
@Data
@NoArgsConstructor
@ToString(exclude = {"paramsLocked", "params"})
public class ScheduleRun implements Serializable {

    @Serial
    private static final long serialVersionUID = -3307581264019875530L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Version
    public Integer version;

    @Column(name = "SCHEDULE_ID", nullable = false)
    public Long scheduleId;

    /** Name of a {@code ScheduleEnums.RunKind} constant. */
    @Column(name = "KIND", nullable = false)
    public String kind;

    /** Epoch millis of the occurrence; of a MANUAL run - when it was asked for. */
    @Column(name = "SCHEDULED_ON", nullable = false)
    public long scheduledOn;

    /** Name of a {@code ScheduleEnums.RunState} constant. */
    @Column(name = "STATE", nullable = false)
    public String state;

    /** CLAIMED only: epoch millis of the next attempt to launch, null - at once. */
    @Nullable
    @Column(name = "NEXT_ATTEMPT_ON")
    public Long nextAttemptOn;

    @Nullable
    @Column(name = "EXEC_CONTEXT_ID")
    public Long execContextId;

    @Column(name = "CREATED_ON", nullable = false)
    public long createdOn;

    @Nullable
    @Column(name = "FINISHED_ON")
    public Long finishedOn;

    @Column(name = "PARAMS", nullable = false)
    private String params;

    public String getParams() {
        return params;
    }

    public void setParams(String params) {
        this.paramsLocked.reset(() -> this.params = params);
    }

    @Transient
    @JsonIgnore
    private final ThreadUtils.CommonThreadLocker<ScheduleRunParams> paramsLocked =
            new ThreadUtils.CommonThreadLocker<>(this::parseParams);

    private ScheduleRunParams parseParams() {
        ScheduleRunParams temp = ScheduleRunParamsUtils.BASE_UTILS.to(params);
        return temp == null ? new ScheduleRunParams() : temp;
    }

    @JsonIgnore
    public ScheduleRunParams getScheduleRunParams() {
        return paramsLocked.get();
    }

    @JsonIgnore
    public void updateParams(ScheduleRunParams srp) {
        setParams(ScheduleRunParamsUtils.BASE_UTILS.toString(srp));
    }
}
