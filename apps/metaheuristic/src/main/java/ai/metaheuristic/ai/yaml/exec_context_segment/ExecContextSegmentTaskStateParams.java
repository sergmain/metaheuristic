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
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import lombok.Data;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * <b>!!! BEFORE MAKING ANY EDITION IN THIS CLASS, READ <a href="https://github.com/sergmain/metaheuristic/wiki/multi-versioning-mechanic">...</a></b>
 * <br/>
 * The params of the task-state record of one ExecContext segment (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, decision 2.1.1):
 * the exec state of each of the segment's Tasks, and (decision 2.3.3) the ctxs of the segment's lines that are counted in
 * their derived join's record - what {@code ExecContextSegmentParams.Line#registered} said before the split.
 */
@Data
@JsonPropertyOrder({"version"})
public class ExecContextSegmentTaskStateParams implements BaseParams {

    public final int version = 1;

    @Override
    public boolean checkIntegrity() {
        return true;
    }

    public final Map<Long, EnumsApi.TaskExecState> states = new HashMap<>();

    /**
     * Decision 2.3.3: the ctx of every line of this segment counted in its derived join's record (LINES_REGISTERED). A
     * line born SKIPPED (a PLACE_NOW graft) is absent until a reset revives it. Not structure.
     */
    public final Set<String> registeredLines = new LinkedHashSet<>();

    /**
     * Plan 078 Phase 0 (decision 2.2.5): the Tasks of this segment SKIPPED by their own {@code when} - written in the
     * transaction that sets the Task SKIPPED in MH_TASK. Such a Task is passed, not dead: the SKIPPED closure, the join
     * counts and {@code 189.230} let the Tasks after it run. A Task SKIPPED any other way - the closure, a PLACE_NOW line -
     * is not in it. A reset removes the Task again. Optional - absent from records written before it.
     */
    public final Set<Long> skippedByCondition = new LinkedHashSet<>();
}
