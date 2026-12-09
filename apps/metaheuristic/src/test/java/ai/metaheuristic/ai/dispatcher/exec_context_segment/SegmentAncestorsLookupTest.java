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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 076-ANALYSIS-SEGMENT-READS § 4.2: the ancestors over line lookups - what Task init reads through a {@link SegmentLineView}
 * - equal the ones implied by every line of the ExecContext ({@link SegmentStates#ancestors(SegmentStates.Adjacency, long)}),
 * for every Task of every shape, from one Task and from a Task's parents together. The walk asks only for the lines
 * holding the Task it starts from and the Tasks it returns, and in every shape with more than one line there is a Task
 * whose walk asks for fewer lines than the ExecContext has.
 */
@Execution(ExecutionMode.CONCURRENT)
public class SegmentAncestorsLookupTest {

    private static void assertAncestors(SegmentFixtureShapes.DotShape shape) {
        final List<SegmentData.Line> lines = SegmentAlgebra.decompose(SegmentDotUtils.parse(shape.dot()));
        final SegmentStates.Adjacency adj = SegmentStates.Adjacency.of(lines);
        final SegmentAlgebra.LineIndex index = SegmentAlgebra.LineIndex.of(lines);
        final Map<Long, List<SegmentData.Line>> forked = new HashMap<>();
        lines.stream().filter(l -> !l.isRoot()).forEach(l -> forked.computeIfAbsent(Objects.requireNonNull(l.forkTaskId()), k -> new ArrayList<>()).add(l));

        int checked = 0;
        int fewestLinesAsked = Integer.MAX_VALUE;
        for (SegmentData.Line line : lines) {
            for (SegmentData.Vertex v : line.tasks()) {
                final long id = v.taskId();
                final Set<String> asked = new HashSet<>();
                final Set<Long> walked = SegmentStates.ancestors(
                        t -> {
                            final SegmentData.Line l = index.lineOf(t);
                            asked.add(l.ctx());
                            return l;
                        },
                        t -> {
                            final List<SegmentData.Line> ls = forked.getOrDefault(t, List.of());
                            ls.forEach(l -> asked.add(l.ctx()));
                            return ls;
                        },
                        List.of(id));
                assertEquals(SegmentStates.ancestors(adj, id), walked, shape.id() + ": ancestors of #" + id);

                final Set<String> needed = new TreeSet<>();
                needed.add(line.ctx());
                walked.forEach(a -> needed.add(index.lineOf(a).ctx()));
                final Set<String> extra = new TreeSet<>(asked);
                extra.removeAll(needed);
                assertTrue(extra.isEmpty(), shape.id() + ": the walk from #" + id + " asked for lines holding none of its ancestors: " + extra);
                fewestLinesAsked = Math.min(fewestLinesAsked, asked.size());

                final List<Long> parents = adj.parentsOf(id);
                final Set<Long> union = new TreeSet<>();
                parents.forEach(p -> union.addAll(SegmentStates.ancestors(adj, p)));
                assertEquals(union, SegmentStates.ancestors(index::lineOf, t -> forked.getOrDefault(t, List.of()), parents),
                        shape.id() + ": ancestors of the parents of #" + id + " together");
                checked++;
            }
        }
        assertTrue(checked > 0, shape.id() + ": no Task checked");
        if (lines.size() > 1) {
            assertTrue(fewestLinesAsked < lines.size(), shape.id() + ": every walk asked for every line (" + lines.size() + ")");
        }
    }

    @Test public void test_S1() { assertAncestors(SegmentFixtureShapes.DOT_S1); }
    @Test public void test_S2() { assertAncestors(SegmentFixtureShapes.DOT_S2); }
    @Test public void test_S3() { assertAncestors(SegmentFixtureShapes.DOT_S3); }
    @Test public void test_S4() { assertAncestors(SegmentFixtureShapes.DOT_S4); }
    @Test public void test_S5() { assertAncestors(SegmentFixtureShapes.DOT_S5); }
    @Test public void test_S6() { assertAncestors(SegmentFixtureShapes.DOT_S6); }
    @Test public void test_S7() { assertAncestors(SegmentFixtureShapes.DOT_S7); }
    @Test public void test_S8() { assertAncestors(SegmentFixtureShapes.DOT_S8); }
}
