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
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentVariableState;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextJoinRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.spi.ExecContextSegmentSpi.Part;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentTaskStateParams;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentVariableStateParams;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.data.task.TaskApiData;
import ai.metaheuristic.commons.CommonConsts;
import ai.metaheuristic.commons.utils.ContextUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.EnumSet;

/**
 * The one writer of ExecContext segments and join records (041-EXEC-CONTEXT-SEGMENTS-PLAN, Phase 7): Task production
 * writes here instead of the whole-ExecContext graph and task-state records.
 *
 * <ul>
 *   <li>{@link #addTasks} - a new Task whose parent is the tail of the line at its ctx is appended to that line; a Task
 *       at a ctx that has no line yet starts one, forked from its single parent. A new line goes into its OWN segment,
 *       or - {@link SegmentStart#ENCLOSING} - into the segment that owns its fork's line (decision 7: grafted and
 *       splitter lines start a segment, static sub-block lines do not; the creating code path says which). A Task with
 *       no parent starts the root line, in the root segment ({@code 1}).</li>
 *   <li>{@link #registerLines} - replaces wiring the tails of new lines into their join: the join is derived from the
 *       lines (never stored as an edge), and the join record counts the lines registered to it.</li>
 * </ul>
 *
 * <p>The segment that owns a ctx is found by walking the ctx up ({@code ContextUtils.deriveParentTaskContextId}) to the
 * nearest segment start - a fork's line ctx is the parent ctx of the lines it forks - ending at the root segment.
 *
 * <p>Grafts (Phase 8): {@link SegmentStart#own(Long)} makes the new line's segment take an id allocated before its Tasks
 * were built (decision 10: the line ctx is derived from that id); {@link #lineTaskIds}, {@link #addVariableStates} and
 * {@link #markLineSkipped} read and write only the grafted line's own segment.
 *
 * <p>076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 3: a segment is created with its three part records - graph, task state,
 * variable state ({@link ExecContextSegmentPartTxService}) - and a segment {@link #removeLines} deletes goes with them.
 *
 * <p>076 Phases 4 - 6: a line lives in its segment's graph record (with {@code STRUCTURE_HASH}, decision 2.3.2), a Task's
 * state and a line's registration ({@code registeredLines}, decision 2.3.3) in its task-state record, a Task's
 * variable-state entry in its variable-state record; the segment record keeps the tries. Each write saves only the
 * records it changed.
 *
 * <p>Error code prefix: {@code 01.913.} (unique to this class).
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class ExecContextSegmentTxService {

    // 041 Phase 8: SegmentStart.own(id) is an own segment whose id was allocated in advance - a graft whose line ctx is
    // derived from that id (decision 10). ENCLOSING and OWN keep their meaning.
    /** Where a new line goes: its own new segment, or the segment that owns its fork's line. */
    public sealed interface SegmentStart {
        record Enclosing() implements SegmentStart {}

        /** @param presetSegmentId the id the new segment takes; null - allocate one when the segment is created */
        record Own(@Nullable Long presetSegmentId) implements SegmentStart {}

        SegmentStart ENCLOSING = new Enclosing();
        SegmentStart OWN = new Own(null);

        static SegmentStart own(Long presetSegmentId) {
            return new Own(presetSegmentId);
        }
    }

    private final ExecContextSegmentRepository segmentRepository;
    private final ExecContextJoinRepository joinRepository;
    private final ExecContextSegmentIdService idService;
    private final TaskRepository taskRepository;
    private final ExecContextSegmentPartTxService partTxService;

    /**
     * Adds newly created Tasks, each with the same parents - the segment counterpart of adding vertices and edges to the
     * whole-ExecContext graph and setting their state.
     *
     * @param anchor 072 Phase 4: the anchor name the Tasks' process declares ({@code Process.anchor}), written on each
     *               Task's entry; null when the process declares none
     */
    @Transactional
    public void addTasks(Long execContextId, List<Long> parentTaskIds, List<TaskApiData.TaskWithContext> tasks,
                         EnumsApi.TaskExecState state, @Nullable String tag, @Nullable String anchor, SegmentStart start) {
        TxUtils.checkTxExists();
        for (TaskApiData.TaskWithContext t : tasks) {
            addTask(execContextId, parentTaskIds, t.taskId, t.taskContextId, state, tag, anchor, start);
        }
    }

    private void addTask(Long execContextId, List<Long> parentTaskIds, Long taskId, String ctx,
                         EnumsApi.TaskExecState state, @Nullable String tag, @Nullable String anchor, SegmentStart start) {
        final ExecContextSegment owning = findSegmentOfCtx(execContextId, ctx);
        if (owning != null) {
            // 076 Phases 4 - 5: the line in the segment's graph record, the state in its task-state record
            final ExecContextSegmentGraph graph = partTxService.graph(owning.id);
            final ExecContextSegmentGraphParams p = graph.getExecContextSegmentGraphParams();
            final ExecContextSegmentGraphParams.Line line = lineAt(p, ctx);
            if (line != null) {
                final Long tail = line.tasks.getLast().taskId;
                // 041 Phase 22: besides the line's tail, the parents may be tails of lines that now resolve to this Task -
                // the process after one whose sub-processes are produced with it (an external function's sub-process
                // block): the process graph wires those tails to it, the segments derive that edge
                if (!parentTaskIds.contains(tail)) {
                    throw new IllegalStateException("01.913.020 Task #" + taskId + " at ctx " + ctx + " of ExecContext #"
                            + execContextId + " must follow the line's tail #" + tail + ", its parents are " + parentTaskIds);
                }
                line.tasks.add(new ExecContextSegmentGraphParams.Vertex(taskId, tag, false, anchor));
                save(owning, graph, p);
                putState(owning, taskId, state);
                registerJoinedLines(execContextId, taskId, parentTaskIds.stream().filter(id -> !tail.equals(id)).distinct().toList());
                return;
            }
        }

        if (parentTaskIds.isEmpty()) {
            if (!CommonConsts.TOP_LEVEL_CONTEXT_ID.equals(ctx)) {
                throw new IllegalStateException("01.913.030 Task #" + taskId + " has no parent, so it starts the root line, "
                        + "but its ctx is " + ctx + ", ExecContext #" + execContextId);
            }
            createSegment(execContextId, ctx, null, taskId, tag, anchor, state, null);
            return;
        }
        if (parentTaskIds.size() != 1) {
            throw new IllegalStateException("01.913.040 Task #" + taskId + " starts line " + ctx + " of ExecContext #" + execContextId
                    + ", a line has exactly one fork, parents " + parentTaskIds);
        }
        final Long fork = parentTaskIds.getFirst();
        if (start instanceof SegmentStart.Own own) {
            createSegment(execContextId, ctx, fork, taskId, tag, anchor, state, own.presetSegmentId());
            return;
        }
        final String forkCtx = ctxOf(fork);
        final ExecContextSegment owner = findSegmentOfCtx(execContextId, forkCtx);
        if (owner == null) {
            throw new IllegalStateException("01.913.050 no segment holds fork #" + fork + " (ctx " + forkCtx + ") of line " + ctx
                    + ", ExecContext #" + execContextId);
        }
        final ExecContextSegmentGraph ownerGraph = partTxService.graph(owner.id);
        final ExecContextSegmentGraphParams p = ownerGraph.getExecContextSegmentGraphParams();
        final ExecContextSegmentGraphParams.Line forkLine = lineAt(p, forkCtx);
        if (forkLine == null || forkLine.tasks.stream().noneMatch(v -> fork.equals(v.taskId))) {
            throw new IllegalStateException("01.913.055 segment " + owner.lineCtxId + " does not hold fork #" + fork + " at ctx " + forkCtx
                    + ", ExecContext #" + execContextId);
        }
        final ExecContextSegmentGraphParams.Line line = new ExecContextSegmentGraphParams.Line(ctx, fork);
        line.tasks.add(new ExecContextSegmentGraphParams.Vertex(taskId, tag, false, anchor));
        p.lines.add(line);
        save(owner, ownerGraph, p);
        putState(owner, taskId, state);
    }

    /** 076 Phase 5: the state of a Task, in the task-state record of its segment {@code s}. */
    private void putState(ExecContextSegment s, Long taskId, EnumsApi.TaskExecState state) {
        final ExecContextSegmentTaskState ts = partTxService.taskState(s.id);
        final ExecContextSegmentTaskStateParams tp = ts.getExecContextSegmentTaskStateParams();
        tp.states.put(taskId, state);
        partTxService.saveTaskState(ts, tp);
    }

    /**
     * Registers new lines with their joins: for every tail in {@code lastIds}, the derived join of the tail's line gets
     * its record's registered count raised by one (the record is created when absent).
     */
    @Transactional
    public void registerLines(Long execContextId, List<Long> lastIds) {
        TxUtils.checkTxExists();
        final Map<Long, Integer> perJoin = new TreeMap<>();
        for (Long tail : lastIds) {
            final String ctx = ctxOf(tail);
            final ExecContextSegment seg = findSegmentOfCtx(execContextId, ctx);
            final ExecContextSegmentGraphParams.Line line = seg == null ? null : lineAt(partTxService.graph(seg.id).getExecContextSegmentGraphParams(), ctx);
            if (seg == null || line == null || !tail.equals(line.tasks.getLast().taskId)) {
                throw new IllegalStateException("01.913.060 Task #" + tail + " is not the tail of a line at ctx " + ctx
                        + ", ExecContext #" + execContextId);
            }
            final Long join = derivedJoin(execContextId, line);
            if (join == null) {
                throw new IllegalStateException("01.913.070 line " + ctx + " of ExecContext #" + execContextId + " has no join");
            }
            // 041 Phase 11: the line knows it is counted, so a reset reviving a never-registered line can tell the two apart
            // - and a line already counted is not counted twice
            // 076 Phase 5: the registration is the line's ctx in its segment's task-state record (decision 2.3.3)
            final ExecContextSegmentTaskState ts = partTxService.taskState(seg.id);
            final ExecContextSegmentTaskStateParams tp = ts.getExecContextSegmentTaskStateParams();
            if (tp.registeredLines.contains(ctx)) {
                continue;
            }
            perJoin.merge(join, 1, Integer::sum);
            tp.registeredLines.add(ctx);
            partTxService.saveTaskState(ts, tp);
        }
        // 076 Phase 7: a join record is written under the task-state lock of the segment owning the join Task (2.1.11)
        SegmentLocks.checkLocked(Part.TASK_STATE, perJoin.keySet().stream().map(joinTaskId -> taskStateIdOfTask(execContextId, joinTaskId)).toList());
        perJoin.forEach((joinTaskId, n) -> {
            ExecContextJoin j = joinRepository.findByExecContextIdAndJoinTaskId(execContextId, joinTaskId);
            if (j == null) {
                j = new ExecContextJoin();
                j.execContextId = execContextId;
                j.joinTaskId = joinTaskId;
                j.createdOn = System.currentTimeMillis();
            }
            j.linesRegistered += n;
            joinRepository.save(j);
        });
    }

    /**
     * 041 Phase 22: {@code lineTails} are the parents of the just appended {@code joinTaskId} other than its chain
     * predecessor. Each must be the tail of a line whose derived join is now {@code joinTaskId}; those lines are
     * registered with it - as the code creating a sub-block registers the lines it forked ({@link #registerLines}).
     */
    private void registerJoinedLines(Long execContextId, Long joinTaskId, List<Long> lineTails) {
        if (lineTails.isEmpty()) {
            return;
        }
        for (Long t : lineTails) {
            final String ctx = ctxOf(t);
            final ExecContextSegment seg = findSegmentOfCtx(execContextId, ctx);
            final ExecContextSegmentGraphParams.Line line = seg == null ? null : lineAt(partTxService.graph(seg.id).getExecContextSegmentGraphParams(), ctx);
            if (line == null || !t.equals(line.tasks.getLast().taskId) || !joinTaskId.equals(derivedJoin(execContextId, line))) {
                throw new IllegalStateException("01.913.025 Task #" + joinTaskId + " of ExecContext #" + execContextId + " has Task #" + t
                        + " (ctx " + ctx + ") as a parent, which is neither its chain predecessor nor the tail of a line joining it");
            }
        }
        registerLines(execContextId, lineTails);
    }

    /**
     * The derived join of {@code line}: the Task after its fork in the fork's line, or - when the fork is that line's last
     * Task - the derived join of the fork's line. Null for the root line.
     */
    @Nullable
    public Long derivedJoin(Long execContextId, ExecContextSegmentGraphParams.Line line) {
        ExecContextSegmentGraphParams.Line current = line;
        while (true) {
            final Long fork = current.forkTaskId;
            if (fork == null) {
                return null;
            }
            final String forkCtx = ctxOf(fork);
            final ExecContextSegment seg = findSegmentOfCtx(execContextId, forkCtx);
            final ExecContextSegmentGraphParams.Line forkLine = seg == null ? null : lineAt(partTxService.graph(seg.id).getExecContextSegmentGraphParams(), forkCtx);
            if (forkLine == null) {
                throw new IllegalStateException("01.913.080 fork #" + fork + " at ctx " + forkCtx + " is in no line, ExecContext #" + execContextId);
            }
            for (int i = 0; i < forkLine.tasks.size(); i++) {
                if (fork.equals(forkLine.tasks.get(i).taskId)) {
                    if (i + 1 < forkLine.tasks.size()) {
                        return forkLine.tasks.get(i + 1).taskId;
                    }
                    break;
                }
            }
            current = forkLine;
        }
    }

    /**
     * 076 Phase 7: the derived join of a line forked at {@code forkTaskId} ({@link #derivedJoin}) - the join the lines a
     * production under that Task forks are registered with; null when there is none.
     */
    @Nullable
    public Long derivedJoinOfLinesForkedAt(Long execContextId, Long forkTaskId) {
        return derivedJoin(execContextId, new ExecContextSegmentGraphParams.Line(ctxOf(forkTaskId), forkTaskId));
    }

    /** The segment owning {@code ctx}: the nearest segment start walking the ctx up; null when there is none yet. */
    @Nullable
    public ExecContextSegment findSegmentOfCtx(Long execContextId, String ctx) {
        String c = ctx;
        while (c != null) {
            final ExecContextSegment s = segmentRepository.findByExecContextIdAndLineCtxId(execContextId, c);
            if (s != null) {
                return s;
            }
            c = ContextUtils.deriveParentTaskContextId(c);
        }
        return null;
    }

    private static ExecContextSegmentGraphParams.@Nullable Line lineAt(ExecContextSegmentGraphParams p, String ctx) {
        for (ExecContextSegmentGraphParams.Line l : p.lines) {
            if (ctx.equals(l.ctx)) {
                return l;
            }
        }
        return null;
    }

    private void createSegment(Long execContextId, String ctx, @Nullable Long fork, Long taskId, @Nullable String tag,
                               @Nullable String anchor, EnumsApi.TaskExecState state, @Nullable Long presetSegmentId) {
        final ExecContextSegment s = new ExecContextSegment();
        s.id = presetSegmentId != null ? presetSegmentId : idService.allocate();
        s.execContextId = execContextId;
        s.lineCtxId = ctx;
        s.forkTaskId = fork;
        s.createdOn = System.currentTimeMillis();
        // 076 Phases 4 - 6: the line goes to the graph record, the state to the task-state record; the segment record
        // keeps only the tries (none yet). Records created by this transaction need no lock (decision 2.1.12).
        final ExecContextSegmentGraphParams p = new ExecContextSegmentGraphParams();
        final ExecContextSegmentGraphParams.Line line = new ExecContextSegmentGraphParams.Line(ctx, fork);
        line.tasks.add(new ExecContextSegmentGraphParams.Vertex(taskId, tag, false, anchor));
        p.lines.add(line);
        final ExecContextSegmentTaskStateParams tp = new ExecContextSegmentTaskStateParams();
        tp.states.put(taskId, state);
        // 076 Phase 9: the hash goes to the graph record only - the segment record has no STRUCTURE_HASH
        final String structureHash = SegmentStructureHash.structureHash(SegmentParamsConverter.segment(s.lineCtxId, s.forkTaskId, p));
        s.updateParams(new ExecContextSegmentParams());
        segmentRepository.save(s);
        // 076 Phase 3: the segment's part records, in the same transaction; the data still lives in the segment's params
        partTxService.createParts(s, p, structureHash, tp, new ExecContextSegmentVariableStateParams());
    }

    /** The Task ids of the line at {@code lineCtxId}, in chain order. */
    @Transactional(readOnly = true)
    public List<Long> lineTaskIds(Long execContextId, String lineCtxId) {
        return new ArrayList<>(requireLine(execContextId, lineCtxId).line().tasks.stream().map(v -> v.taskId).toList());
    }

    /** Appends variable-state entries to the segment owning {@code ctx} - the segment counterpart of registering them. */
    @Transactional
    public void addVariableStates(Long execContextId, String ctx, List<ExecContextApiData.VariableState> states) {
        TxUtils.checkTxExists();
        final ExecContextSegment s = findSegmentOfCtx(execContextId, ctx);
        if (s == null) {
            throw new IllegalStateException("01.913.100 no segment owns ctx " + ctx + ", ExecContext #" + execContextId);
        }
        // 076 Phase 6: the entries go to the segment's variable-state record
        final ExecContextSegmentVariableState vs = partTxService.variableState(s.id);
        final ExecContextSegmentVariableStateParams vp = vs.getExecContextSegmentVariableStateParams();
        vp.variableStates.addAll(states);
        partTxService.saveVariableState(vs, vp);
    }

    /**
     * Marks {@code headTaskId} and every Task after it in the line at {@code lineCtxId} SKIPPED, in that line's segment
     * only, and returns their ids in chain order. For a freshly grafted line this is the whole SKIPPED closure: a line's
     * join always has a live parent (its fork, or the enclosing fork), so the kill stops at the line's tail.
     */
    @Transactional
    public List<Long> markLineSkipped(Long execContextId, String lineCtxId, Long headTaskId) {
        TxUtils.checkTxExists();
        final OwnedLine owned = requireLine(execContextId, lineCtxId);
        final List<Long> ids = owned.line().tasks.stream().map(v -> v.taskId).toList();
        final int from = ids.indexOf(headTaskId);
        if (from < 0) {
            throw new IllegalStateException("01.913.120 Task #" + headTaskId + " is not in line " + lineCtxId + ", ExecContext #" + execContextId);
        }
        final List<Long> skipped = new ArrayList<>(ids.subList(from, ids.size()));
        // 076 Phase 5: the states go to the segment's task-state record; the graph is not written
        final ExecContextSegmentTaskState ts = partTxService.taskState(owned.segment().id);
        final ExecContextSegmentTaskStateParams tp = ts.getExecContextSegmentTaskStateParams();
        skipped.forEach(id -> tp.states.put(id, EnumsApi.TaskExecState.SKIPPED));
        partTxService.saveTaskState(ts, tp);
        return skipped;
    }

    private record OwnedLine(ExecContextSegment segment, ExecContextSegmentGraphParams.Line line) {}

    private OwnedLine requireLine(Long execContextId, String lineCtxId) {
        final ExecContextSegment s = findSegmentOfCtx(execContextId, lineCtxId);
        final ExecContextSegmentGraphParams.Line line = s == null ? null : lineAt(partTxService.graph(s.id).getExecContextSegmentGraphParams(), lineCtxId);
        if (s == null || line == null) {
            throw new IllegalStateException("01.913.110 no line at ctx " + lineCtxId + ", ExecContext #" + execContextId);
        }
        return new OwnedLine(s, line);
    }

    /** Writes params and the structure hash recomputed from them. */
    // 076 Phase 4: of the segment's graph record - the segment record no longer holds the structure
    private void save(ExecContextSegment s, ExecContextSegmentGraph g, ExecContextSegmentGraphParams p) {
        partTxService.saveGraph(s, g, p);
    }

    /**
     * Removes whole lines from the segments (041 Phase 11: a reset deleting a dynamic splitter's old lines, which the
     * splitter re-creates when it re-runs). {@code taskIds} must hold every Task of each line it touches. A segment left
     * without lines is deleted; a trimmed one is written with its structure hash recomputed. Each removed REGISTERED line
     * leaves its derived join's record - registered, and finished / dead by its tail's state - unless that join is
     * removed too; the records of removed join Tasks are deleted. The removed Tasks' states, tries and variable-state
     * entries go with their lines.
     */
    @Transactional
    public void removeLines(Long execContextId, Set<Long> taskIds) {
        TxUtils.checkTxExists();
        if (taskIds.isEmpty()) {
            return;
        }
        final SegmentLineView view = new SegmentLineView(execContextId, ctx -> findSegmentOfCtx(execContextId, ctx),
                partTxService::graph, this::ctxOf,
                fork -> segmentRepository.findByExecContextIdAndForkTaskId(execContextId, fork));
        // 076 Phase 5: registrations and states are read from the task-state records of the lines' segments
        final Map<Long, ExecContextSegmentTaskState> taskStates = new LinkedHashMap<>();
        final Map<String, SegmentData.Line> removed = new TreeMap<>();
        for (Long t : taskIds) {
            final SegmentData.Line line = view.lineOf(t);
            if (line.isRoot()) {
                throw new IllegalStateException("01.913.140 the root line cannot be removed, Task #" + t + ", ExecContext #" + execContextId);
            }
            removed.putIfAbsent(line.ctx(), line);
        }
        for (SegmentData.Line line : removed.values()) {
            for (SegmentData.Vertex v : line.tasks()) {
                if (!taskIds.contains(v.taskId())) {
                    throw new IllegalStateException("01.913.150 line " + line.ctx() + " is removed only in part: Task #" + v.taskId()
                            + " stays, ExecContext #" + execContextId);
                }
            }
        }

        // join shares, computed while every line still resolves
        final Map<Long, int[]> delta = new TreeMap<>();
        for (SegmentData.Line line : removed.values()) {
            final ExecContextSegment lineSegment = view.segmentOfLine(line.ctx());
            final ExecContextSegmentTaskStateParams lineTaskState = taskStates.computeIfAbsent(lineSegment.id, partTxService::taskState)
                    .getExecContextSegmentTaskStateParams();
            if (!lineTaskState.registeredLines.contains(line.ctx())) {
                continue;
            }
            final Long join = SegmentAlgebra.derivedJoin(view::lineOf, line);
            if (join == null || taskIds.contains(join)) {
                continue;
            }
            final EnumsApi.TaskExecState tail = lineTaskState.states
                    .getOrDefault(line.tail().taskId(), EnumsApi.TaskExecState.NONE);
            final int[] d = delta.computeIfAbsent(join, k -> new int[3]);
            d[0]++;
            if (tail == EnumsApi.TaskExecState.OK) {
                d[1]++;
            }
            else if (SegmentStates.dead(tail)) {
                d[2]++;
            }
        }

        // structure
        final Map<Long, ExecContextSegment> touched = new LinkedHashMap<>();
        removed.keySet().forEach(ctx -> {
            final ExecContextSegment s = view.segmentOfLine(ctx);
            touched.put(s.id, s);
        });
        // 076 Phase 7: the records this removal writes or deletes - all three of every touched segment (its tries are
        // guarded by its task-state record, 2.3.13), and the task-state record of the segment owning each join whose
        // record moves (2.1.11) - checked at once, so one retry adds them all
        final Map<Part, Set<Long>> needed = SegmentLocks.union(
                partTxService.partRecordIds(touched.keySet(), EnumSet.allOf(Part.class)),
                Map.of(Part.TASK_STATE, delta.keySet().stream().map(joinTaskId -> taskStateIdOfTask(execContextId, joinTaskId)).toList()));
        SegmentLocks.checkLocked(needed);
        for (ExecContextSegment s : touched.values()) {
            // 076 Phases 4 - 6: each part of the segment in its own record
            final ExecContextSegmentGraph graph = view.graphOf(s);
            final ExecContextSegmentGraphParams p = graph.getExecContextSegmentGraphParams();
            p.lines.removeIf(l -> removed.containsKey(l.ctx));
            if (p.lines.isEmpty()) {
                // 076 Phase 3: the segment's part records go with it
                partTxService.deleteParts(List.of(s.id));
                segmentRepository.delete(s);
                continue;
            }
            save(s, graph, p);
            final ExecContextSegmentTaskState ts = taskStates.computeIfAbsent(s.id, partTxService::taskState);
            final ExecContextSegmentTaskStateParams tp = ts.getExecContextSegmentTaskStateParams();
            tp.states.keySet().removeIf(taskIds::contains);
            tp.registeredLines.removeIf(removed::containsKey);
            partTxService.saveTaskState(ts, tp);
            final ExecContextSegmentVariableState vs = partTxService.variableState(s.id);
            final ExecContextSegmentVariableStateParams vp = vs.getExecContextSegmentVariableStateParams();
            if (vp.variableStates.removeIf(e -> taskIds.contains(e.taskId))) {
                partTxService.saveVariableState(vs, vp);
            }
            final ExecContextSegmentParams sp = s.getExecContextSegmentParams();
            if (sp.triesWasMade.keySet().removeIf(taskIds::contains)) {
                s.updateParams(sp);
                segmentRepository.save(s);
            }
        }

        // join records
        delta.forEach((joinTaskId, d) -> {
            final ExecContextJoin j = joinRepository.findByExecContextIdAndJoinTaskId(execContextId, joinTaskId);
            if (j == null) {
                throw new IllegalStateException("01.913.160 join #" + joinTaskId + " of removed registered lines has no record, ExecContext #" + execContextId);
            }
            j.linesRegistered -= d[0];
            j.linesFinished -= d[1];
            j.linesDead -= d[2];
            joinRepository.save(j);
        });
        for (Long t : taskIds) {
            final ExecContextJoin j = joinRepository.findByExecContextIdAndJoinTaskId(execContextId, t);
            if (j != null) {
                joinRepository.delete(j);
            }
        }
    }

    private String ctxOf(Long taskId) {
        final TaskImpl t = taskRepository.findByIdReadOnly(taskId);
        if (t == null) {
            throw new IllegalStateException("01.913.090 Task #" + taskId + " not found");
        }
        return t.getTaskParamsYaml().task.taskContextId;
    }

    /** 076 Phase 7: the id of the task-state record of the segment holding Task {@code taskId}. */
    private Long taskStateIdOfTask(Long execContextId, Long taskId) {
        final ExecContextSegment s = findSegmentOfCtx(execContextId, ctxOf(taskId));
        if (s == null) {
            throw new IllegalStateException("01.913.170 Task #" + taskId + " is in no segment, ExecContext #" + execContextId);
        }
        return partTxService.taskState(s.id).id;
    }
}
