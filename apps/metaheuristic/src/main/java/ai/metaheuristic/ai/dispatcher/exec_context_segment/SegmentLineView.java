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
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentGraphParams;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.function.Function;

/**
 * The lines of one ExecContext, loaded on demand (041-EXEC-CONTEXT-SEGMENTS-PLAN, Phases 9 and 10): a Task's line comes
 * from the segment owning its ctx, the lines a Task forks from its own segment and from the segments whose start line
 * forks from it. Nothing else of the ExecContext is read. One view serves one call; it caches what it has read.
 *
 * <p>Storage access is passed in as functions, so the view carries no Spring dependency.
 *
 * <p>076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN, Phase 4: a segment is still found through {@code MH_EXEC_CONTEXT_SEGMENT}; its
 * lines are read from its graph record ({@code graphOfSegment}, by the segment's id).
 *
 * <p>Error code prefix: {@code 01.918.} (unique to this class).
 */
public final class SegmentLineView {

    private final Long execContextId;
    private final Function<String, @Nullable ExecContextSegment> segmentOfCtx;
    private final Function<Long, ExecContextSegmentGraph> graphOfSegment;
    private final Function<Long, String> ctxOfTask;
    private final Function<Long, List<ExecContextSegment>> segmentsForkedFrom;

    private final Map<Long, String> ctxHint = new HashMap<>();
    private final Map<Long, ExecContextSegment> segmentOfTask = new HashMap<>();
    private final Map<Long, SegmentData.Line> lineOfTask = new HashMap<>();
    private final Map<Long, List<SegmentData.Line>> linesOfSegment = new HashMap<>();
    private final Map<String, ExecContextSegment> segmentOfLine = new HashMap<>();
    private final Map<Long, ExecContextSegmentGraph> graphOfSegmentId = new HashMap<>();

    /**
     * @param segmentOfCtx       the segment owning a ctx (the nearest segment start up the ctx); null when there is none
     * @param graphOfSegment     076 Phase 4: the graph record of a segment, by the segment's id
     * @param ctxOfTask          the ctx of a Task, read from the Task
     * @param segmentsForkedFrom the segments whose start line forks from a Task
     */
    public SegmentLineView(Long execContextId, Function<String, @Nullable ExecContextSegment> segmentOfCtx,
                           Function<Long, ExecContextSegmentGraph> graphOfSegment,
                           Function<Long, String> ctxOfTask, Function<Long, List<ExecContextSegment>> segmentsForkedFrom) {
        this.execContextId = execContextId;
        this.segmentOfCtx = segmentOfCtx;
        this.graphOfSegment = graphOfSegment;
        this.ctxOfTask = ctxOfTask;
        this.segmentsForkedFrom = segmentsForkedFrom;
    }

    /** A known ctx of a Task, saving the read of the Task. */
    public void hint(Long taskId, String ctx) {
        ctxHint.put(taskId, ctx);
    }

    private void index(ExecContextSegment s) {
        if (linesOfSegment.containsKey(s.id)) {
            return;
        }
        // 076 Phase 4: the lines come from the segment's graph record
        final List<SegmentData.Line> lines = SegmentParamsConverter.lines(graphOf(s).getExecContextSegmentGraphParams());
        linesOfSegment.put(s.id, lines);
        for (SegmentData.Line l : lines) {
            segmentOfLine.put(l.ctx(), s);
            for (SegmentData.Vertex v : l.tasks()) {
                lineOfTask.put(v.taskId(), l);
                segmentOfTask.put(v.taskId(), s);
            }
        }
    }

    public SegmentData.Line lineOf(Long taskId) {
        final SegmentData.Line known = lineOfTask.get(taskId);
        if (known != null) {
            return known;
        }
        final String hint = ctxHint.get(taskId);
        final String ctx = hint != null ? hint : ctxOfTask.apply(taskId);
        final ExecContextSegment s = segmentOfCtx.apply(ctx);
        if (s == null) {
            throw new IllegalStateException("01.918.010 no segment owns ctx " + ctx + " of Task #" + taskId + ", ExecContext #" + execContextId);
        }
        index(s);
        final SegmentData.Line line = lineOfTask.get(taskId);
        if (line == null) {
            throw new IllegalStateException("01.918.020 Task #" + taskId + " (ctx " + ctx + ") is not in segment " + s.lineCtxId
                    + ", ExecContext #" + execContextId);
        }
        return line;
    }

