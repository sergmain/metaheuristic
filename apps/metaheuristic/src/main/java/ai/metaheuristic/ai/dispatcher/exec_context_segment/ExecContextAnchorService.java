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
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.yaml.exec_context_segment.ExecContextSegmentParams;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * Resolves anchors of an ExecContext (072-EC-REFERENCE-CLONE-AND-ANCHORS-PLAN, Phase 4): an anchor names the entry of
 * one line that carries the anchor's name, and resolving it reads only the segment owning that line. The entry may be
 * a reference or a real Task - resolution gives the Task id the entry holds in this ExecContext.
 *
 * <p>Reads only; no transaction is needed.
 *
 * <p>Error code prefix: {@code 01.963.} (unique to this class).
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class ExecContextAnchorService {

    private final ExecContextSegmentTxService segmentTxService;
    private final TaskRepository taskRepository;

    /** The Task id {@code anchor} resolves to in {@code execContextId}; null when no entry of its line carries it. */
    @Nullable
    public Long resolveTaskId(Long execContextId, ExecContextAnchor anchor) {
        final ExecContextSegment seg = segmentTxService.findSegmentOfCtx(execContextId, anchor.lineCtxId());
        if (seg == null) {
            return null;
        }
        return resolveTaskId(seg.getExecContextSegmentParams(), anchor);
    }

    /** {@link #resolveTaskId(Long, ExecContextAnchor)}, failing when the anchor resolves to nothing. */
    public Long requireTaskId(Long execContextId, ExecContextAnchor anchor) {
        final Long taskId = resolveTaskId(execContextId, anchor);
        if (taskId == null) {
            throw new IllegalStateException("01.963.020 anchor " + anchor.asText() + " resolves to no Task in ExecContext #" + execContextId);
        }
        return taskId;
    }

    /**
     * The anchor carried by the entry of {@code taskId} at {@code ctx} - the ctx of the Task's line; null when the entry
     * carries none.
     */
    @Nullable
    public ExecContextAnchor anchorOf(Long execContextId, Long taskId, String ctx) {
        final ExecContextSegment seg = segmentTxService.findSegmentOfCtx(execContextId, ctx);
        if (seg == null) {
            return null;
        }
        return anchorOf(seg.getExecContextSegmentParams(), taskId, ctx);
    }

    /** {@link #anchorOf(Long, Long, String)} with the ctx read from the Task record. */
    @Nullable
    public ExecContextAnchor anchorOf(Long execContextId, Long taskId) {
        final TaskImpl t = taskRepository.findByIdReadOnly(taskId);
        if (t == null) {
            throw new IllegalStateException("01.963.040 Task #" + taskId + " not found, ExecContext #" + execContextId);
        }
        return anchorOf(execContextId, taskId, t.getTaskParamsYaml().task.taskContextId);
    }

    /** The entry of the line {@code anchor.lineCtxId()} in {@code params} carrying {@code anchor.name()}; null when none. */
    @Nullable
    public static Long resolveTaskId(ExecContextSegmentParams params, ExecContextAnchor anchor) {
        for (ExecContextSegmentParams.Line line : params.lines) {
            if (!anchor.lineCtxId().equals(line.ctx)) {
                continue;
            }
            for (ExecContextSegmentParams.Vertex v : line.tasks) {
                if (anchor.name().equals(v.anchor)) {
                    return v.taskId;
                }
            }
            return null;
        }
        return null;
    }

    /** The anchor of the entry of {@code taskId} in the line {@code ctx} of {@code params}; null when it carries none. */
    @Nullable
    public static ExecContextAnchor anchorOf(ExecContextSegmentParams params, Long taskId, String ctx) {
        for (ExecContextSegmentParams.Line line : params.lines) {
            if (!ctx.equals(line.ctx)) {
                continue;
            }
            for (ExecContextSegmentParams.Vertex v : line.tasks) {
                if (taskId.equals(v.taskId)) {
                    return v.anchor == null ? null : new ExecContextAnchor(ctx, v.anchor);
                }
            }
            return null;
        }
        return null;
    }
}
