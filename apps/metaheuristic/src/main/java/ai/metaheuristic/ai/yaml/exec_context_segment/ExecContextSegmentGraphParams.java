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

import ai.metaheuristic.api.data.BaseParams;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * <b>!!! BEFORE MAKING ANY EDITION IN THIS CLASS, READ <a href="https://github.com/sergmain/metaheuristic/wiki/multi-versioning-mechanic">...</a></b>
 * <br/>
 * The params of the graph record of one ExecContext segment (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, decision 2.1.1): the
 * segment's structure, a list of {@link Line}s. The JSON field names are those of {@code ExecContextSegmentParams} V2
 * (decision 2.2.4), so a segment's {@code lines} value moves into this record verbatim; {@code registered} of a line is
 * not here - it is task state ({@code ExecContextSegmentTaskStateParams#registeredLines}, decision 2.3.3).
 */
@Data
@JsonPropertyOrder({"version"})
public class ExecContextSegmentGraphParams implements BaseParams {

    public final int version = 1;

    @Override
    public boolean checkIntegrity() {
        return true;
    }

    /** One chain of Tasks at one taskContextId, in chain order. */
    @Data
    @NoArgsConstructor
    public static class Line {
        public String ctx;
        @Nullable
        public Long forkTaskId;
        public List<Vertex> tasks = new ArrayList<>();

        public Line(String ctx, @Nullable Long forkTaskId) {
            this.ctx = ctx;
            this.forkTaskId = forkTaskId;
        }
    }

    /** One Task of a line; {@code tag} is the process tag (e.g. {@code terminal}), null when the process has none. */
    @Data
    @NoArgsConstructor
    public static class Vertex {
        public Long taskId;
        @Nullable
        public String tag;
        /**
         * 072 Phase 2: true - {@code taskId} names a Task record of another ExecContext (the reference's owner), terminal
         * and read-only; false - the record is this ExecContext's own. Not structure: the structure hash ignores it.
         * Written only when true.
         */
        @JsonInclude(JsonInclude.Include.NON_DEFAULT)
        public boolean ref;
        /**
         * 072 Phase 2: the name of the anchor this entry carries (the process's {@code anchor ID}), null when none. The
         * same value in every copy of the ExecContext. Not structure: the structure hash ignores it.
         */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Nullable
        public String anchor;

        public Vertex(Long taskId, @Nullable String tag) {
            this.taskId = taskId;
            this.tag = tag;
        }

        public Vertex(Long taskId, @Nullable String tag, boolean ref, @Nullable String anchor) {
            this.taskId = taskId;
            this.tag = tag;
            this.ref = ref;
            this.anchor = anchor;
        }
    }

    public final List<Line> lines = new ArrayList<>();
}
