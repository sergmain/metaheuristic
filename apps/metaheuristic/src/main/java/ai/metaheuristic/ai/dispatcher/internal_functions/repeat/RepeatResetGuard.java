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

package ai.metaheuristic.ai.dispatcher.internal_functions.repeat;

import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.CommonConsts;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * DSL v4 (plan 078 Phase 2, decision 7): a reset that reaches a round of a repeated graft which has a later round is
 * refused. A reset walks the descendants; the next round is forked from the graft's target, not from the round before it,
 * so the walk wouldn't reach it - and the re-run round's gate would lay its next round a second time. A reset inside the
 * last round is allowed: the round runs again, and its gate evaluates {@code until} again.
 *
 * <p>A round has a later round when its line ctx is the {@link CommonConsts#REPEAT_PREVIOUS_VARIABLE} of some round. The
 * check reads those variables, then the reset Task and its descendants (the line graph, as a reset reads it); a Task is
 * loaded only when its ctx is such a round.
 *
 * <p>Error code prefix: {@code 01.836.} (shared with {@link RepeatFunction}).
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class RepeatResetGuard {

    private final ExecContextSegmentReadService segmentReadService;
    private final TaskRepository taskRepository;
    private final VariableRepository variableRepository;
    private final VariableTxService variableTxService;

    /** Throws {@link IllegalStateException} (01.836.300) when the reset of {@code taskId} reaches a round with a later round. */
    public void checkReset(Long execContextId, Long taskId) {
        final Set<String> roundsWithALaterRound = variableRepository.findByExecContextIdAndNames(
                        execContextId, List.of(CommonConsts.REPEAT_PREVIOUS_VARIABLE)).stream()
                .filter(v -> v.inited && !v.nullified)
                .map(v -> variableTxService.getVariableDataAsString(v.id).strip())
                .collect(Collectors.toSet());
        if (roundsWithALaterRound.isEmpty()) {
            return;
        }
        final List<Long> candidates = new ArrayList<>();
        final TaskImpl resetTask = taskRepository.findByIdReadOnly(taskId);
        if (resetTask != null && roundsWithALaterRound.contains(resetTask.getTaskParamsYaml().task.taskContextId)) {
            candidates.add(taskId);
        }
        for (ExecContextData.TaskVertex v : segmentReadService.lineGraph(execContextId).descendants(taskId)) {
            if (roundsWithALaterRound.contains(v.taskContextId)) {
                candidates.add(v.taskId);
            }
        }
        for (Long id : candidates) {
            final TaskImpl t = taskRepository.findByIdReadOnly(id);
            if (t == null) {
                continue;
            }
            final String processCode = t.getTaskParamsYaml().task.processCode;
            if (ExecContextParams.graftCodeOfRepeatGate(processCode) != null) {
                throw new IllegalStateException("01.836.300 Task #" + taskId + " of ExecContext #" + execContextId
                        + " can't be reset: the reset reaches the round at ctx " + t.getTaskParamsYaml().task.taskContextId
                        + " of graft " + ExecContextParams.graftCodeOfRepeatGate(processCode)
                        + ", which has a later round - only a Task of a repeat's last round, or below the repeat, can be reset");
            }
        }
    }
}
