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
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentVariableState;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentGraphRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentVariableStateRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.commons.utils.ContextUtils;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN Phase 13 - readers through the ExecContext's entries (decision 2.1.3: reading a
 * reference needs no real Task). In a copy by reference a Variable its Tasks read may be a record of another ExecContext:
 * the copy has no row of it, only the variable-state entries of its segments name it. {@link #referencedVariable} answers
 * that name at one context.
 *
 * <p>An ExecContext with no reference entry is answered at once: {@link #hasReferences} is computed once per
 * ExecContext and cached. References are made only by a copy by reference, which marks its copy
 * ({@link #markHasReferences}) right after its segments are written; becoming real never adds one, so a cached answer
 * stays true or turns stale-true (costing a read, never a wrong answer).
 *
 * <p>076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phases 4, 6: reference entries are read from the graph records, variable-state
 * entries from the variable-state records.
 *
 * <p>Error code prefix: {@code 01.966.} (unique to this class).
 */
@Service
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class ExecContextReferenceReadService {

    private final ExecContextSegmentRepository segmentRepository;
    private final VariableRepository variableRepository;
    private final ExecContextSegmentGraphRepository graphRepository;
    private final ExecContextSegmentVariableStateRepository variableStateRepository;
    private final ExecContextSegmentPartTxService partTxService;

    private final Map<Long, Boolean> hasReferences = new ConcurrentHashMap<>();

    /** Whether a segment entry of {@code execContextId} is a reference; cached per ExecContext. */
    public boolean hasReferences(Long execContextId) {
        final Boolean cached = hasReferences.get(execContextId);
        if (cached != null) {
            return cached;
        }
        // the scan reads the DB, so it runs outside the map (computeIfAbsent would hold the bin lock for the read);
        // putIfAbsent keeps a TRUE a concurrent markHasReferences put meanwhile
        final boolean scanned = scan(execContextId);
        final Boolean prev = hasReferences.putIfAbsent(execContextId, scanned);
        return prev != null ? prev : scanned;
    }

    /** A copy by reference has references from the moment its segments are written. */
    public void markHasReferences(Long execContextId) {
        hasReferences.put(execContextId, Boolean.TRUE);
    }

    /** The Task ids of the reference entries of {@code execContextId}; empty at once when it has none. */
    public Set<Long> referenceTaskIds(Long execContextId) {
        if (!hasReferences(execContextId)) {
            return Set.of();
        }
        final Set<Long> ids = new HashSet<>();
        for (ExecContextSegmentGraph g : graphs(execContextId)) {
            for (ExecContextSegmentGraphParams.Line line : g.getExecContextSegmentGraphParams().lines) {
                for (ExecContextSegmentGraphParams.Vertex v : line.tasks) {
                    if (v.ref) {
                        ids.add(v.taskId);
                    }
                }
            }
        }
        return ids;
    }

    private boolean scan(Long execContextId) {
        for (ExecContextSegmentGraph g : graphs(execContextId)) {
            for (ExecContextSegmentGraphParams.Line line : g.getExecContextSegmentGraphParams().lines) {
                for (ExecContextSegmentGraphParams.Vertex v : line.tasks) {
                    if (v.ref) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** 076 Phase 4: every graph record of the ExecContext. */
    private Iterable<ExecContextSegmentGraph> graphs(Long execContextId) {
        return graphRepository.findAllById(graphRepository.findIdsPageByExecContextId(Pageable.unpaged(), execContextId));
    }

    /**
     * The Variable named {@code name} that lives at exactly {@code taskContextId}, as the variable-state entries of
     * {@code execContextId} at that context name it - an output of a Task there, or an input (a splitter's dynamic
     * Variable, which no output lists). Null when {@code execContextId} has no reference, or no such entry names one.
     * The record may be another ExecContext's: that is the point.
     */
    @Nullable
    public Variable referencedVariable(Long execContextId, String name, String taskContextId) {
        if (!hasReferences(execContextId)) {
            return null;
        }
        final ExecContextSegment s = segmentOfCtx(execContextId, taskContextId);
        if (s == null) {
            return null;
        }
        final Set<Long> ids = new LinkedHashSet<>();
        // 076 Phase 6: from the segment's variable-state record
        for (ExecContextApiData.VariableState e : partTxService.variableState(s.id).getExecContextSegmentVariableStateParams().variableStates) {
            if (taskContextId.equals(e.taskContextId)) {
                addIds(e.outputs, name, ids);
                addIds(e.inputs, name, ids);
            }
        }
        if (ids.isEmpty()) {
            return null;
        }
        for (Variable v : variableRepository.findAllById(ids)) {
            if (name.equals(v.name) && taskContextId.equals(v.taskContextId)) {
                return v;
            }
        }
        return null;
    }

    /**
     * The Variables named one of {@code names} that the variable-state entries of {@code execContextId} name at any context
     * (outputs and inputs) and that are another ExecContext's records - what a copy by reference reads besides its own.
     * Only what an entry names: a record of the source no entry names (a splitter's second write of a dynamic Variable)
     * is not read through the copy. Empty at once when {@code execContextId} has no reference.
     */
    public List<Variable> referencedVariables(Long execContextId, Collection<String> names) {
        if (names.isEmpty()) {
            return List.of();
        }
        return referencedVariables(execContextId, names::contains);
    }

    private List<Variable> referencedVariables(Long execContextId, java.util.function.Predicate<String> named) {
        if (!hasReferences(execContextId)) {
            return List.of();
        }
        final Set<Long> ids = new LinkedHashSet<>();
        // 076 Phase 6: every variable-state record of the ExecContext
        for (ExecContextSegmentVariableState vs : variableStateRepository.findAllById(
                variableStateRepository.findIdsPageByExecContextId(Pageable.unpaged(), execContextId))) {
            for (ExecContextApiData.VariableState e : vs.getExecContextSegmentVariableStateParams().variableStates) {
                addIds(e.outputs, named, ids);
                addIds(e.inputs, named, ids);
            }
        }
        if (ids.isEmpty()) {
            return List.of();
        }
        final List<Variable> out = new ArrayList<>();
        for (Variable v : variableRepository.findAllById(ids)) {
            if (!execContextId.equals(v.execContextId)) {
                out.add(v);
            }
        }
        return out;
    }

    private static void addIds(@Nullable List<ExecContextApiData.VariableInfo> infos, String name, Set<Long> ids) {
        addIds(infos, name::equals, ids);
    }

    private static void addIds(@Nullable List<ExecContextApiData.VariableInfo> infos, java.util.function.Predicate<String> named, Set<Long> ids) {
        if (infos == null) {
            return;
        }
        for (ExecContextApiData.VariableInfo vi : infos) {
            if (vi.id != null && vi.name != null && named.test(vi.name)) {
                ids.add(vi.id);
            }
        }
    }

    /** The segment owning {@code ctx}: the nearest segment start walking the ctx up (as ExecContextSegmentTxService does). */
    @Nullable
    private ExecContextSegment segmentOfCtx(Long execContextId, String ctx) {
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
}
