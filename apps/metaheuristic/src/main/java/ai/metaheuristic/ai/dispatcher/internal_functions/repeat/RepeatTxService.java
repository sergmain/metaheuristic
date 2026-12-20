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

import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.event.events.ChangeTaskStateToInitForChildrenTasksTxEvent;
import ai.metaheuristic.ai.dispatcher.exec_context_graph.ExecContextGraftService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentTxService;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.ai.exceptions.InternalFunctionException;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.CommonConsts;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.utils.MetaUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * DSL v4 (plan 078 Phase 2): lays the next round of a repeated graft - the transaction of the round's gate
 * ({@link RepeatFunction}).
 *
 * <p>Round n + 1 is grafted under the same target Task as round n, so its line is one more line forked from the target, and
 * its tail one more parent of the join after the target. Its inputs are read at round n's line ctx, where every one of
 * them is: a carried input - {@code carry (out -> in)} - takes round n's output {@code out}; any other group input takes
 * round n's binding of it, so it keeps its round-1 value; the per-line variable of an enclosing dynamic splitter, carried
 * into round 1 by the graft; and the round number. Round n + 1 also gets round n's line ctx
 * ({@link CommonConsts#REPEAT_PREVIOUS_VARIABLE}). Every value is read, none is written: a Variable is immutable, and a
 * group of a repeated graft has no input and output of one name (01.564.610).

 *
 * <p>Concurrency: the caller holds the gate Task's lock and the part-record locks of the production under the target
 * ({@code SegmentLocks}, {@code partRecordIdsOfProduction}) - the target's segment and the task-state record of the join's
 * segment, the join record included. The new line goes into a segment this transaction creates. The target's children
 * are moved to INIT after the commit, so the new head runs; the join stays PRE_INIT - the new tail is one of its parents.
 *
 * <p>Error code prefix: {@code 01.836.} (shared with {@link RepeatFunction}).
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class RepeatTxService {

    private final ExecContextGraftService execContextGraftService;
    private final ExecContextSegmentTxService segmentTxService;
    private final VariableTxService variableTxService;
    private final TaskRepository taskRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional
    public void layNextRoundTx(ExecContextApiData.SimpleExecContext sec, Long targetTaskId, ExecContextParams.Process graftNode,
                               String roundCtx, int nextRound) {
        final ExecContextParams.Graft graft = graftNode.graft;
        if (graft == null) {
            throw new InternalFunctionException(Enums.InternalFunctionProcessing.source_code_is_broken,
                    "01.836.200 process " + graftNode.processCode + " is no graft");
        }
        final ExecContextParams.Group group = sec.paramsYaml.groups.stream()
                .filter(g -> graft.groupName.equals(g.name))
                .findFirst()
                .orElseThrow(() -> new InternalFunctionException(Enums.InternalFunctionProcessing.source_code_is_broken,
                        "01.836.210 group '" + graft.groupName + "' wasn't found, execContext #" + sec.execContextId));

        final List<ExecContextGraftService.InputBinding> bindings = new ArrayList<>();
        for (ExecContextParams.Variable input : group.inputs) {
            // a carried input takes round n's output of the paired name, any other one round n's binding of its own name
            final String source = graft.repeatCarry.stream()
                    .filter(c -> c.input.equals(input.name))
                    .map(c -> c.output)
                    .findFirst()
                    .orElse(input.name);
            bindings.add(new ExecContextGraftService.InputBinding(input.name, valueAt(sec.execContextId, source, roundCtx)));
        }
        final String splitterVariable = enclosingSplitterVariable(sec, targetTaskId);
        if (splitterVariable != null && bindings.stream().noneMatch(b -> b.name().equals(splitterVariable))) {
            final Variable v = variableTxService.findVariableByExactTaskContextId(splitterVariable, roundCtx, sec.execContextId);
            if (v != null) {
                bindings.add(new ExecContextGraftService.InputBinding(splitterVariable, variableTxService.getVariableDataAsString(v.id)));
            }
        }
        bindings.add(new ExecContextGraftService.InputBinding(CommonConsts.REPEAT_ROUND_VARIABLE, Integer.toString(nextRound)));
        // round n has a later round from now on - RepeatResetGuard refuses a reset reaching it
        bindings.add(new ExecContextGraftService.InputBinding(CommonConsts.REPEAT_PREVIOUS_VARIABLE, roundCtx));

        final ExecContextGraftService.GraftResult r = execContextGraftService.attachGroupInBandRunNow(
                sec.execContextId, targetTaskId, graft.groupName, bindings, graftNode);
        segmentTxService.registerLines(sec.execContextId, r.unwiredTails());
        // after the commit: the new head goes to INIT - its one parent, the target, is finished
        eventPublisher.publishEvent(new ChangeTaskStateToInitForChildrenTasksTxEvent(targetTaskId));
        log.info("01.836.220 graft {} of execContext #{}: round {} laid at ctx {} under target #{} (head #{})",
                graftNode.processCode, sec.execContextId, nextRound, r.lineCtxId(), targetTaskId, r.headTaskId());
    }

    private String valueAt(Long execContextId, String name, String roundCtx) {
        final Variable v = variableTxService.findVariableByExactTaskContextId(name, roundCtx, execContextId);
        if (v == null || !v.inited) {
            throw new InternalFunctionException(Enums.InternalFunctionProcessing.variable_not_found,
                    "01.836.230 '" + name + "', read for the next round, isn't at ctx " + roundCtx + " of execContext #" + execContextId);
        }
        if (v.nullified) {
            throw new InternalFunctionException(Enums.InternalFunctionProcessing.variable_not_found,
                    "01.836.240 '" + name + "', read for the next round, is null at ctx " + roundCtx + " of execContext #" + execContextId);
        }
        return variableTxService.getVariableDataAsString(v.id);
    }

    /** The per-line output variable of the target when it is a dynamic batch-line-splitter; null otherwise. */
    private @org.jspecify.annotations.Nullable String enclosingSplitterVariable(ExecContextApiData.SimpleExecContext sec, Long targetTaskId) {
        final TaskImpl target = taskRepository.findByIdReadOnly(targetTaskId);
        if (target == null) {
            return null;
        }
        final ExecContextParams.Process p = sec.paramsYaml.findProcess(target.getTaskParamsYaml().task.processCode);
        if (p == null) {
            return null;
        }
        final String outputVar = MetaUtils.getValue(p.metas, "output-variable");
        return S.b(outputVar) ? null : outputVar;
    }
}
