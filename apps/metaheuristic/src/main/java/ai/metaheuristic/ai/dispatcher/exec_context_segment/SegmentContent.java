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

package ai.metaheuristic.ai.dispatcher.exec_context_segment;

import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentTaskStateParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentVariableStateParams;

import java.util.HashMap;
import java.util.Map;

/**
 * The content of one segment across its records (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phases 4 - 6): the lines of its
 * graph record, the states and registered lines of its task-state record, the entries of its variable-state record and
 * the tries kept in the segment record itself (decision 2.1.1). An in-memory value for code that works on a whole segment
 * at once - a clone, a materialization ({@link SegmentClone}); it is never stored as such: each part goes to its own
 * record.
 */
public record SegmentContent(ExecContextSegmentGraphParams graph, ExecContextSegmentTaskStateParams taskState,
                             ExecContextSegmentVariableStateParams variableState, Map<Long, Integer> triesWasMade) {

    /** A segment with no line, no state, no entry and no tries. */
    public static SegmentContent empty() {
        return new SegmentContent(new ExecContextSegmentGraphParams(), new ExecContextSegmentTaskStateParams(),
                new ExecContextSegmentVariableStateParams(), new HashMap<>());
    }
}
