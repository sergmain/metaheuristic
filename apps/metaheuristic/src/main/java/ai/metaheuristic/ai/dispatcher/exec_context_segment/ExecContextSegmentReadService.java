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
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.data.TaskData;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextJoinRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentGraphRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentTaskStateRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentVariableStateRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentParams;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Reads of an ExecContext's segments (041-EXEC-CONTEXT-SEGMENTS-PLAN, Phase 10): what the scheduler, the readiness check
 * and reconciliation read instead of the whole-ExecContext graph and task-state records.
 *
 * <ul>
 *   <li>{@link #snapshot} - every line and every Task state, read in pages of {@value #PAGE} segments (decision 3: no
 *       unbounded read). Readiness today includes a global rule - the leaf is ready only when nothing else is - so the
 *       ready set needs every line.</li>
 *   <li>{@link #findAllForAssigning} - the ready set of {@link SegmentStates#ready}, proven equal to the whole-graph
 *       {@code findAllForAssigning} over seeded runs (Phase 4 goldens).</li>
 *   <li>{@link #lineView} - lines on demand, for readers that need a Task's neighbours only.</li>
 *   <li>{@link #graph}, {@link #dot}, {@link #verifyGraph}, {@link #allTasksTopologically} - the whole-graph views,
 *       derived from every line (Phase 12, decision 13: no DOT is stored); {@link #tasksByCtx} - the Tasks of given
 *       ctxs, reading only the segments owning them.</li>
 * </ul>
 *
 * <p>076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phases 4 - 6: lines come from the graph records, states from the task-state
 * records, variable-state entries from the variable-state records; EC-wide reads page each part table by
 * {@code EXEC_CONTEXT_ID}. {@link #snapshot} reads graph and task-state records only - never a variable-state record.
 *
 * <p>Error code prefix: {@code 01.919.} (unique to this class).
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class ExecContextSegmentReadService {

    /** Segments read per query when every segment of an ExecContext is needed. */
    public static final int PAGE = 500;

    private final ExecContextSegmentRepository segmentRepository;
    private final ExecContextSegmentTxService segmentTxService;
    private final TaskRepository taskRepository;
    private final ExecContextJoinRepository joinRepository;
    private final ExecContextSegmentGraphRepository graphRepository;
    private final ExecContextSegmentTaskStateRepository taskStateRepository;
    private final ExecContextSegmentVariableStateRepository variableStateRepository;
    private final ExecContextSegmentPartTxService partTxService;

    /** Every line of an ExecContext and the stored state of every Task (a Task without one is NONE). */
    public record Snapshot(List<SegmentData.Line> lines, Map<Long, EnumsApi.TaskExecState> states) {}

    public Snapshot snapshot(Long execContextId) {
        // 076 Phases 4 - 5: the graph records and the task-state records, each paged by EXEC_CONTEXT_ID - no segment record
        // and no variable-state record is read
        final List<SegmentData.Line> lines = new ArrayList<>();
        final Map<Long, EnumsApi.TaskExecState> states = new HashMap<>();
        final List<Long> graphIds = graphRepository.findIdsPageByExecContextId(Pageable.unpaged(), execContextId);
        for (int from = 0; from < graphIds.size(); from += PAGE) {
            for (ExecContextSegmentGraph g : graphRepository.findAllById(graphIds.subList(from, Math.min(from + PAGE, graphIds.size())))) {
                lines.addAll(SegmentParamsConverter.lines(g.getExecContextSegmentGraphParams()));
            }
        }
        final List<Long> taskStateIds = taskStateRepository.findIdsPageByExecContextId(Pageable.unpaged(), execContextId);
        for (int from = 0; from < taskStateIds.size(); from += PAGE) {
            for (ExecContextSegmentTaskState t : taskStateRepository.findAllById(taskStateIds.subList(from, Math.min(from + PAGE, taskStateIds.size())))) {
                states.putAll(t.getExecContextSegmentTaskStateParams().states);
            }
        }
        return new Snapshot(lines, states);
    }

    /** The Tasks ready to be handed out - the segment counterpart of the whole-graph {@code findAllForAssigning}. */
    public List<ExecContextData.TaskVertex> findAllForAssigning(Long execContextId, boolean includeForCaching) {
        final Snapshot s = snapshot(execContextId);
        if (s.lines().isEmpty()) {
            return List.of();
        }
        final SegmentStates.Adjacency adj = SegmentStates.Adjacency.of(s.lines());
        final Set<Long> ready = SegmentStates.ready(adj, s.lines(), SegmentStates.stateOf(s.states()), includeForCaching);
        final List<ExecContextData.TaskVertex> out = new ArrayList<>(ready.size());
        for (Long id : ready) {
            final SegmentData.Line line = adj.index().lineOf(id);
            final SegmentData.Vertex v = Objects.requireNonNull(adj.vertices().get(id), () -> "01.919.020 Task #" + id + " has no vertex");
            out.add(new ExecContextData.TaskVertex(id, line.ctx(), v.tag()));
        }
        return out;
    }

    /** A {@link SegmentLineView} over this ExecContext's segments, for one call. */
    public SegmentLineView lineView(Long execContextId) {
        return new SegmentLineView(execContextId,
                ctx -> segmentTxService.findSegmentOfCtx(execContextId, ctx),
                partTxService::graph,
                taskId -> ctxOf(execContextId, taskId),
                fork -> segmentRepository.findByExecContextIdAndForkTaskId(execContextId, fork));
    }

    /**
     * Every Task reachable from {@code taskId} (not including it), with its ctx and tag - the segment counterpart of the
     * whole-graph {@code findDescendants} (Phase 11, reset). Reads every line, as the graph walk did.
     */
    public List<ExecContextData.TaskVertex> descendants(Long execContextId, Long taskId) {
        final Snapshot s = snapshot(execContextId);
        if (s.lines().isEmpty()) {
            return List.of();
        }
        final SegmentStates.Adjacency adj = SegmentStates.Adjacency.of(s.lines());
        final List<ExecContextData.TaskVertex> out = new ArrayList<>();
        for (Long id : SegmentStates.descendants(adj, taskId)) {
            final SegmentData.Vertex v = Objects.requireNonNull(adj.vertices().get(id), () -> "01.919.030 Task #" + id + " has no vertex");
            out.add(new ExecContextData.TaskVertex(id, adj.index().lineOf(id).ctx(), v.tag()));
        }
        return out;
    }

    private String ctxOf(Long execContextId, Long taskId) {
        final TaskImpl t = taskRepository.findByIdReadOnly(taskId);
        if (t == null) {
            throw new IllegalStateException("01.919.010 Task #" + taskId + " not found, ExecContext #" + execContextId);
        }
        return t.getTaskParamsYaml().task.taskContextId;
    }

    /** The graph the segments imply (vertices: every Task with ctx and tag; edges: the three line-based kinds); empty for no segments. */
    public SegmentData.Graph graph(Long execContextId) {
        final Snapshot s = snapshot(execContextId);
        return s.lines().isEmpty() ? new SegmentData.Graph(Map.of(), Set.of()) : SegmentAlgebra.toGraph(s.lines());
    }

    /** The graph as DOT in the format the whole-ExecContext graph stored (vertex attributes {@code ctxid}, {@code tag}). */
    public String dot(Long execContextId) {
        return SegmentDotUtils.toDot(graph(execContextId));
    }

    /** Why the ExecContext's segments are not a valid line-based structure, or null when they are. */
    @Nullable
    public String structureError(Long execContextId) {
        return SegmentAlgebra.structureError(snapshot(execContextId).lines());
    }

    /** True when the segments form a valid line-based structure - the segment counterpart of the whole-graph {@code verifyGraph}. */
    public boolean verifyGraph(Long execContextId) {
        final String error = structureError(execContextId);
        if (error != null) {
            log.warn("01.919.040 ExecContext #{} has an invalid segment structure: {}", execContextId, error);
            return false;
        }
        return true;
    }

    /** Every Task with its stored state, in {@link SegmentAlgebra#topologicalOrder} - the counterpart of {@code getAllTasksTopologically}. */
    public List<TaskData.TaskWithState> allTasksTopologically(Long execContextId) {
        final Snapshot s = snapshot(execContextId);
        if (s.lines().isEmpty()) {
            return List.of();
        }
        final List<TaskData.TaskWithState> out = new ArrayList<>();
        for (Long id : SegmentAlgebra.topologicalOrder(SegmentAlgebra.toGraph(s.lines()))) {
            out.add(new TaskData.TaskWithState(id, s.states().getOrDefault(id, EnumsApi.TaskExecState.NONE)));
        }
        return out;
    }

    /**
     * The Tasks of each given ctx with their stored states, by ctx; a ctx no line has is absent - the counterpart of
     * {@code findVerticesByTaskContextIds}. A ctx is one line, so only the segments owning the ctxs are read.
     */
    public Map<String, List<TaskData.TaskWithState>> tasksByCtx(Long execContextId, Collection<String> ctxs) {
        final SegmentLineView view = lineView(execContextId);
        final Map<String, List<TaskData.TaskWithState>> out = new HashMap<>();
        for (String ctx : ctxs) {
            final SegmentData.Line line = view.lineOfCtx(ctx);
            if (line == null) {
                continue;
            }
            // 076 Phase 5: from the task-state record of the line's segment
            final Map<Long, EnumsApi.TaskExecState> states = partTxService.taskState(view.segmentOfLine(ctx).id).getExecContextSegmentTaskStateParams().states;
            final List<TaskData.TaskWithState> tasks = new ArrayList<>(line.tasks().size());
            for (SegmentData.Vertex v : line.tasks()) {
                tasks.add(new TaskData.TaskWithState(v.taskId(), states.getOrDefault(v.taskId(), EnumsApi.TaskExecState.NONE)));
            }
            out.put(ctx, tasks);
        }
        return out;
    }

    /** Every variable-state entry as stored, read in pages of {@value #PAGE} segments, sorted by Task id. */
    private List<ExecContextApiData.VariableState> storedVariableStates(Long execContextId) {
        // 076 Phase 6: the variable-state records, paged by EXEC_CONTEXT_ID
        final List<Long> ids = variableStateRepository.findIdsPageByExecContextId(Pageable.unpaged(), execContextId);
        final List<ExecContextApiData.VariableState> entries = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += PAGE) {
            for (ExecContextSegmentVariableState v : variableStateRepository.findAllById(ids.subList(from, Math.min(from + PAGE, ids.size())))) {
                entries.addAll(v.getExecContextSegmentVariableStateParams().variableStates);
            }
        }
        entries.sort(Comparator.comparing(e -> e.taskId));
        return entries;
    }

    /**
     * Every variable-state entry of the ExecContext, sorted by Task id, input flags derived by
     * {@link SegmentVariableStates#withDerivedInputs} - what the whole-ExecContext variable-state record showed.
     */
    public List<ExecContextApiData.VariableState> variableStates(Long execContextId) {
        return SegmentVariableStates.withDerivedInputs(storedVariableStates(execContextId));
    }

    /** Every Variable id the stored variable-state entries refer to (Phase 13: the Variables a clone copies). */
    public Set<Long> referencedVariableIds(Long execContextId) {
        return SegmentClone.referencedVariableIds(storedVariableStates(execContextId));
    }

    /** 072 Phase 11 - {@link SegmentClone#inputOnlyVariableIds} of the stored variable-state entries. */
    public Set<Long> inputOnlyVariableIds(Long execContextId) {
        return SegmentClone.inputOnlyVariableIds(storedVariableStates(execContextId));
    }

    /**
     * The Task ids of the ExecContext's root line - its top-level chain - in chain order, read from the root segment only
     * (Phase 19: finding a top-level Task without reading every Task of the ExecContext); empty without a root segment.
     */
    public List<Long> rootLineTaskIds(Long execContextId) {
        final ExecContextSegment root = segmentRepository.findByExecContextIdAndLineCtxId(execContextId, ai.metaheuristic.commons.CommonConsts.TOP_LEVEL_CONTEXT_ID);
        if (root == null) {
            return List.of();
        }
        // 076 Phase 4: from the root segment's graph record
        for (ExecContextSegmentGraphParams.Line line : partTxService.graph(root.id).getExecContextSegmentGraphParams().lines) {
            if (line.forkTaskId == null) {
                return line.tasks.stream().map(v -> v.taskId).toList();
            }
        }
        return List.of();
    }

    /**
     * The stored {@code STRUCTURE_HASH} of every segment, from one projection query that loads no params (Phase 15,
     * decision 12: sealing reads hashes, not content).
     */
    public List<SegmentStructureHash.SegmentHash> storedStructureHashes(Long execContextId) {
        final List<SegmentStructureHash.SegmentHash> out = new ArrayList<>();
        for (Object[] row : segmentRepository.findStructureHashesByExecContextId(execContextId)) {
            out.add(new SegmentStructureHash.SegmentHash((String) row[0], (String) row[1]));
        }
        return out;
    }

    /** Per segment: the stored hash, and the hash recomputed from the stored structure (Phase 15: what verification reads). */
    public record StructureHashes(List<SegmentStructureHash.SegmentHash> stored, List<SegmentStructureHash.SegmentHash> recomputed) {
        /** The root over the recomputed hashes. */
        public String recomputedRoot() {
            return SegmentStructureHash.root(recomputed);
        }

        /** The segments whose stored hash is not the hash of their content, sorted. */
        public List<String> divergent() {
            return SegmentStructureHash.divergent(stored, recomputed);
        }
    }

    /** Every segment's stored and recomputed structure hash, reading the segments in pages of {@value #PAGE}. */
    public StructureHashes recomputedStructureHashes(Long execContextId) {
        // 076 Phase 4: the stored hash and the structure are the graph record's; ctx and fork the segment record's
        final List<Long> ids = graphRepository.findIdsPageByExecContextId(Pageable.unpaged(), execContextId);
        final List<SegmentStructureHash.SegmentHash> stored = new ArrayList<>(ids.size());
        final List<SegmentStructureHash.SegmentHash> recomputed = new ArrayList<>(ids.size());
        for (int from = 0; from < ids.size(); from += PAGE) {
            final List<ExecContextSegmentGraph> graphs = new ArrayList<>();
            graphRepository.findAllById(ids.subList(from, Math.min(from + PAGE, ids.size()))).forEach(graphs::add);
            final Map<Long, ExecContextSegment> segments = new HashMap<>();
            segmentRepository.findAllById(graphs.stream().map(g -> g.execContextSegmentId).toList()).forEach(s -> segments.put(s.id, s));
            for (ExecContextSegmentGraph g : graphs) {
                final ExecContextSegment s = Objects.requireNonNull(segments.get(g.execContextSegmentId),
                        () -> "01.919.050 graph record #" + g.id + " names segment #" + g.execContextSegmentId + ", which does not exist");
                stored.add(new SegmentStructureHash.SegmentHash(s.lineCtxId, g.structureHash));
                recomputed.add(new SegmentStructureHash.SegmentHash(s.lineCtxId, SegmentStructureHash.structureHash(
                        SegmentParamsConverter.segment(s.lineCtxId, s.forkTaskId, g.getExecContextSegmentGraphParams()))));
            }
        }
        return new StructureHashes(stored, recomputed);
    }

    /**
     * The {@code ext} recorded for variable {@code variableId} by its producer's output entry, or null. The producer's
     * entry sits in the segment owning the variable's ctx {@code variableCtx}, read first; every segment is read only
     * when it is not there.
     */
    @Nullable
    public String outputExt(Long execContextId, String variableCtx, Long variableId) {
        final ExecContextSegment owner = segmentTxService.findSegmentOfCtx(execContextId, variableCtx);
        if (owner != null) {
            // 076 Phase 6: from the owner's variable-state record
            final String ext = SegmentVariableStates.outputExt(partTxService.variableState(owner.id).getExecContextSegmentVariableStateParams().variableStates, variableId);
            if (ext != null) {
                return ext;
            }
        }
        return SegmentVariableStates.outputExt(storedVariableStates(execContextId), variableId);
    }

    /**
     * 076 Phase 7: the ids of the given parts' records of the segments holding {@code taskIds}, by part - the lock set of an
     * operation on those Tasks ({@link SegmentLocks#withLocks}). A Task that no longer exists, or that no segment holds,
     * adds nothing - it is handled as a Task that no longer exists (decision 2.1.10).
     */
    public Map<Part, Set<Long>> partRecordIdsOfTasks(Long execContextId, Collection<Long> taskIds, Set<Part> parts) {
        return partTxService.partRecordIds(new TreeSet<>(segmentIdOfTasks(execContextId, taskIds).values()), parts);
    }

    /**
     * 076 Phase 7: the lock set of a production under the internal Function Task {@code taskId} (plan 076 Phase 7's list):
     * graph and task state of the Task's segment, and the task-state record of the segment owning the derived join of the
     * lines forked at the Task - registering them writes the join record under it (2.1.11). The records of the segments
     * the production creates need no lock (2.1.12). The join's record is taken up front, not through the retry: a
     * production commits the input Variables of its lines in transactions of their own, so it must not run twice.
     */
    public Map<Part, Set<Long>> partRecordIdsOfProduction(Long execContextId, Long taskId) {
        final Map<Part, Set<Long>> ofTask = partRecordIdsOfTasks(execContextId, List.of(taskId), SegmentLocks.PARTS_GRAPH_AND_TASK_STATE);
        if (ofTask.isEmpty()) {
            // a Task that no longer exists, or that no segment holds - handled as a Task that no longer exists (2.1.10)
            return ofTask;
        }
        final Long join = segmentTxService.derivedJoinOfLinesForkedAt(execContextId, taskId);
        return join == null ? ofTask : SegmentLocks.union(ofTask, partRecordIdsOfTasks(execContextId, List.of(join), SegmentLocks.PARTS_TASK_STATE));
    }

    /**
     * 076 Phase 7: Task id -> the id of the segment holding it - the segment owning the Task's ctx - for the Tasks of
     * {@code taskIds} that exist and are in a segment. A reference Task (072) is resolved by its ctx too.
     */
    public Map<Long, Long> segmentIdOfTasks(Long execContextId, Collection<Long> taskIds) {
        final Map<String, Optional<Long>> byCtx = new HashMap<>();
        final Map<Long, Long> m = new LinkedHashMap<>();
        for (Long taskId : taskIds) {
            final TaskImpl t = taskRepository.findByIdReadOnly(taskId);
            if (t == null) {
                continue;
            }
            byCtx.computeIfAbsent(t.getTaskParamsYaml().task.taskContextId,
                            ctx -> Optional.ofNullable(segmentTxService.findSegmentOfCtx(execContextId, ctx)).map(s -> s.id))
                    .ifPresent(segmentId -> m.put(taskId, segmentId));
        }
        return m;
    }

    /** 076 Phase 7: the ids of the given parts' records of the segment owning {@code ctx}; empty when no segment does. */
    public Map<Part, Set<Long>> partRecordIdsOfCtx(Long execContextId, String ctx, Set<Part> parts) {
        final ExecContextSegment s = segmentTxService.findSegmentOfCtx(execContextId, ctx);
        return s == null ? new EnumMap<>(Part.class) : partTxService.partRecordIds(List.of(s.id), parts);
    }

    /**
     * 076 Phase 7: the ids of the given parts' records of every segment of the ExecContext - the lock set an operation
     * that used to hold an ExecContext-wide lock takes when it can't name its segments up front. A segment created after
     * the read is not in it; the transaction that creates one holds its records as created ({@link SegmentLocks#registerCreated}).
     */
    public Map<Part, Set<Long>> partRecordIdsOfExecContext(Long execContextId, Set<Part> parts) {
        return partTxService.partRecordIds(new TreeSet<>(segmentRepository.findIdsByExecContextId(execContextId)), parts);
    }

    /** 076 Phase 7: Task id -> the id of its segment's record of {@code part}, for the Tasks that are in a segment. */
    public Map<Long, Long> recordIdOfTasks(Long execContextId, Collection<Long> taskIds, Part part) {
        final Map<Long, Long> segmentOfTask = segmentIdOfTasks(execContextId, taskIds);
        final Map<Long, Long> recordOfSegment = partTxService.recordIdBySegment(new TreeSet<>(segmentOfTask.values()), part);
        final Map<Long, Long> m = new LinkedHashMap<>();
        segmentOfTask.forEach((taskId, segmentId) -> {
            final Long recordId = recordOfSegment.get(segmentId);
            if (recordId != null) {
                m.put(taskId, recordId);
            }
        });
        return m;
    }

    /**
     * A text for the state page's change detection - the part the whole-ExecContext records' versions used to be: count
     * and {@code VERSION} sum of the segment and join records. Every write raises one {@code VERSION}, every addition
     * raises a count, every removal lowers one, so the text changes between two reads unless removals and additions in
     * between cancel out exactly in both count and sum. Two aggregate queries per table, no segment is loaded.
     * 076 Phase 3 (decision 2.2.7): the three part tables - graph, task state, variable state - are counted and summed too.
     */
    public String changeVersion(Long execContextId) {
        final Long segmentSum = segmentRepository.sumVersionByExecContextId(execContextId);
        final Long joinSum = joinRepository.sumVersionByExecContextId(execContextId);
        final Long graphSum = graphRepository.sumVersionByExecContextId(execContextId);
        final Long taskStateSum = taskStateRepository.sumVersionByExecContextId(execContextId);
        final Long variableStateSum = variableStateRepository.sumVersionByExecContextId(execContextId);
        return segmentRepository.countByExecContextId(execContextId) + "," + (segmentSum == null ? 0L : segmentSum)
                + "," + joinRepository.countByExecContextId(execContextId) + "," + (joinSum == null ? 0L : joinSum)
                + "," + graphRepository.countByExecContextId(execContextId) + "," + (graphSum == null ? 0L : graphSum)
                + "," + taskStateRepository.countByExecContextId(execContextId) + "," + (taskStateSum == null ? 0L : taskStateSum)
                + "," + variableStateRepository.countByExecContextId(execContextId) + "," + (variableStateSum == null ? 0L : variableStateSum);
    }
}
