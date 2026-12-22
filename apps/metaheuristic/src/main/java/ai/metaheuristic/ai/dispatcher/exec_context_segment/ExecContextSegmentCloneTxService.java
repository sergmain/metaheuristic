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
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextJoinRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextSegmentRepository;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentParams;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * Writes the segment and join records of a cloned ExecContext (041-EXEC-CONTEXT-SEGMENTS-PLAN, Phase 13, decision 15).
 * Each call is its own transaction (decision 3: no transaction spans all segments of an ExecContext): one segment per
 * {@link #copySegment}, one page of join records per {@link #copyJoins}.
 *
 * <p>A copied segment gets a newly allocated id ({@link ExecContextSegmentIdService}), the source's {@code LINE_CTX_ID}
 * (Tasks keep their ctx in a clone), the fork through the Task id map, params through {@link SegmentClone#remap}, and a
 * {@code STRUCTURE_HASH} recomputed from the copied structure. A copied join record keeps its counts and closed flag
 * under the remapped join Task.
 *
 * <p>072 Phase 11: {@link #copySegmentByReference} - a segment of a copy by reference ({@link SegmentClone#reference}).
 * A copy by reference copies its join records with an empty Task id map: they keep the owner's join Task ids.
 *
 * <p>072 Phase 15: {@code copySegment} is removed with the copying clone - {@link #copySegmentByReference} is the copy.
 *
 * <p>076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 3: a copied segment gets its own three part records, copied from the
 * source segment's ({@link ExecContextSegmentPartTxService}).
 *
 * <p>Error code prefix: {@code 01.920.} (unique to this class).
 */
@Service
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class ExecContextSegmentCloneTxService {

    private final ExecContextSegmentRepository segmentRepository;
    private final ExecContextJoinRepository joinRepository;
    private final ExecContextSegmentIdService idService;
    private final ExecContextSegmentPartTxService partTxService;

    // 072 Phase 15: removed with the copying clone - copySegment(Long, Long, Map, Map): "Copies source segment
    //   sourceSegmentId into ExecContext newExecContextId; returns the new segment's id." (01.920.010 retired)

    /**
     * 072 Phase 11 - copies source segment {@code sourceSegmentId} into ExecContext {@code newExecContextId} by reference:
     * the source's {@code LINE_CTX_ID} and fork, params through {@link SegmentClone#reference}; returns the new segment's
     * id. The structure hash is recomputed - it ignores {@code ref} and the ids did not change, so it equals the source's.
     */
    @Transactional
    public Long copySegmentByReference(Long sourceSegmentId, Long newExecContextId, Map<Long, Long> inputVariableIdMap) {
        TxUtils.checkTxExists();
        final ExecContextSegment source = segmentRepository.findById(sourceSegmentId).orElseThrow(
                () -> new IllegalStateException("01.920.020 segment #" + sourceSegmentId + " not found"));
        final ExecContextSegment target = new ExecContextSegment();
        target.id = idService.allocate();
        target.execContextId = newExecContextId;
        target.lineCtxId = source.lineCtxId;
        target.forkTaskId = source.forkTaskId;
        target.createdOn = System.currentTimeMillis();
        // 076 Phases 4 - 6: the source's content is read from its part records; the copy's tries go to its segment record,
        // the rest to its own part records (created by this transaction, so they need no lock - decision 2.1.12)
        final SegmentContent c = SegmentClone.reference(partTxService.content(source), inputVariableIdMap);
        final ExecContextSegmentParams p = new ExecContextSegmentParams();
        p.triesWasMade.putAll(c.triesWasMade());
        target.updateParams(p);
        // 076 Phase 9: the hash goes to the copy's graph record only - the segment record has no STRUCTURE_HASH
        final String structureHash = SegmentStructureHash.structureHash(SegmentParamsConverter.segment(target.lineCtxId, target.forkTaskId, c.graph()));
        segmentRepository.save(target);
        // 076 Phase 3: the copy's part records, from the source's; the data still lives in the segment's params
        partTxService.createParts(target, c.graph(), structureHash, c.taskState(), c.variableState());
        return target.id;
    }

    /** Copies the join records {@code sourceJoinIds} (one page) into ExecContext {@code newExecContextId}. */
    @Transactional
    public void copyJoins(List<Long> sourceJoinIds, Long newExecContextId, Map<Long, Long> taskIdMap) {
        TxUtils.checkTxExists();
        for (ExecContextJoin source : joinRepository.findAllById(sourceJoinIds)) {
            final ExecContextJoin target = new ExecContextJoin();
            target.execContextId = newExecContextId;
            target.joinTaskId = SegmentClone.remapped(source.joinTaskId, taskIdMap);
            target.linesRegistered = source.linesRegistered;
            target.linesFinished = source.linesFinished;
            target.linesDead = source.linesDead;
            target.closed = source.closed;
            target.createdOn = System.currentTimeMillis();
            joinRepository.save(target);
        }
    }
}
