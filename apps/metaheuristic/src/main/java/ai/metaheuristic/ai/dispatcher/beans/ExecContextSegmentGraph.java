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

import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParamsUtils;
import ai.metaheuristic.commons.utils.threads.ThreadUtils;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * The graph part of one ExecContext segment (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, decision 2.1.1): the segment's
 * structure - its lines - and {@code STRUCTURE_HASH}, the hash of that structure (decision 2.3.2). Exactly one record per
 * segment ({@code UNIQUE(EXEC_CONTEXT_SEGMENT_ID)}), created, copied and deleted with the segment. It changes only on
 * structural events; its writer holds the lock keyed by this record's own id (decision 2.1.9).
 */
@Entity
@Table(name = "MH_EXEC_CONTEXT_SEGMENT_GRAPH")
@Data
@NoArgsConstructor
@ToString
public class ExecContextSegmentGraph implements Serializable {
    @Serial
    private static final long serialVersionUID = -6203519478207361145L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Version
    public Integer version;

    @Column(name = "EXEC_CONTEXT_SEGMENT_ID")
    public Long execContextSegmentId;

    @Column(name = "EXEC_CONTEXT_ID")
    public Long execContextId;

    @Column(name = "STRUCTURE_HASH")
    public String structureHash;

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
    private final ThreadUtils.CommonThreadLocker<ExecContextSegmentGraphParams> paramsLocked =
            new ThreadUtils.CommonThreadLocker<>(this::parseParams);

    private ExecContextSegmentGraphParams parseParams() {
        ExecContextSegmentGraphParams temp = ExecContextSegmentGraphParamsUtils.BASE_UTILS.to(params);
        return temp==null ? new ExecContextSegmentGraphParams() : temp;
    }

    @JsonIgnore
    public ExecContextSegmentGraphParams getExecContextSegmentGraphParams() {
        return paramsLocked.get();
    }

    @JsonIgnore
    public void updateParams(ExecContextSegmentGraphParams p) {
        setParams(ExecContextSegmentGraphParamsUtils.BASE_UTILS.toString(p));
    }
}
