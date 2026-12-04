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

import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.BaseParams;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * <b>!!! BEFORE MAKING ANY EDITION IN THIS CLASS, READ <a href="https://github.com/sergmain/metaheuristic/wiki/multi-versioning-mechanic">...</a></b>
 * <br/>
 * The params of one ExecContext segment (041-EXEC-CONTEXT-SEGMENTS-PLAN, decision 8): the segment's structure, the
 * exec state of its Tasks, and the variable-state entries of its Tasks.
 *
 * <p>Structure is a list of {@link Line}s. A line is one chain of Tasks at one {@code taskContextId}, in chain order;
 * its head is wired from {@link Line#forkTaskId} (null for the root chain of the ExecContext) and its tail joins the
 * derived join, which is not stored. That is everything the whole-ExecContext DOT carried: Task ids, ctx, tags and
 * the edges they imply.
 *
 * <p>072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN, Phase 2 (version 2): a Task entry ({@link Vertex}) also says whether its
 * Task record is a reference to another ExecContext's record ({@link Vertex#ref}) and which anchor it carries
 * ({@link Vertex#anchor}). Neither is structure: the structure hash ignores both.
 */
@Data
@JsonPropertyOrder({"version"})
public class ExecContextSegmentParams implements BaseParams {

    public final int version = 2;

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
        /**
         * 041 Phase 11: the line is counted in its derived join's record (LINES_REGISTERED). False for a line born SKIPPED
         * (a PLACE_NOW graft) until a reset revives it. Not structure: the structure hash ignores it.
         */
        public boolean registered;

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

    public final Map<Long, EnumsApi.TaskExecState> states = new HashMap<>();

    public final Map<Long, Integer> triesWasMade = new HashMap<>();

    public final List<ExecContextApiData.VariableState> variableStates = new ArrayList<>();
}
