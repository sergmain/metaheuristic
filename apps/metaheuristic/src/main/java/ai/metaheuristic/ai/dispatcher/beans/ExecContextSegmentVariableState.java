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

import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentVariableStateParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentVariableStateParamsUtils;
import ai.metaheuristic.commons.utils.threads.ThreadUtils;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * The variable-state part of one ExecContext segment (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, decision 2.1.1): the
 * variable-state entries of the segment's Tasks. Exactly one record per segment ({@code UNIQUE(EXEC_CONTEXT_SEGMENT_ID)}),
 * created, copied and deleted with the segment - an empty part still has its record (decision 2.2.2). Its writer holds the
 * lock keyed by this record's own id (decision 2.1.9).
 */
@Entity
@Table(name = "MH_EXEC_CONTEXT_SEGMENT_VARIABLE_STATE")
@Data
@NoArgsConstructor
@ToString
public class ExecContextSegmentVariableState implements Serializable {
    @Serial
    private static final long serialVersionUID = 5519843078824610297L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Version
    public Integer version;

    @Column(name = "EXEC_CONTEXT_SEGMENT_ID")
    public Long execContextSegmentId;

    @Column(name = "EXEC_CONTEXT_ID")
    public Long execContextId;

    @Column(name = "PARAMS")
    private String params;

    public String getParams() {
        return params;
    }

    public void setParams(String params) {
        this.paramsLocked.reset(()->this.params = params);
    }

    @Transient
    @JsonIgnore
    private final ThreadUtils.CommonThreadLocker<ExecContextSegmentVariableStateParams> paramsLocked =
            new ThreadUtils.CommonThreadLocker<>(this::parseParams);

    private ExecContextSegmentVariableStateParams parseParams() {
        ExecContextSegmentVariableStateParams temp = ExecContextSegmentVariableStateParamsUtils.BASE_UTILS.to(params);
        return temp==null ? new ExecContextSegmentVariableStateParams() : temp;
    }

    @JsonIgnore
    public ExecContextSegmentVariableStateParams getExecContextSegmentVariableStateParams() {
        return paramsLocked.get();
    }

    @JsonIgnore
    public void updateParams(ExecContextSegmentVariableStateParams p) {
        setParams(ExecContextSegmentVariableStateParamsUtils.BASE_UTILS.toString(p));
    }
}
