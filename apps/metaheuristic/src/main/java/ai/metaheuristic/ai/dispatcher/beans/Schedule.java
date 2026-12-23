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

import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParamsUtils;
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
 * A schedule: which SourceCode MH launches by itself, with which input values and at which times. The definition is in
 * {@link ScheduleParams}; the columns carry what is queried.
 *
 * <p>Date: 12/22/2026
 */
@Entity
@Table(name = "MH_SCHEDULE")
@Data
@NoArgsConstructor
@ToString(exclude = {"paramsLocked", "params"})
public class Schedule implements Serializable {

    @Serial
    private static final long serialVersionUID = 5160894302957761184L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Version
    public Integer version;

    // This field contains a value from MH_COMPANY.UNIQUE_ID, !NOT! from ID field
    @Column(name = "COMPANY_ID", nullable = false)
    public Long companyId;

    /** The account which saved the schedule last; its runs are launched as this account. */
    @Column(name = "ACCOUNT_ID", nullable = false)
    public Long accountId;

    /** Unique in the company. */
    @Column(name = "NAME", nullable = false)
    public String name;

    /** Name of a {@code ScheduleEnums.State} constant. */
    @Column(name = "STATE", nullable = false)
    public String state;

    /** Epoch millis of the next occurrence, null when there is none. */
    @Nullable
    @Column(name = "NEXT_FIRE_ON")
    public Long nextFireOn;

    @Column(name = "CREATED_ON", nullable = false)
    public long createdOn;

    @Column(name = "UPDATED_ON", nullable = false)
    public long updatedOn;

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
    private final ThreadUtils.CommonThreadLocker<ScheduleParams> paramsLocked =
            new ThreadUtils.CommonThreadLocker<>(this::parseParams);

    private ScheduleParams parseParams() {
        ScheduleParams temp = ScheduleParamsUtils.BASE_UTILS.to(params);
        return temp == null ? new ScheduleParams() : temp;
    }

    @JsonIgnore
    public ScheduleParams getScheduleParams() {
        return paramsLocked.get();
    }

    @JsonIgnore
    public void updateParams(ScheduleParams sp) {
        setParams(ScheduleParamsUtils.BASE_UTILS.toString(sp));
    }
}
