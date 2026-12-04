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
package ai.metaheuristic.ai.dispatcher.task;

import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Which descendants a reset removes as sub-process Tasks - {@link TaskResetTxService#subProcessTasks}, Spring-less
 * (072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN Phase 12, decision 2.1.11).
 *
 * <p>The shape is NRVV's RECOVERY flow: on the root line {@code 1} a first splitter {@code csplit} fans out the
 * classification lines {@code 1,2#n} (cprompt, ccc, ccheck, cstore), they join {@code cagree}, then a second splitter
 * {@code split} fans out the recovery lines {@code 1,3#n}, joined by {@code close}. Both splitters' lines are children of
 * context {@code 1}.
 */
@Execution(ExecutionMode.CONCURRENT)
class TaskResetSubProcessTasksTest {

    private static ExecContextData.TaskVertex v(long id, String ctx) {
        return new ExecContextData.TaskVertex(id, ctx);
    }

    // the classification line 1,2#602: cprompt 96, ccc 97, ccheck 98, cstore 99; the root line: cagree 100, split 101,
    // close 102, finish 103; split's recovery line 1,3#1: prompt 201, store 202
    private static final ExecContextData.TaskVertex CSTORE_602 = v(99, "1,2#602");
    private static final ExecContextData.TaskVertex CAGREE = v(100, "1");
    private static final ExecContextData.TaskVertex SPLIT = v(101, "1");
    private static final ExecContextData.TaskVertex CLOSE = v(102, "1");
    private static final ExecContextData.TaskVertex FINISH = v(103, "1");
    private static final ExecContextData.TaskVertex RPROMPT_1 = v(201, "1,3#1");
    private static final ExecContextData.TaskVertex RSTORE_1 = v(202, "1,3#1");

    private static List<Long> ids(List<ExecContextData.TaskVertex> vs) {
        return vs.stream().map(x -> x.taskId).toList();
    }

    @Test
    void test_resetInsideAnEarlierSplittersLine_removesOnlyTheLaterSplittersLines() {
        // reset of ccheck #98: its descendants are the rest of its own line, the join and everything after it; the only
        // dynamic-subprocess descendant is split (ctx 1), and below split lie its recovery line, close and finish
        final List<ExecContextData.TaskVertex> descendants = List.of(CSTORE_602, CAGREE, SPLIT, CLOSE, FINISH, RPROMPT_1, RSTORE_1);
        final Set<Long> belowSplit = Set.of(RPROMPT_1.taskId, RSTORE_1.taskId, CLOSE.taskId, FINISH.taskId);

        final List<ExecContextData.TaskVertex> removed = TaskResetTxService.subProcessTasks(descendants, Map.of("1", belowSplit));

        // CT Green-1: the earlier splitter's line is removed with them - in part, cstore without its line's head
        // assertEquals(List.of(99L, 201L, 202L), ids(removed));
        // 072 Phase 12 (decision 2.1.11): only what lies below split goes - the rest of ccheck's own line is not below
        // any splitter that re-runs, so it stays (and is reset with the other descendants)
        assertEquals(List.of(201L, 202L), ids(removed));
    }

    @Test
    void test_resetOfTheHeadOfAnEarlierSplittersLine_keepsTheWholeLine() {
        // reset of cprompt #96, the line's own first Task (the follow-up's second attempt, mh_reset_task(1017096)): the rest
        // of its line lies above split, so only split's lines go
        final List<ExecContextData.TaskVertex> descendants = List.of(v(97, "1,2#602"), v(98, "1,2#602"), CSTORE_602,
                CAGREE, SPLIT, CLOSE, FINISH, RPROMPT_1, RSTORE_1);
        final Set<Long> belowSplit = Set.of(RPROMPT_1.taskId, RSTORE_1.taskId, CLOSE.taskId, FINISH.taskId);

        final List<ExecContextData.TaskVertex> removed = TaskResetTxService.subProcessTasks(descendants, Map.of("1", belowSplit));

        assertEquals(List.of(201L, 202L), ids(removed));
    }

    @Test
    void test_resetAboveBothSplitters_removesBothSplittersLines() {
        // reset of a Task before csplit: both splitters are descendants and re-run, so every line of both goes
        final ExecContextData.TaskVertex csplit = v(90, "1");
        final List<ExecContextData.TaskVertex> line602 = List.of(v(96, "1,2#602"), v(97, "1,2#602"), v(98, "1,2#602"), CSTORE_602);
        final List<ExecContextData.TaskVertex> descendants = new ArrayList<>();
        descendants.add(csplit);
        descendants.addAll(line602);
        descendants.addAll(List.of(CAGREE, SPLIT, CLOSE, FINISH, RPROMPT_1, RSTORE_1));
        final Set<Long> belowBoth = Set.of(96L, 97L, 98L, 99L, 100L, 101L, 102L, 103L, 201L, 202L);

        final List<ExecContextData.TaskVertex> removed = TaskResetTxService.subProcessTasks(descendants, Map.of("1", belowBoth));

        assertEquals(List.of(96L, 97L, 98L, 99L, 201L, 202L), ids(removed));
    }

    @Test
    void test_resetBeforeASplitterOfItsOwnLine_removesThatSplittersLinesOnly() {
        // reset of head #11 of line 1,2#1, whose splitter #12 (ctx 1,2#1) fans out lines 1,2,3|1#n below it (the context
        // form MH writes for a line nested in instance 1 of 1,2 - cf. 1,5,6|1#1 in the S6 shape): the rest of the reset
        // Task's own line is the splitter's context itself, not a child of it - kept; the inner lines go
        final ExecContextData.TaskVertex innerSplit = v(12, "1,2#1");
        final ExecContextData.TaskVertex innerJoin = v(13, "1,2#1");
        final ExecContextData.TaskVertex inner1 = v(21, "1,2,3|1#1");
        final ExecContextData.TaskVertex inner2 = v(22, "1,2,3|1#2");
        final ExecContextData.TaskVertex outerJoin = v(30, "1");
        final List<ExecContextData.TaskVertex> descendants = List.of(innerSplit, innerJoin, outerJoin, inner1, inner2);
        final Set<Long> belowInnerSplit = Set.of(13L, 21L, 22L, 30L);

        final List<ExecContextData.TaskVertex> removed = TaskResetTxService.subProcessTasks(descendants, Map.of("1,2#1", belowInnerSplit));

        assertEquals(List.of(21L, 22L), ids(removed));
    }

    @Test
    void test_noDynamicSubProcessDescendant_removesNothing() {
        assertTrue(TaskResetTxService.subProcessTasks(List.of(CAGREE, SPLIT, CLOSE), Map.of()).isEmpty());
    }
}
