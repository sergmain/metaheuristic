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

/**
 * The part records of ExecContext segments (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 3): every segment has exactly one
 * graph, one task-state and one variable-state record (decision 2.2.2), created in the transaction that creates the
 * segment, copied with it and deleted with it. This is the one place the three records are created, copied and deleted.
 * Records created by the current transaction need no lock (decision 2.1.12): no other thread can know their ids before
 * commit.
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

        return new Parts(graphRepository.save(g), taskStateRepository.save(t), variableStateRepository.save(v));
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
