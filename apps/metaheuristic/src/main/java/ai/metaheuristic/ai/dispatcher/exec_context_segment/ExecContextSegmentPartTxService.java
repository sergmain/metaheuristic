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

import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegment;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentGraph;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentTaskState;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentVariableState;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentGraphRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentTaskStateRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentVariableStateRepository;
import ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentTaskStateParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentVariableStateParams;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The part records of ExecContext segments (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 3): every segment has exactly one
 * graph, one task-state and one variable-state record (decision 2.2.2), created in the transaction that creates the
 * segment, copied with it and deleted with it. This is the one place the three records are created, copied and deleted.
 * Records created by the current transaction need no lock (decision 2.1.12): no other thread can know their ids before
 * commit.
 *
 * <p>076 Phase 7: every write of a part record checks that record's lock ({@link SegmentLocks#checkLocked}) - a record not
 * locked by the thread and not created by the current transaction throws {@code LockSetTooSmallException}, and the
 * {@link SegmentLocks#withLocks} around the transaction retries with the record added.
 *
 * <p>Error code prefix: {@code 01.929.} (unique to this class).
 */
@Service
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class ExecContextSegmentPartTxService {

    private final ExecContextSegmentGraphRepository graphRepository;
    private final ExecContextSegmentTaskStateRepository taskStateRepository;
    private final ExecContextSegmentVariableStateRepository variableStateRepository;

    /** The three part records of one segment. */
    public record Parts(ExecContextSegmentGraph graph, ExecContextSegmentTaskState taskState, ExecContextSegmentVariableState variableState) {}

    /**
     * Creates the three part records of segment {@code s} - already saved, or saved in the same transaction - with the given
     * params; {@code structureHash} is the hash of {@code graph}'s structure (decision 2.3.2).
     */
    @Transactional
    public Parts createParts(ExecContextSegment s, ExecContextSegmentGraphParams graph, String structureHash,
                             ExecContextSegmentTaskStateParams taskState, ExecContextSegmentVariableStateParams variableState) {
        TxUtils.checkTxExists();
        final ExecContextSegmentGraph g = new ExecContextSegmentGraph();
        g.execContextSegmentId = s.id;
        g.execContextId = s.execContextId;
        g.structureHash = structureHash;
        g.updateParams(graph);

        final ExecContextSegmentTaskState t = new ExecContextSegmentTaskState();
        t.execContextSegmentId = s.id;
        t.execContextId = s.execContextId;
        t.updateParams(taskState);

        final ExecContextSegmentVariableState v = new ExecContextSegmentVariableState();
        v.execContextSegmentId = s.id;
        v.execContextId = s.execContextId;
        v.updateParams(variableState);

        final Parts parts = new Parts(graphRepository.save(g), taskStateRepository.save(t), variableStateRepository.save(v));
        // 076 Phase 7: created by this transaction - no lock needed until it ends (decision 2.1.12)
        SegmentLocks.registerCreated(Part.GRAPH, parts.graph().id);
        SegmentLocks.registerCreated(Part.TASK_STATE, parts.taskState().id);
        SegmentLocks.registerCreated(Part.VARIABLE_STATE, parts.variableState().id);
        return parts;
    }

    /**
     * 076 Phase 7: the ids of the given parts' records of the segments {@code segmentIds}, by part - a lock set
     * ({@link SegmentLocks#withLocks}). A segment without a record of a part adds nothing for that part.
     */
    @Transactional(readOnly = true)
    public Map<Part, Set<Long>> partRecordIds(Collection<Long> segmentIds, Set<Part> parts) {
        final Map<Part, Set<Long>> m = new EnumMap<>(Part.class);
        if (segmentIds.isEmpty()) {
            return m;
        }
        parts.forEach(part -> recordIdBySegment(segmentIds, part).values()
                .forEach(id -> m.computeIfAbsent(part, p -> new TreeSet<>()).add(id)));
        return m;
    }

    /** 076 Phase 7: segment id -> the id of its record of {@code part}, for the segments {@code segmentIds}. */
    @Transactional(readOnly = true)
    public Map<Long, Long> recordIdBySegment(Collection<Long> segmentIds, Part part) {
        final Map<Long, Long> m = new HashMap<>();
        if (segmentIds.isEmpty()) {
            return m;
        }
        final List<Object[]> rows = switch (part) {
            case GRAPH -> graphRepository.findIdsByExecContextSegmentIdIn(segmentIds);
            case TASK_STATE -> taskStateRepository.findIdsByExecContextSegmentIdIn(segmentIds);
            case VARIABLE_STATE -> variableStateRepository.findIdsByExecContextSegmentIdIn(segmentIds);
        };
        rows.forEach(r -> m.put(((Number) r[0]).longValue(), ((Number) r[1]).longValue()));
        return m;
    }

    /** The three part records of segment {@code segmentId}; each must exist (decision 2.2.2). */
    @Transactional(readOnly = true)
    public Parts parts(Long segmentId) {
        final ExecContextSegmentGraph g = graphRepository.findByExecContextSegmentId(segmentId);
        final ExecContextSegmentTaskState t = taskStateRepository.findByExecContextSegmentId(segmentId);
        final ExecContextSegmentVariableState v = variableStateRepository.findByExecContextSegmentId(segmentId);
        if (g == null || t == null || v == null) {
            throw new IllegalStateException("01.929.010 segment #" + segmentId + " lacks a part record: graph " + (g != null)
                    + ", task state " + (t != null) + ", variable state " + (v != null));
        }
        return new Parts(g, t, v);
    }

    /** 076 Phases 4 - 6: the graph record of segment {@code segmentId}; it must exist (decision 2.2.2). */
    public ExecContextSegmentGraph graph(Long segmentId) {
        final ExecContextSegmentGraph g = graphRepository.findByExecContextSegmentId(segmentId);
        if (g == null) {
            throw new IllegalStateException("01.929.020 segment #" + segmentId + " has no graph record");
        }
        return g;
    }

    /** 076 Phases 4 - 6: the task-state record of segment {@code segmentId}; it must exist (decision 2.2.2). */
    public ExecContextSegmentTaskState taskState(Long segmentId) {
        final ExecContextSegmentTaskState t = taskStateRepository.findByExecContextSegmentId(segmentId);
        if (t == null) {
            throw new IllegalStateException("01.929.030 segment #" + segmentId + " has no task-state record");
        }
        return t;
    }

    /** 076 Phases 4 - 6: the variable-state record of segment {@code segmentId}; it must exist (decision 2.2.2). */
    public ExecContextSegmentVariableState variableState(Long segmentId) {
        final ExecContextSegmentVariableState v = variableStateRepository.findByExecContextSegmentId(segmentId);
        if (v == null) {
            throw new IllegalStateException("01.929.040 segment #" + segmentId + " has no variable-state record");
        }
        return v;
    }

    /**
     * 076 Phase 4: writes graph record {@code g} of segment {@code s} with params {@code p} and the {@code STRUCTURE_HASH}
     * recomputed from them, as the segment's {@code save} did (decision 2.3.2). The hash ignores {@code ref} and
     * {@code anchor}, so an anchor write keeps it.
     */
    @Transactional
    public ExecContextSegmentGraph saveGraph(ExecContextSegment s, ExecContextSegmentGraph g, ExecContextSegmentGraphParams p) {
        TxUtils.checkTxExists();
        // 076 Phase 7: the graph record's own lock (decision 2.1.9)
        SegmentLocks.checkLocked(Part.GRAPH, List.of(g.id));
        g.updateParams(p);
        g.structureHash = SegmentStructureHash.structureHash(SegmentParamsConverter.segment(s.lineCtxId, s.forkTaskId, p));
        return graphRepository.save(g);
    }

    /** 076 Phase 5: writes task-state record {@code t} with params {@code p}. */
    @Transactional
    public ExecContextSegmentTaskState saveTaskState(ExecContextSegmentTaskState t, ExecContextSegmentTaskStateParams p) {
        TxUtils.checkTxExists();
        // 076 Phase 7: the task-state record's own lock (decision 2.1.9)
        SegmentLocks.checkLocked(Part.TASK_STATE, List.of(t.id));
        t.updateParams(p);
        return taskStateRepository.save(t);
    }

    /** 076 Phase 6: writes variable-state record {@code v} with params {@code p}. */
    @Transactional
    public ExecContextSegmentVariableState saveVariableState(ExecContextSegmentVariableState v, ExecContextSegmentVariableStateParams p) {
        TxUtils.checkTxExists();
        // 076 Phase 7: the variable-state record's own lock (decision 2.1.9)
        SegmentLocks.checkLocked(Part.VARIABLE_STATE, List.of(v.id));
        v.updateParams(p);
        return variableStateRepository.save(v);
    }

    /** 076 Phases 4 - 6: the content of segment {@code s} across its records - what a clone or a materialization works on. */
    public SegmentContent content(ExecContextSegment s) {
        final Parts p = parts(s.id);
        return new SegmentContent(p.graph().getExecContextSegmentGraphParams(), p.taskState().getExecContextSegmentTaskStateParams(),
                p.variableState().getExecContextSegmentVariableStateParams(), new java.util.HashMap<>(s.getExecContextSegmentParams().triesWasMade));
    }

    /**
     * Deletes the part records of the segments {@code segmentIds}, in the transaction that deletes the segments - so a
     * part record never outlives its segment.
     */
    @Transactional
    public void deleteParts(Collection<Long> segmentIds) {
        TxUtils.checkTxExists();
        if (segmentIds.isEmpty()) {
            return;
        }
        graphRepository.deleteByExecContextSegmentIds(segmentIds);
        taskStateRepository.deleteByExecContextSegmentIds(segmentIds);
        variableStateRepository.deleteByExecContextSegmentIds(segmentIds);
    }
}
