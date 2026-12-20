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
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import org.jspecify.annotations.Nullable;

import java.util.*;

/**
 * Segment params of a cloned ExecContext (041-EXEC-CONTEXT-SEGMENTS-PLAN, Phase 13, decision 15). Pure; the source params
 * are never modified - every result is a new object.
 *
 * <p>The remap rules are the ones the whole-ExecContext records' clone rewrite used: a Task id or Variable id present in
 * its map is replaced, an id absent from it stays as it is. Two differences from that rewrite, both on purpose: every
 * variable-state entry carries the clone's ExecContext id (the record rewrite kept the source's), and tags are kept (the
 * record's DOT rewrite dropped them).
 *
 * <p>072 Phase 4: a Task entry keeps its {@code ref} and {@code anchor} - an anchor is the same in every copy, and an entry
 * that is a reference in the source names a Task outside the source's records, so it is in no map and stays a reference.
 *
 * <p>072 Phase 11: {@link #reference} - the params of a copy BY REFERENCE: no id changes but the ExecContext-level input
 * Variables the copy owns, every Task entry a reference.
 *
 * <p>072 Phase 12: {@link #materialized} - the params after some references of the ExecContext became real.
 *
 * <p>076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phases 4 - 6: a segment's content is its {@link SegmentContent} - the lines of
 * its graph record, the states and registered lines of its task-state record, the entries of its variable-state record,
 * the tries of the segment record. A line's {@code registered} flag below is its ctx in {@code registeredLines}; a line
 * keeps its ctx in every copy, so the set is copied as it is.
 */
public final class SegmentClone {

    private SegmentClone() {
    }

    /** {@code id} through {@code map}, or {@code id} itself when the map has no entry for it. */
    public static Long remapped(Long id, Map<Long, Long> map) {
        return map.getOrDefault(id, id);
    }

    /**
     * A copy of {@code source} for the clone: lines (ctx, fork, Tasks with their tags, the {@code registered} flag),
     * states and tries keyed by the new Task ids, variable-state entries with new Task and Variable ids and
     * {@code newExecContextId}.
     */
    public static SegmentContent remap(SegmentContent source, Map<Long, Long> taskIdMap,
                                       Map<Long, Long> variableIdMap, Long newExecContextId) {
        final SegmentContent target = SegmentContent.empty();
        for (ExecContextSegmentGraphParams.Line line : source.graph().lines) {
            final ExecContextSegmentGraphParams.Line copy = new ExecContextSegmentGraphParams.Line(line.ctx,
                    line.forkTaskId == null ? null : remapped(line.forkTaskId, taskIdMap));
            for (ExecContextSegmentGraphParams.Vertex v : line.tasks) {
                copy.tasks.add(new ExecContextSegmentGraphParams.Vertex(remapped(v.taskId, taskIdMap), v.tag, v.ref, v.anchor));
            }
            target.graph().lines.add(copy);
        }
        target.taskState().registeredLines.addAll(source.taskState().registeredLines);
        source.taskState().states.forEach((taskId, state) -> target.taskState().states.put(remapped(taskId, taskIdMap), state));
        // plan 078 Phase 0: the Tasks SKIPPED by their own `when`, under their new ids
        source.taskState().skippedByCondition.forEach(taskId -> target.taskState().skippedByCondition.add(remapped(taskId, taskIdMap)));
        source.triesWasMade().forEach((taskId, tries) -> target.triesWasMade().put(remapped(taskId, taskIdMap), tries));
        for (ExecContextApiData.VariableState e : source.variableState().variableStates) {
            target.variableState().variableStates.add(entry(e, taskIdMap, variableIdMap, newExecContextId));
        }
        return target;
    }

    /**
     * 072 Phase 11 - a copy of {@code source} by reference (072 decisions 2.1.1, 2.1.2): the same lines (ctx, fork, the
     * {@code registered} flag), the same Task ids with their tags and anchors, every Task entry marked {@code ref}; the same
     * states and tries. A variable-state entry keeps its Task id, its ExecContext id and its Variable ids (2.2.9) - the
     * owner's - but for the ExecContext-level input Variables the copy owns ({@code inputVariableIdMap}, 2.2.7): a Task of
     * the copy, and a copy of the copy, must read the copy's own inputs.
     */
    public static SegmentContent reference(SegmentContent source, Map<Long, Long> inputVariableIdMap) {
        final SegmentContent target = SegmentContent.empty();
        for (ExecContextSegmentGraphParams.Line line : source.graph().lines) {
            final ExecContextSegmentGraphParams.Line copy = new ExecContextSegmentGraphParams.Line(line.ctx, line.forkTaskId);
            for (ExecContextSegmentGraphParams.Vertex v : line.tasks) {
                copy.tasks.add(new ExecContextSegmentGraphParams.Vertex(v.taskId, v.tag, true, v.anchor));
            }
            target.graph().lines.add(copy);
        }
        target.taskState().registeredLines.addAll(source.taskState().registeredLines);
        target.taskState().states.putAll(source.taskState().states);
        target.taskState().skippedByCondition.addAll(source.taskState().skippedByCondition);
        target.triesWasMade().putAll(source.triesWasMade());
        for (ExecContextApiData.VariableState e : source.variableState().variableStates) {
            target.variableState().variableStates.add(referenceEntry(e, inputVariableIdMap));
        }
        return target;
    }

