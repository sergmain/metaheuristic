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
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.el.EvaluateExpressionLanguage;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks;
import ai.metaheuristic.ai.dispatcher.internal_functions.InternalFunctionVariableService;
import ai.metaheuristic.ai.dispatcher.repositories.VariableRepository;
import ai.metaheuristic.ai.dispatcher.variable.VariableSyncService;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.ai.dispatcher.variable.VariableUtils;
import ai.metaheuristic.ai.dispatcher.variable_global.GlobalVariableTxService;
import ai.metaheuristic.ai.exceptions.InternalFunctionException;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.api.dispatcher.InternalFunction;
import ai.metaheuristic.commons.CommonConsts;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * DSL v4 (plan 078 Phase 2): {@code mh.repeat}, the gate that ends each round of a repeated graft
 * ({@code graft g ... repeat until <condition> max <n>}). It is the last Task of the round's line, laid by the graft
 * ({@link ExecContextParams#repeatGateOf}).
 *
 * <p>The gate evaluates the graft's {@code until} at its own ctx - the round's line ctx, where the round's outputs are.
 * True, or the round is the {@code max}-th: the gate finishes, and with it the last round. Otherwise it lays round n + 1
 * ({@link RepeatTxService}) and only then finishes. A join runs when every parent is finished - its chain predecessor and
 * the tail of every line forked from it ({@code TaskStateService.changeTaskStateToInitForChildren}); round n + 1 is one of
 * those lines before the gate of round n is finished, so the join after the graft waits for it. A round ending dead never
 * runs its gate: the repeat ends as a graft ends.
 *
 * <p>The round number travels with the rounds as a binding at each round's line ctx
 * ({@link CommonConsts#REPEAT_ROUND_VARIABLE}): the rounds of one graft under a splitter's lines share their target, so
 * they can't be counted as the lines forked from it.
 *
 * <p>Error code prefix: {@code 01.836.} (unique to this class and {@link RepeatTxService}).
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class RepeatFunction implements InternalFunction {

    private final RepeatTxService repeatTxService;
    private final ExecContextSegmentReadService segmentReadService;
    private final InternalFunctionVariableService internalFunctionVariableService;
    private final GlobalVariableTxService globalVariableService;
    private final VariableTxService variableTxService;
    private final VariableRepository variableRepository;

    @Override
    public String getCode() {
        return CommonConsts.MH_REPEAT_FUNCTION;
    }

    @Override
    public String getName() {
        return CommonConsts.MH_REPEAT_FUNCTION;
    }

    @Override
    public void process(ExecContextApiData.SimpleExecContext simpleExecContext, Long taskId, String taskContextId, TaskParamsYaml taskParamsYaml) {
        final String gateCode = taskParamsYaml.task.processCode;
        final String graftCode = ExecContextParams.graftCodeOfRepeatGate(gateCode);
        if (graftCode == null) {
            throw new InternalFunctionException(Enums.InternalFunctionProcessing.source_code_is_broken,
                    "01.836.020 process " + gateCode + " of Task #" + taskId + " isn't the gate of a repeated graft");
        }
        final ExecContextParams.Process graftNode = simpleExecContext.paramsYaml.findProcess(graftCode);
        if (graftNode == null || graftNode.graft == null || graftNode.graft.repeatUntil == null) {
            throw new InternalFunctionException(Enums.InternalFunctionProcessing.source_code_is_broken,
                    "01.836.030 graft " + graftCode + " of gate Task #" + taskId + " wasn't found or isn't repeated");
        }
        final ExecContextParams.Graft graft = graftNode.graft;
        final int round = roundAt(simpleExecContext.execContextId, taskContextId);
        final int max = graft.repeatMax == null ? 1 : graft.repeatMax;
        final boolean until = untilHolds(simpleExecContext.execContextId, taskId, taskContextId, graft.repeatUntil);
        if (until || round >= max) {
            log.info("01.836.100 graft {} of execContext #{} ends after round {} of {} (until: {})",
                    graftCode, simpleExecContext.execContextId, round, max, until);
            return;
        }
        final Long targetTaskId = segmentReadService.lineView(simpleExecContext.execContextId).lineOf(taskId).forkTaskId();
        if (targetTaskId == null) {
            throw new InternalFunctionException(Enums.InternalFunctionProcessing.system_error,
                    "01.836.040 gate Task #" + taskId + " is in the root line, a round of a graft is forked from its target");
        }
        SegmentLocks.withLocksVoid(segmentReadService.partRecordIdsOfProduction(simpleExecContext.execContextId, targetTaskId),
                () -> repeatTxService.layNextRoundTx(simpleExecContext, targetTaskId, graftNode, taskContextId, round + 1));
    }

    private int roundAt(Long execContextId, String roundCtx) {
        final Variable v = variableTxService.findVariableByExactTaskContextId(CommonConsts.REPEAT_ROUND_VARIABLE, roundCtx, execContextId);
        if (v == null || !v.inited) {
            throw new InternalFunctionException(Enums.InternalFunctionProcessing.variable_not_found,
                    "01.836.050 the round number isn't at ctx " + roundCtx + " of execContext #" + execContextId);
        }
        return Integer.parseInt(variableTxService.getVariableDataAsString(v.id).strip());
    }

    private boolean untilHolds(Long execContextId, Long taskId, String roundCtx, String until) {
        Object obj = EvaluateExpressionLanguage.evaluate(execContextId, taskId, roundCtx, until,
                internalFunctionVariableService, globalVariableService, variableTxService, variableRepository,
                (v) -> VariableSyncService.getWithSyncVoidForCreation(v.id, () -> variableTxService.setVariableAsNull(taskId, v.id)));
        if (obj instanceof VariableUtils.VariableHolder holder) {
            if (holder.notInited()) {
                throw new InternalFunctionException(Enums.InternalFunctionProcessing.source_code_is_broken,
                        "01.836.060 the condition's variable isn't initialized, until: " + until);
            }
            final String s = holder.variable != null
                    ? variableTxService.getVariableDataAsString(holder.variable.id)
                    : globalVariableService.getVariableDataAsString(holder.globalVariable.id);
            return Boolean.parseBoolean(s.strip());
        }
        if (obj instanceof Boolean b) {
            return b;
        }
        throw new InternalFunctionException(Enums.InternalFunctionProcessing.source_code_is_broken,
                "01.836.070 until '" + until + "' isn't boolean, it gave " + (obj == null ? "null" : obj.getClass().getSimpleName()));
    }
}
