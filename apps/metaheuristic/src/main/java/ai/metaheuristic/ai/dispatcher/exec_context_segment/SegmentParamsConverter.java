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
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentParams;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Between the stored params of a segment record ({@link ExecContextSegmentParams}) and the algebra's immutable lines
 * (041-EXEC-CONTEXT-SEGMENTS-PLAN). Only the structure crosses: task states and variable-state entries stay in the params.
 *
 * <p>076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 4: the structure lives in the segment's graph record
 * ({@link ExecContextSegmentGraphParams}); the overloads over it are what production reads and writes.
 *
 * <p>076 Phase 9: {@link ExecContextSegmentParams} keeps only the tries, so the overloads over it - {@code lines},
 * {@code segment} and {@code params} - left this class; the graph overloads are the only ones (01.912.020 is retired).
 *
 * <p>Error code prefix: {@code 01.912.} (unique to this class).
 */
public final class SegmentParamsConverter {

    private SegmentParamsConverter() {
    }

    /** 076 Phase 4: the lines stored in a graph record's {@code params}, in stored order. */
    public static List<SegmentData.Line> lines(ExecContextSegmentGraphParams params) {
        final List<SegmentData.Line> lines = new ArrayList<>(params.lines.size());
        for (ExecContextSegmentGraphParams.Line l : params.lines) {
            if (l.tasks.isEmpty()) {
                throw new IllegalStateException("01.912.030 stored line " + l.ctx + " has no Task");
            }
            lines.add(new SegmentData.Line(l.ctx, l.forkTaskId,
                    l.tasks.stream().map(v -> new SegmentData.Vertex(v.taskId, v.tag)).toList()));
        }
        return lines;
    }

    /** 076 Phase 4: a segment of the algebra from a segment record's columns and its graph record's params. */
    public static SegmentData.Segment segment(String lineCtxId, @Nullable Long forkTaskId, ExecContextSegmentGraphParams params) {
        return new SegmentData.Segment(lineCtxId, forkTaskId, lines(params));
    }

    /** 076 Phase 4: graph params holding the structure of {@code lines}. */
    public static ExecContextSegmentGraphParams graphParams(Collection<SegmentData.Line> lines) {
        final ExecContextSegmentGraphParams p = new ExecContextSegmentGraphParams();
        for (SegmentData.Line line : lines) {
            final ExecContextSegmentGraphParams.Line l = new ExecContextSegmentGraphParams.Line(line.ctx(), line.forkTaskId());
            for (SegmentData.Vertex v : line.tasks()) {
                l.tasks.add(new ExecContextSegmentGraphParams.Vertex(v.taskId(), v.tag()));
            }
            p.lines.add(l);
        }
        return p;
    }
}