    /**
     * 072 Phase 12 - {@code source} after the reference Tasks {@code taskIdMap} names became real in {@code execContextId}
     * (§ 3 "Becoming real"): every Task id, fork, state key and tries key through {@code taskIdMap}; an entry whose Task
     * was renamed is no longer a reference (its anchor stays); a variable-state entry of a renamed Task carries
     * {@code execContextId}; every Variable id of every entry through {@code variableIdMap} - the renamed Tasks' outputs,
     * which other Tasks read too. Ids absent from a map stay as they are; the source is not modified.
     */
    public static SegmentContent materialized(SegmentContent source, Map<Long, Long> taskIdMap,
                                              Map<Long, Long> variableIdMap, Long execContextId) {
        final SegmentContent target = SegmentContent.empty();
        for (ExecContextSegmentGraphParams.Line line : source.graph().lines) {
            final ExecContextSegmentGraphParams.Line copy = new ExecContextSegmentGraphParams.Line(line.ctx,
                    line.forkTaskId == null ? null : remapped(line.forkTaskId, taskIdMap));
            for (ExecContextSegmentGraphParams.Vertex v : line.tasks) {
                final boolean renamed = taskIdMap.containsKey(v.taskId);
                copy.tasks.add(new ExecContextSegmentGraphParams.Vertex(remapped(v.taskId, taskIdMap), v.tag, !renamed && v.ref, v.anchor));
            }
            target.graph().lines.add(copy);
        }
        target.taskState().registeredLines.addAll(source.taskState().registeredLines);
        source.taskState().states.forEach((taskId, state) -> target.taskState().states.put(remapped(taskId, taskIdMap), state));
        source.taskState().skippedByCondition.forEach(taskId -> target.taskState().skippedByCondition.add(remapped(taskId, taskIdMap)));
        source.triesWasMade().forEach((taskId, tries) -> target.triesWasMade().put(remapped(taskId, taskIdMap), tries));
        for (ExecContextApiData.VariableState e : source.variableState().variableStates) {
            final boolean renamed = e.taskId != null && taskIdMap.containsKey(e.taskId);
            final ExecContextApiData.VariableState c = referenceEntry(e, variableIdMap);
            if (renamed) {
                c.taskId = taskIdMap.get(e.taskId);
                c.execContextId = execContextId;
            }
            target.variableState().variableStates.add(c);
        }
        return target;
    }

    /**
     * 072 Phase 11 - the Variable ids an input of the entries refers to and no entry lists as an output: the candidates
     * for the ExecContext-level inputs (2.2.7). A splitter's dynamic Variable is one too - it is read by its line's Tasks
     * and declared by no output - so the caller keeps only those of the top-level context.
     */
    public static Set<Long> inputOnlyVariableIds(Collection<ExecContextApiData.VariableState> entries) {
        final Set<Long> inputs = new TreeSet<>();
        final Set<Long> outputs = new TreeSet<>();
        for (ExecContextApiData.VariableState e : entries) {
            addIds(e.inputs, inputs);
            addIds(e.outputs, outputs);
        }
        inputs.removeAll(outputs);
        return inputs;
    }

    /** Every Variable id an input or output of the entries refers to - what the clone copies (decision 15: as today). */
    public static Set<Long> referencedVariableIds(Collection<ExecContextApiData.VariableState> entries) {
        final Set<Long> ids = new TreeSet<>();
        for (ExecContextApiData.VariableState e : entries) {
            addIds(e.inputs, ids);
            addIds(e.outputs, ids);
        }
        return ids;
    }

    private static void addIds(@Nullable List<ExecContextApiData.VariableInfo> infos, Set<Long> ids) {
        if (infos == null) {
            return;
        }
        for (ExecContextApiData.VariableInfo vi : infos) {
            if (vi.id != null) {
                ids.add(vi.id);
            }
        }
    }

    private static ExecContextApiData.VariableState entry(ExecContextApiData.VariableState e, Map<Long, Long> taskIdMap,
                                                          Map<Long, Long> variableIdMap, Long newExecContextId) {
        final ExecContextApiData.VariableState c = new ExecContextApiData.VariableState();
        c.taskId = e.taskId == null ? null : remapped(e.taskId, taskIdMap);
        c.processorId = e.processorId;
        c.execContextId = newExecContextId;
        c.taskContextId = e.taskContextId;
        c.process = e.process;
        c.functionCode = e.functionCode;
        c.inputs = infos(e.inputs, variableIdMap);
        c.outputs = infos(e.outputs, variableIdMap);
        return c;
    }

    /** 072 Phase 11 - {@link #entry} of a copy by reference: the owner's Task id and ExecContext id kept. */
    private static ExecContextApiData.VariableState referenceEntry(ExecContextApiData.VariableState e, Map<Long, Long> inputVariableIdMap) {
        final ExecContextApiData.VariableState c = new ExecContextApiData.VariableState();
        c.taskId = e.taskId;
        c.processorId = e.processorId;
        c.execContextId = e.execContextId;
        c.taskContextId = e.taskContextId;
        c.process = e.process;
        c.functionCode = e.functionCode;
        c.inputs = infos(e.inputs, inputVariableIdMap);
        c.outputs = infos(e.outputs, inputVariableIdMap);
        return c;
    }

    @Nullable
    private static List<ExecContextApiData.VariableInfo> infos(@Nullable List<ExecContextApiData.VariableInfo> source,
                                                               Map<Long, Long> variableIdMap) {
        if (source == null) {
            return null;
        }
        final List<ExecContextApiData.VariableInfo> out = new ArrayList<>(source.size());
        for (ExecContextApiData.VariableInfo vi : source) {
            final ExecContextApiData.VariableInfo c = new ExecContextApiData.VariableInfo(
                    vi.id == null ? null : remapped(vi.id, variableIdMap), vi.name, vi.context, vi.ext);
            c.inited = vi.inited;
            c.nullified = vi.nullified;
            out.add(c);
        }
        return out;
    }
}