    /** The segment holding a Task's line. */
    public ExecContextSegment segmentOf(Long taskId) {
        lineOf(taskId);
        return segmentOfTask.get(taskId);
    }

    /** The graph record of segment {@code s}, read once per view (076 Phase 4). */
    public ExecContextSegmentGraph graphOf(ExecContextSegment s) {
        return graphOfSegmentId.computeIfAbsent(s.id, graphOfSegment);
    }

    /**
     * The stored line with ctx {@code lineCtx} - its params, with the {@code registered} flag. The line must be loaded.
     * 076 Phase 4: the line of the segment's graph record; {@code registered} is task state now (decision 2.3.3).
     */
    public ExecContextSegmentGraphParams.Line paramsLine(String lineCtx) {
        final ExecContextSegment s = segmentOfLine.get(lineCtx);
        if (s == null) {
            throw new IllegalStateException("01.918.030 line " + lineCtx + " is not loaded, ExecContext #" + execContextId);
        }
        for (ExecContextSegmentGraphParams.Line l : graphOf(s).getExecContextSegmentGraphParams().lines) {
            if (lineCtx.equals(l.ctx)) {
                return l;
            }
        }
        throw new IllegalStateException("01.918.040 segment " + s.lineCtxId + " has no line " + lineCtx + ", ExecContext #" + execContextId);
    }

    /** The segment holding the line with ctx {@code lineCtx}. The line must be loaded. */
    public ExecContextSegment segmentOfLine(String lineCtx) {
        final ExecContextSegment s = segmentOfLine.get(lineCtx);
        if (s == null) {
            throw new IllegalStateException("01.918.050 line " + lineCtx + " is not loaded, ExecContext #" + execContextId);
        }
        return s;
    }

    /**
     * The line with ctx {@code lineCtx}, or null when no segment holds such a line (Phase 12). Reads only the segment
     * owning the ctx.
     */
    public SegmentData.@Nullable Line lineOfCtx(String lineCtx) {
        if (!segmentOfLine.containsKey(lineCtx)) {
            final ExecContextSegment s = segmentOfCtx.apply(lineCtx);
            if (s == null) {
                return null;
            }
            index(s);
        }
        final ExecContextSegment s = segmentOfLine.get(lineCtx);
        if (s == null) {
            return null;
        }
        for (SegmentData.Line l : linesOfSegment.get(s.id)) {
            if (lineCtx.equals(l.ctx())) {
                return l;
            }
        }
        return null;
    }

    /** A Task's vertex in its line - its tag. */
    public SegmentData.Vertex vertexOf(Long taskId) {
        final SegmentData.Line line = lineOf(taskId);
        return line.tasks().get(SegmentAlgebra.positionIn(line, taskId));
    }

    /** Lines forked from a Task: in its own segment (static sub-blocks) and segments starting at such a line. */
    public List<SegmentData.Line> linesForkedFrom(Long taskId) {
        lineOf(taskId);
        final List<ExecContextSegment> where = new ArrayList<>();
        where.add(segmentOfTask.get(taskId));
        for (ExecContextSegment s : segmentsForkedFrom.apply(taskId)) {
            index(s);
            where.add(s);
        }
        final Set<String> seen = new HashSet<>();
        final List<SegmentData.Line> out = new ArrayList<>();
        for (ExecContextSegment s : where) {
            for (SegmentData.Line l : linesOfSegment.get(s.id)) {
                if (taskId.equals(l.forkTaskId()) && seen.add(l.ctx())) {
                    out.add(l);
                }
            }
        }
        return out;
    }
}
