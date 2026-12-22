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
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextJoinRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskSyncService;
import ai.metaheuristic.ai.dispatcher.task.TaskTxService;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParamsUtils;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentTaskStateParamsUtils;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentVariableStateParamsUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import ai.metaheuristic.commons.yaml.task.TaskParamsYamlUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * 072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN Phase 12 - makes reference Tasks of an ExecContext real (§ 3 "Becoming real",
 * decisions 2.1.3, 2.2.8, 2.2.9).
 *
 * <p>For the references among the given Tasks: a new record of each in this ExecContext (its content copied from the
 * owner's record, its state kept), new records of their output Variables (blobs shared, § 2.11), the parent Task ids and
 * Variable ids of the new records rewritten inside that set (an input that is one of this ExecContext's own
 * ExecContext-level inputs - 072 Phase 11 - is read from the Task's variable-state entry), then this ExecContext's
 * segments ({@link SegmentClone#materialized}, structure hash recomputed), its join records, and its own Tasks that name
 * a renamed Task as a parent or a copied Variable as an input. The owner's records are never written.
 *
 * <p>{@link #checkOwnRecord} is the fail-closed guard of 2.2.10: an operation of ExecContext E writes no Task record of
 * another ExecContext - in E such a record is a reference, and it becomes real here first.
 *
 * <p>The caller holds the ExecContext's write lock and runs in a transaction.
 *
 * <p>076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phases 4 - 6: a segment's content is read from its part records
 * ({@link SegmentContent}); a materialization writes each part record - graph (with its structure hash), task state,
 * variable state - and the segment record (fork, tries) only when that record changed.
 *
 * <p>Error code prefix: {@code 01.965.} (unique to this class).
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class ExecContextMaterializeTxService {

    private final TaskRepository taskRepository;
    private final TaskTxService taskTxService;
    private final VariableRepository variableRepository;
    private final ExecContextSegmentRepository segmentRepository;
    private final ExecContextJoinRepository joinRepository;
    private final ExecContextSegmentPartTxService partTxService;
    // 076 Phase 7: the segment owning a renamed join Task, for its task-state lock
    private final ExecContextSegmentTxService segmentTxService;

    /** What became real: reference Task id -> real Task id, owner's output Variable id -> this ExecContext's copy. */
    public record Materialized(Map<Long, Long> taskIdMap, Map<Long, Long> variableIdMap) {
        public static final Materialized NONE = new Materialized(Map.of(), Map.of());
    }

    /**
     * 2.2.10 - refuses a write of {@code task}'s record by an operation of {@code execContextId} when the record is
     * another ExecContext's: in {@code execContextId} that Task is a reference.
     */
    public static void checkOwnRecord(Long execContextId, TaskImpl task) {
        if (!execContextId.equals(task.execContextId)) {
            throw new IllegalStateException("01.965.010 Task #" + task.id + " is a reference in ExecContext #" + execContextId
                    + " - its record is ExecContext #" + task.execContextId + "'s; it becomes real "
                    + "(ExecContextMaterializeTxService) before it is written");
        }
    }

    /** {@link #materializeWithVariables} - the Task id map only (reference id -> real id). */
    @Transactional
    public Map<Long, Long> materialize(Long execContextId, Collection<Long> candidateTaskIds) {
        return materializeWithVariables(execContextId, candidateTaskIds).taskIdMap();
    }

    /**
     * Makes real the references of {@code execContextId} among {@code candidateTaskIds}; a candidate that is a real Task
     * of this ExecContext, or no Task of it, is left as it is. Returns what became real; {@link Materialized#NONE} when
     * no candidate is a reference.
     */
    @Transactional
    public Materialized materializeWithVariables(Long execContextId, Collection<Long> candidateTaskIds) {
        TxUtils.checkTxExists();
        ExecContextSyncService.checkWriteLockPresent(execContextId);

        final List<ExecContextSegment> segments = segments(execContextId);
        final Set<Long> candidates = new HashSet<>(candidateTaskIds);
        final Set<Long> refs = new TreeSet<>();
        final Map<Long, ExecContextApiData.VariableState> entryOf = new HashMap<>();
        for (ExecContextSegment s : segments) {
            // 076 Phases 4, 6: the lines of the segment's graph record, the entries of its variable-state record
            for (ExecContextSegmentGraphParams.Line line : partTxService.graph(s.id).getExecContextSegmentGraphParams().lines) {
                for (ExecContextSegmentGraphParams.Vertex v : line.tasks) {
                    if (v.ref && candidates.contains(v.taskId)) {
                        refs.add(v.taskId);
                    }
                }
            }
            for (ExecContextApiData.VariableState e : partTxService.variableState(s.id).getExecContextSegmentVariableStateParams().variableStates) {
                if (e.taskId != null) {
                    entryOf.putIfAbsent(e.taskId, e);
                }
            }
        }
        if (refs.isEmpty()) {
            return Materialized.NONE;
        }

        // the owners' records
        final Map<Long, TaskImpl> owners = new LinkedHashMap<>();
        for (Long id : refs) {
            final TaskImpl t = taskRepository.findByIdReadOnly(id);
            if (t == null) {
                throw new IllegalStateException("01.965.020 reference Task #" + id + " of ExecContext #" + execContextId + " has no record");
            }
            if (execContextId.equals(t.execContextId)) {
                throw new IllegalStateException("01.965.030 Task #" + id + " is marked a reference in ExecContext #" + execContextId
                        + " but its record is that ExecContext's own");
            }
            owners.put(id, t);
        }

        // their output Variables, copied into this ExecContext
        final Map<Long, Long> variableIdMap = new LinkedHashMap<>();
        for (TaskImpl t : owners.values()) {
            for (TaskParamsYaml.OutputVariable o : t.getTaskParamsYaml().task.outputs) {
                if (o.id == null || o.context == EnumsApi.VariableContext.global || variableIdMap.containsKey(o.id)) {
                    continue;
                }
                final Variable src = variableRepository.findById(o.id).orElseThrow(() -> new IllegalStateException(
                        "01.965.040 output Variable #" + o.id + " of reference Task #" + t.id + " not found"));
                variableIdMap.put(o.id, variableRepository.save(copyOf(src, execContextId)).id);
            }
        }

        // pass A - a record per reference, so that every new id is known
        final Map<Long, Long> taskIdMap = new LinkedHashMap<>();
        final Map<Long, TaskImpl> created = new LinkedHashMap<>();
        for (TaskImpl src : owners.values()) {
            final TaskImpl saved = taskTxService.save(copyOf(src, execContextId));
            taskIdMap.put(src.id, saved.id);
            created.put(src.id, saved);
        }
        // pass B - their params through the complete maps (parsed afresh: getTaskParamsYaml() is the entity's cached
        // object, and the owner's must not change)
        for (Map.Entry<Long, TaskImpl> e : created.entrySet()) {
            final TaskParamsYaml tpy = Objects.requireNonNull(TaskParamsYamlUtils.UTILS.to(owners.get(e.getKey()).getParams()),
                    () -> "01.965.060 the params of reference Task #" + e.getKey() + " do not parse");
            rewrite(tpy, taskIdMap, variableIdMap, inputIdsByName(entryOf.get(e.getKey())));
            e.getValue().updateParams(tpy);
        }

        // 076 Phase 7: every record the materialization writes, checked at once before the first write, so one retry adds
        // them all - the changed parts of the changed segments (a segment's tries are guarded by its task-state record,
        // 2.3.13) and the task-state record of the segment owning each join whose record is renamed (2.1.11)
        final Map<ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part, Set<Long>> needed = new EnumMap<>(ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part.class);
        for (ExecContextSegment s : segments) {
            final ExecContextSegmentPartTxService.Parts parts = partTxService.parts(s.id);
            final SegmentContent nc = SegmentClone.materialized(partTxService.content(s), taskIdMap, variableIdMap, execContextId);
            final Long fork = s.forkTaskId == null ? null : SegmentClone.remapped(s.forkTaskId, taskIdMap);
            final ExecContextSegmentParams sp = new ExecContextSegmentParams();
            sp.triesWasMade.putAll(nc.triesWasMade());
            final boolean segmentChanged = !Objects.equals(fork, s.forkTaskId)
                    || !ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentParamsUtils.BASE_UTILS.toString(sp).equals(s.getParams());
            if (segmentChanged || !ExecContextSegmentGraphParamsUtils.BASE_UTILS.toString(nc.graph()).equals(parts.graph().getParams())) {
                needed.computeIfAbsent(ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part.GRAPH, p -> new TreeSet<>()).add(parts.graph().id);
            }
            if (segmentChanged || !ExecContextSegmentTaskStateParamsUtils.BASE_UTILS.toString(nc.taskState()).equals(parts.taskState().getParams())) {
                needed.computeIfAbsent(ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part.TASK_STATE, p -> new TreeSet<>()).add(parts.taskState().id);
            }
            if (!ExecContextSegmentVariableStateParamsUtils.BASE_UTILS.toString(nc.variableState()).equals(parts.variableState().getParams())) {
                needed.computeIfAbsent(ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part.VARIABLE_STATE, p -> new TreeSet<>()).add(parts.variableState().id);
            }
        }
        for (Long joinId : joinRepository.findIdsByExecContextId(execContextId)) {
            final ExecContextJoin j = joinRepository.findById(joinId).orElse(null);
            if (j != null && taskIdMap.containsKey(j.joinTaskId)) {
                final String joinCtx = created.get(j.joinTaskId).getTaskParamsYaml().task.taskContextId;
                final ExecContextSegment owner = segmentTxService.findSegmentOfCtx(execContextId, joinCtx);
                if (owner != null) {
                    needed.computeIfAbsent(ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part.TASK_STATE, p -> new TreeSet<>()).add(partTxService.taskState(owner.id).id);
                }
            }
        }
        SegmentLocks.checkLocked(needed);

        // the segments
        int segmentsWritten = 0;
        for (ExecContextSegment s : segments) {
            // 076 Phases 4 - 6: the content across the part records; each record is written only when it changed
            final ExecContextSegmentPartTxService.Parts parts = partTxService.parts(s.id);
            final SegmentContent nc = SegmentClone.materialized(partTxService.content(s), taskIdMap, variableIdMap, execContextId);
            final Long fork = s.forkTaskId == null ? null : SegmentClone.remapped(s.forkTaskId, taskIdMap);
            final ExecContextSegmentParams sp = new ExecContextSegmentParams();
            sp.triesWasMade.putAll(nc.triesWasMade());
            final boolean segmentChanged = !Objects.equals(fork, s.forkTaskId)
                    || !ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentParamsUtils.BASE_UTILS.toString(sp).equals(s.getParams());
            final boolean graphChanged = segmentChanged
                    || !ExecContextSegmentGraphParamsUtils.BASE_UTILS.toString(nc.graph()).equals(parts.graph().getParams());
            final boolean taskStateChanged = !ExecContextSegmentTaskStateParamsUtils.BASE_UTILS.toString(nc.taskState()).equals(parts.taskState().getParams());
            final boolean variableStateChanged = !ExecContextSegmentVariableStateParamsUtils.BASE_UTILS.toString(nc.variableState()).equals(parts.variableState().getParams());
            if (!segmentChanged && !graphChanged && !taskStateChanged && !variableStateChanged) {
                continue;
            }
            if (segmentChanged) {
                s.forkTaskId = fork;
                s.updateParams(sp);
                segmentRepository.save(s);
            }
            if (graphChanged) {
                partTxService.saveGraph(s, parts.graph(), nc.graph());
            }
            if (taskStateChanged) {
                partTxService.saveTaskState(parts.taskState(), nc.taskState());
            }
            if (variableStateChanged) {
                partTxService.saveVariableState(parts.variableState(), nc.variableState());
            }
            segmentsWritten++;
        }

        // the join records
        for (Long joinId : joinRepository.findIdsByExecContextId(execContextId)) {
            final ExecContextJoin j = joinRepository.findById(joinId).orElse(null);
            if (j != null && taskIdMap.containsKey(j.joinTaskId)) {
                j.joinTaskId = taskIdMap.get(j.joinTaskId);
                joinRepository.save(j);
            }
        }

        // this ExecContext's own Tasks that name a renamed Task as a parent or a copied Variable as an input
        final Set<Long> createdIds = new HashSet<>(taskIdMap.values());
        for (TaskImpl t : taskRepository.findByExecContextIdReadOnly(execContextId)) {
            if (createdIds.contains(t.id)) {
                continue;
            }
            final TaskParamsYaml tpy = TaskParamsYamlUtils.UTILS.to(t.getParams());
            if (tpy == null || tpy.task == null || !rewrite(tpy, taskIdMap, variableIdMap, Map.of())) {
                continue;
            }
            TaskSyncService.getWithSyncVoid(t.id, () -> {
                final TaskImpl own = taskRepository.findById(t.id).orElseThrow();
                own.updateParams(tpy);
                taskTxService.save(own);
            });
        }

        log.info("01.965.050 ExecContext #{}: {} reference Task(s) became real, {} output Variable(s) copied, {} segment(s) written",
                execContextId, taskIdMap.size(), variableIdMap.size(), segmentsWritten);
        return new Materialized(Map.copyOf(taskIdMap), Map.copyOf(variableIdMap));
    }

    /**
     * The Variable {@code variableId} - another ExecContext's record - as ExecContext {@code execContextId} writes it: when
     * it is an output of a reference Task of {@code execContextId}, that Task becomes real and the copy of the Variable is
     * returned; when that already happened (a caller resets, then stores, the same id), this ExecContext's own Variable of
     * the same name and context is returned; otherwise null.
     */
    @Transactional
    @Nullable
    public Long realVariable(Long execContextId, Long variableId) {
        TxUtils.checkTxExists();
        final Set<Long> refIds = new HashSet<>();
        final List<ExecContextApiData.VariableState> entries = new ArrayList<>();
        for (ExecContextSegment s : segments(execContextId)) {
            // 076 Phases 4, 6: the lines of the graph record, the entries of the variable-state record
            partTxService.graph(s.id).getExecContextSegmentGraphParams().lines
                    .forEach(line -> line.tasks.stream().filter(v -> v.ref).forEach(v -> refIds.add(v.taskId)));
            entries.addAll(partTxService.variableState(s.id).getExecContextSegmentVariableStateParams().variableStates);
        }
        Long ownerTaskId = null;
        for (ExecContextApiData.VariableState e : entries) {
            if (e.taskId != null && refIds.contains(e.taskId) && e.outputs != null
                    && e.outputs.stream().anyMatch(vi -> variableId.equals(vi.id))) {
                ownerTaskId = e.taskId;
                break;
            }
        }
        if (ownerTaskId != null) {
            return materializeWithVariables(execContextId, List.of(ownerTaskId)).variableIdMap().get(variableId);
        }
        final Variable owner = variableRepository.findById(variableId).orElse(null);
        if (owner == null) {
            return null;
        }
        final List<Long> own = variableRepository.findByExecContextIdAndNames(execContextId, List.of(owner.name)).stream()
                .filter(v -> Objects.equals(v.taskContextId, owner.taskContextId))
                .map(v -> v.id)
                .toList();
        return own.size() == 1 ? own.getFirst() : null;
    }

    /**
     * Rewrites {@code tpy} in place: an input's id - first through {@code inputIdsByName} (this ExecContext's entry of the
     * Task), then through {@code variableIdMap} - and an output's id through {@code variableIdMap}, global ones excepted;
     * the parent Task ids through {@code taskIdMap}. True when anything changed.
     */
    static boolean rewrite(TaskParamsYaml tpy, Map<Long, Long> taskIdMap, Map<Long, Long> variableIdMap, Map<String, Long> inputIdsByName) {
        boolean changed = false;
        for (TaskParamsYaml.InputVariable in : tpy.task.inputs) {
            if (in.context == EnumsApi.VariableContext.global || in.id == null) {
                continue;
            }
            final Long fromEntry = in.name == null ? in.id : inputIdsByName.getOrDefault(in.name, in.id);
            final Long id = variableIdMap.getOrDefault(fromEntry, fromEntry);
            if (!id.equals(in.id)) {
                in.id = id;
                changed = true;
            }
        }
        for (TaskParamsYaml.OutputVariable out : tpy.task.outputs) {
            if (out.context == EnumsApi.VariableContext.global || out.id == null) {
                continue;
            }
            final Long id = variableIdMap.get(out.id);
            if (id != null) {
                out.id = id;
                changed = true;
            }
        }
        if (tpy.task.init != null && tpy.task.init.parentTaskIds != null) {
            final List<Long> parents = new ArrayList<>(tpy.task.init.parentTaskIds.size());
            for (Long pid : tpy.task.init.parentTaskIds) {
                final Long id = taskIdMap.getOrDefault(pid, pid);
                changed |= !id.equals(pid);
                parents.add(id);
            }
            tpy.task.init.parentTaskIds = parents;
        }
        return changed;
    }

    private static Map<String, Long> inputIdsByName(ExecContextApiData.@Nullable VariableState entry) {
        if (entry == null || entry.inputs == null) {
            return Map.of();
        }
        final Map<String, Long> m = new HashMap<>();
        for (ExecContextApiData.VariableInfo vi : entry.inputs) {
            if (vi.name != null && vi.id != null) {
                m.putIfAbsent(vi.name, vi.id);
            }
        }
        return m;
    }

    private List<ExecContextSegment> segments(Long execContextId) {
        final List<ExecContextSegment> out = new ArrayList<>();
        segmentRepository.findAllById(segmentRepository.findIdsByExecContextId(execContextId)).forEach(out::add);
        return out;
    }

    /** The owner's record as a record of {@code execContextId}: content and state kept, the processor assignment dropped. */
    private static TaskImpl copyOf(TaskImpl src, Long execContextId) {
        final TaskImpl dst = new TaskImpl();
        dst.coreId = null;
        dst.assignedOn = null;
        dst.accessByProcessorOn = null;
        dst.completedOn = src.completedOn;
        dst.completed = src.completed;
        dst.functionExecResults = src.functionExecResults;
        dst.execContextId = execContextId;
        dst.execState = src.execState;
        dst.resultReceived = src.resultReceived;
        dst.resultResourceScheduledOn = src.resultResourceScheduledOn;
        dst.setParams(src.getParams());
        return dst;
    }

    /** The owner's Variable as a record of {@code execContextId}, its blob shared. */
    private static Variable copyOf(Variable src, Long execContextId) {
        final Variable dst = new Variable();
        dst.inited = src.inited;
        dst.nullified = src.nullified;
        dst.variableBlobId = src.variableBlobId;
        dst.name = src.name;
        dst.execContextId = execContextId;
        dst.taskContextId = src.taskContextId;
        dst.uploadTs = src.uploadTs;
        dst.filename = src.filename;
        dst.setParams(src.getParams());
        return dst;
    }
}
