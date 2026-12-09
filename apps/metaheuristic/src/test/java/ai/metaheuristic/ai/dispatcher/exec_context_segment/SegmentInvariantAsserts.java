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

import ai.metaheuristic.ai.dispatcher.beans.ExecContextJoin;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegment;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentGraph;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentTaskState;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextJoinRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentGraphRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentTaskStateRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentVariableStateRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.commons.CommonConsts;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The storage invariants of a segmented ExecContext (041-EXEC-CONTEXT-SEGMENTS-PLAN, section 8.3). Every Spring-based
 * segment {@code @Test} ends with {@link #assertAll(Long)}. Each failure names the ExecContext and the segment ctx.
 *
 * <ol>
 *   <li>every Task of the ExecContext belongs to exactly one segment, and no segment references a missing Task;
 *       (072 Phase 15, plan section 3) a reference entry ({@code ref}) names an existing record of another ExecContext,
 *       every other entry an own Task record;</li>
 *   <li>{@code LINE_CTX_ID} is unique; the root segment ({@code 1}) has no fork, and every other segment's
 *       {@code FORK_TASK_ID} is a Task of another segment of the same ExecContext;</li>
 *   <li>the derived DOT contains only the three edge kinds - within a chain, fork -> line head, line tail -> derived
 *       join ({@code SegmentAlgebra.decompose} of it gives back the stored lines, and rejects any other edge with a named
 *       code) - and is acyclic;</li>
 *   <li>per join record: finished + dead &lt;= registered &lt;= the lines resolving to that join. ⚠️ Deviation from the
 *       plan's "registered = lines resolving to it": a line born SKIPPED (PLACE_NOW graft) is never registered, so the
 *       join record of a line that never ran stays unchanged (plan section 3, section 8.6);</li>
 *   <li>(Phase 11, exact form of 4) registered = the lines resolving to that join whose {@code registered} flag is set,
 *       and every join with a registered line has a record;</li>
 *   <li>every segment's {@code STRUCTURE_HASH} equals the hash recomputed from its stored structure.</li>
 *   <li>(076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 3, decision 2.2.2) every segment has exactly one record in each part
 *       table - graph, task state, variable state - and no part record of the ExecContext lacks its segment.</li>
 * </ol>
 *
 * <p>076 Phases 4 - 6: the lines and {@code STRUCTURE_HASH} are read from each segment's graph record, the registered
 * lines from its task-state record (decision 2.3.3).
 */
@Service
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class SegmentInvariantAsserts {

    private final ExecContextSegmentRepository segmentRepository;
    private final ExecContextJoinRepository joinRepository;
    private final TaskRepository taskRepository;
    private final ExecContextSegmentGraphRepository graphRepository;
    private final ExecContextSegmentTaskStateRepository taskStateRepository;
    private final ExecContextSegmentVariableStateRepository variableStateRepository;

    public void assertAll(Long execContextId) {
        final String ec = "ExecContext #" + execContextId;
        final List<ExecContextSegment> segments = segmentRepository.findIdsByExecContextId(execContextId).stream()
                .map(id -> segmentRepository.findById(id).orElseThrow())
                .sorted(Comparator.comparing((ExecContextSegment s) -> s.lineCtxId))
                .toList();
        assertFalse(segments.isEmpty(), ec + ": no segment at all");
        // 076 Phases 4 - 6: each segment's graph and task-state record
        final Map<Long, ExecContextSegmentGraph> graphOf = new HashMap<>();
        final Map<Long, ExecContextSegmentTaskState> taskStateOf = new HashMap<>();
        for (ExecContextSegment s : segments) {
            final ExecContextSegmentGraph g = graphRepository.findByExecContextSegmentId(s.id);
            assertNotNull(g, ec + ", segment " + s.lineCtxId + ": no graph record");
            graphOf.put(s.id, g);
            final ExecContextSegmentTaskState t = taskStateRepository.findByExecContextSegmentId(s.id);
            assertNotNull(t, ec + ", segment " + s.lineCtxId + ": no task-state record");
            taskStateOf.put(s.id, t);
        }

        // 1. every Task in exactly one segment, no segment references a missing Task
        final Set<Long> taskIds = new HashSet<>(taskRepository.findAllTaskIdsByExecContextId(execContextId));
        // 072 Phase 15 (plan section 3, the MH invariant changed): the graph vertices are the ExecContext's own Tasks plus
        // its references - a reference entry names a record of another ExecContext (its owner)
        final Set<Long> refIds = new HashSet<>();
        segments.forEach(s -> graphOf.get(s.id).getExecContextSegmentGraphParams().lines.forEach(l -> l.tasks.stream()
                .filter(v -> v.ref).forEach(v -> refIds.add(v.taskId))));
        final Map<Long, String> segmentOfTask = new HashMap<>();
        final List<SegmentData.Line> lines = new ArrayList<>();
        final Set<String> registeredCtx = new HashSet<>();
        for (ExecContextSegment s : segments) {
            registeredCtx.addAll(taskStateOf.get(s.id).getExecContextSegmentTaskStateParams().registeredLines);
            final List<SegmentData.Line> own = SegmentParamsConverter.lines(graphOf.get(s.id).getExecContextSegmentGraphParams());
            lines.addAll(own);
            for (SegmentData.Line line : own) {
                for (SegmentData.Vertex v : line.tasks()) {
                    final String previous = segmentOfTask.put(v.taskId(), s.lineCtxId);
                    assertNull(previous, ec + ", segment " + s.lineCtxId + ": Task #" + v.taskId() + " is also in segment " + previous);
                    // 072 Phase 15: was assertTrue(taskIds.contains(v.taskId()), ec + ", segment " + s.lineCtxId + ": Task #" + v.taskId() + " does not exist");
                    if (refIds.contains(v.taskId())) {
                        final TaskImpl owner = taskRepository.findByIdReadOnly(v.taskId());
                        assertNotNull(owner, ec + ", segment " + s.lineCtxId + ": reference Task #" + v.taskId() + " does not exist");
                        assertNotEquals(execContextId, owner.execContextId,
                                ec + ", segment " + s.lineCtxId + ": reference Task #" + v.taskId() + " is a record of this ExecContext");
                    }
                    else {
                        assertTrue(taskIds.contains(v.taskId()), ec + ", segment " + s.lineCtxId + ": Task #" + v.taskId() + " does not exist");
                    }
                }
            }
        }
        final Set<Long> missing = new TreeSet<>(taskIds);
        missing.removeAll(segmentOfTask.keySet());
        assertEquals(Set.of(), missing, ec + ": Tasks in no segment");

        // 2. unique line ctx; root has no fork; every other fork is a Task of another segment
        final Set<String> ctxs = new HashSet<>();
        for (ExecContextSegment s : segments) {
            assertTrue(ctxs.add(s.lineCtxId), ec + ": LINE_CTX_ID " + s.lineCtxId + " is not unique");
            if (CommonConsts.TOP_LEVEL_CONTEXT_ID.equals(s.lineCtxId)) {
                assertNull(s.forkTaskId, ec + ", segment " + s.lineCtxId + ": the root segment has a fork #" + s.forkTaskId);
                continue;
            }
            assertNotNull(s.forkTaskId, ec + ", segment " + s.lineCtxId + ": a non-root segment without a fork");
            final String forkOwner = segmentOfTask.get(s.forkTaskId);
            assertNotNull(forkOwner, ec + ", segment " + s.lineCtxId + ": fork #" + s.forkTaskId + " is in no segment");
            assertNotEquals(s.lineCtxId, forkOwner, ec + ", segment " + s.lineCtxId + ": its fork #" + s.forkTaskId + " is its own Task");
        }

        // 3. derived DOT: only the three edge kinds, acyclic
        final SegmentData.Graph graph = SegmentAlgebra.toGraph(lines);
        assertEquals(new HashSet<>(lines), new HashSet<>(SegmentAlgebra.decompose(graph)),
                ec + ": the derived DOT does not decompose back into the stored lines");
        assertAcyclic(ec, graph);

        // 4. join records
        final Map<Long, Integer> resolving = new HashMap<>();
        SegmentAlgebra.derivedJoins(lines).values().forEach(join -> resolving.merge(join, 1, Integer::sum));
        final Map<Long, Integer> registeredResolving = new HashMap<>();
        SegmentAlgebra.derivedJoins(lines).forEach((ctx, join) -> {
            if (registeredCtx.contains(ctx)) {
                registeredResolving.merge(join, 1, Integer::sum);
            }
        });
        final Set<Long> withRecord = new HashSet<>();
        for (Long joinRecordId : joinRepository.findIdsByExecContextId(execContextId)) {
            final ExecContextJoin j = joinRepository.findById(joinRecordId).orElseThrow();
            withRecord.add(j.joinTaskId);
            assertEquals(registeredResolving.getOrDefault(j.joinTaskId, 0), j.linesRegistered, ec + ", join #" + j.joinTaskId
                    + ": registered differs from the flagged lines resolving to it");
            final int lineCount = resolving.getOrDefault(j.joinTaskId, 0);
            assertTrue(j.linesRegistered <= lineCount, ec + ", join #" + j.joinTaskId + ": registered " + j.linesRegistered
                    + " > lines resolving to it " + lineCount);
            assertTrue(j.linesFinished + j.linesDead <= j.linesRegistered, ec + ", join #" + j.joinTaskId + ": finished "
                    + j.linesFinished + " + dead " + j.linesDead + " > registered " + j.linesRegistered);
        }
        registeredResolving.keySet().forEach(join -> assertTrue(withRecord.contains(join),
                ec + ": join #" + join + " has registered lines but no record"));

        // 5. stored hash = recomputed hash
        for (ExecContextSegment s : segments) {
            final ExecContextSegmentGraph g = graphOf.get(s.id);
            assertEquals(SegmentStructureHash.structureHash(SegmentParamsConverter.segment(s.lineCtxId, s.forkTaskId, g.getExecContextSegmentGraphParams())),
                    g.structureHash, ec + ", segment " + s.lineCtxId + ": STRUCTURE_HASH differs from the hash of its structure");
        }

        // 7. 076 Phase 3: one record of each part per segment, no part record without its segment
        assertPartRecords(execContextId, segments);
    }

    /** Invariant 7 alone (076 Phase 3): every segment has one record of each part, no part record lacks its segment. */
    public void assertPartRecords(Long execContextId, List<ExecContextSegment> segments) {
        final String ec = "ExecContext #" + execContextId;
        final Map<Long, String> ctxOfSegment = new HashMap<>();
        segments.forEach(s -> ctxOfSegment.put(s.id, s.lineCtxId));
        final Pageable all = Pageable.unpaged();
        assertPartRecordsOf(ec, "graph", ctxOfSegment, ids(graphRepository.findAllById(graphRepository.findIdsPageByExecContextId(all, execContextId)), g -> g.execContextSegmentId));
        assertPartRecordsOf(ec, "task-state", ctxOfSegment, ids(taskStateRepository.findAllById(taskStateRepository.findIdsPageByExecContextId(all, execContextId)), t -> t.execContextSegmentId));
        assertPartRecordsOf(ec, "variable-state", ctxOfSegment, ids(variableStateRepository.findAllById(variableStateRepository.findIdsPageByExecContextId(all, execContextId)), v -> v.execContextSegmentId));
    }

    private static <T> List<Long> ids(Iterable<T> records, Function<T, Long> segmentIdOf) {
        final List<Long> out = new ArrayList<>();
        records.forEach(r -> out.add(segmentIdOf.apply(r)));
        return out;
    }

    private static void assertPartRecordsOf(String ec, String part, Map<Long, String> ctxOfSegment, List<Long> segmentIdsOfRecords) {
        final Map<Long, Integer> perSegment = new HashMap<>();
        for (Long segmentId : segmentIdsOfRecords) {
            assertTrue(ctxOfSegment.containsKey(segmentId), ec + ": a " + part + " record names segment #" + segmentId + ", which is not a segment of it");
            perSegment.merge(segmentId, 1, Integer::sum);
        }
        ctxOfSegment.forEach((segmentId, ctx) -> assertEquals(1, perSegment.getOrDefault(segmentId, 0),
                ec + ", segment " + ctx + ": must have exactly one " + part + " record"));
    }

    /** Kahn's algorithm: every vertex can be removed in topological order. */
    private static void assertAcyclic(String ec, SegmentData.Graph graph) {
        final Map<Long, Integer> inDegree = new HashMap<>();
        final Map<Long, List<Long>> children = new HashMap<>();
        graph.nodes().keySet().forEach(id -> inDegree.put(id, 0));
        for (SegmentData.Edge e : graph.edges()) {
            children.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e.to());
            inDegree.merge(e.to(), 1, Integer::sum);
        }
        final Deque<Long> free = new ArrayDeque<>();
        inDegree.forEach((id, d) -> {
            if (d == 0) {
                free.add(id);
            }
        });
        int removed = 0;
        while (!free.isEmpty()) {
            final Long id = free.poll();
            removed++;
            for (Long child : children.getOrDefault(id, List.of())) {
                if (inDegree.merge(child, -1, Integer::sum) == 0) {
                    free.add(child);
                }
            }
        }
        assertEquals(inDegree.size(), removed, ec + ": the derived DOT has a cycle");
    }
}
