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

import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegment;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentGraph;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.function.Predicate;

/**
 * Writes anchors into an existing ExecContext (072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN, Phase 7): the one-time
 * migration of data written before DSL v3. New ExecContexts get their anchors from their SourceCode as Tasks are
 * produced; this is for ExecContexts that exist already.
 *
 * <p>Neither write is structure: a segment's {@code STRUCTURE_HASH} stays as it is.
 *
 * <p>076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 4: an anchor is written on the entry in the segment's graph record.
 *
 * <p>Error code prefix: {@code 01.964.} (unique to this class).
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class ExecContextAnchorTxService {

    private final ExecContextSegmentTxService segmentTxService;
    private final ExecContextSegmentRepository segmentRepository;
    private final ExecContextCache execContextCache;
    private final ExecContextRepository execContextRepository;
    private final ExecContextSegmentPartTxService partTxService;

    /**
     * Puts anchor {@code name} on the entry of {@code taskId} in the line {@code ctx}. Returns false when the entry already
     * carries it; an entry carrying another anchor is refused ({@code 01.964.030}).
     */
    @Transactional
    public boolean markAnchor(Long execContextId, Long taskId, String ctx, String name) {
        TxUtils.checkTxExists();
        final ExecContextSegment seg = segmentTxService.findSegmentOfCtx(execContextId, ctx);
        if (seg == null) {
            throw new IllegalStateException("01.964.010 no segment owns ctx " + ctx + ", ExecContext #" + execContextId);
        }
        final ExecContextSegmentGraph graph = partTxService.graph(seg.id);
        final ExecContextSegmentGraphParams p = graph.getExecContextSegmentGraphParams();
        for (ExecContextSegmentGraphParams.Line line : p.lines) {
            if (!ctx.equals(line.ctx)) {
                continue;
            }
            for (ExecContextSegmentGraphParams.Vertex v : line.tasks) {
                if (!taskId.equals(v.taskId)) {
                    continue;
                }
                if (name.equals(v.anchor)) {
                    return false;
                }
                if (v.anchor != null) {
                    throw new IllegalStateException("01.964.030 Task #" + taskId + " at ctx " + ctx + " of ExecContext #" + execContextId
                            + " carries anchor '" + v.anchor + "', not '" + name + "'");
                }
                v.anchor = name;
                // not structure: the stored hash is kept as it is
                // 076 Phase 4: the graph record is written; saveGraph recomputes the hash, which ignores anchors
                partTxService.saveGraph(seg, graph, p);
                return true;
            }
        }
        throw new IllegalStateException("01.964.020 no entry of Task #" + taskId + " in the line " + ctx + " of ExecContext #" + execContextId);
    }

    /**
     * Sets {@code Process.anchor = name} on every process of the ExecContext's params - top level and group bodies - that
     * {@code which} selects and that carries no anchor yet, so a graft into a copy of this ExecContext writes the anchor
     * too. Returns how many processes were changed. A selected process carrying another anchor is refused
     * ({@code 01.964.050}).
     *
     * <p>The ExecContext lock is not taken (it cannot be inside a transaction): the caller guarantees nothing runs the
     * ExecContext - the migration's precondition is that no ExecContext of the project is STARTED - so the record is
     * saved through the repository.
     */
    @Transactional
    public int markProcessAnchors(Long execContextId, Predicate<ExecContextParams.Process> which, String name) {
        TxUtils.checkTxExists();
        final ExecContextImpl ec = execContextCache.findById(execContextId);
        if (ec == null) {
            throw new IllegalStateException("01.964.040 ExecContext #" + execContextId + " not found");
        }
        final ExecContextParams params = ec.getExecContextParamsYaml();
        int changed = mark(params.processes, which, name, execContextId);
        for (ExecContextParams.Group g : params.groups) {
            changed += mark(g.body, which, name, execContextId);
        }
        if (changed > 0) {
            ec.updateParams(params);
            execContextRepository.save(ec);
        }
        return changed;
    }

    private static int mark(java.util.List<ExecContextParams.Process> processes, Predicate<ExecContextParams.Process> which,
                            String name, Long execContextId) {
        int changed = 0;
        for (ExecContextParams.Process p : processes) {
            if (!which.test(p)) {
                continue;
            }
            if (Objects.equals(name, p.anchor)) {
                continue;
            }
            if (p.anchor != null) {
                throw new IllegalStateException("01.964.050 process '" + p.processCode + "' of ExecContext #" + execContextId
                        + " carries anchor '" + p.anchor + "', not '" + name + "'");
            }
            p.anchor = name;
            changed++;
        }
        return changed;
    }
}
