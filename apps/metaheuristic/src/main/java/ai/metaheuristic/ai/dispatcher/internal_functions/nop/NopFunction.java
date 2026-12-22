/*
 * Metaheuristic, Copyright (C) 2017-2025, Innovation platforms, LLC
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

package ai.metaheuristic.ai.dispatcher.internal_functions.nop;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.dispatcher.data.InternalFunctionData;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks;
import ai.metaheuristic.ai.dispatcher.internal_functions.InternalFunctionService;
import ai.metaheuristic.ai.dispatcher.task.TaskProducingService;
import ai.metaheuristic.ai.exceptions.InternalFunctionException;
import ai.metaheuristic.api.dispatcher.InternalFunction;
import ai.metaheuristic.ai.dispatcher.internal_functions.SubProcessesTxService;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * @author Serge
 * Date: 8/13/2020
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class NopFunction implements InternalFunction {

    private final SubProcessesTxService subProcessesTxService;
    private final InternalFunctionService internalFunctionService;
    private final TaskProducingService taskProducingService;
    // 076 Phase 7: the lock set of the sub-process production - the part records of the Function Task's segment
    private final ExecContextSegmentReadService segmentReadService;

    @Override
    public String getCode() {
        return Consts.MH_NOP_FUNCTION;
    }

    @Override
    public String getName() {
        return Consts.MH_NOP_FUNCTION;
    }

    @Override
    public boolean isDynamicSubProcesses(ExecContextApiData.SimpleExecContext simpleExecContext, TaskParamsYaml taskParamsYaml, Long taskId) {
        InternalFunctionData.ExecutionContextData executionContextData = internalFunctionService.getSubProcesses(simpleExecContext, taskParamsYaml, taskId);
        if (executionContextData.internalFunctionProcessingResult.processing!= Enums.InternalFunctionProcessing.ok) {
            throw new InternalFunctionException(executionContextData.internalFunctionProcessingResult);
        }

        String condition = executionContextData.process.condition;
        if (condition==null || condition.isEmpty()) {
            return false;
        }

        if (executionContextData.subProcesses.isEmpty()) {
            return false;
        }
        return true;
    }

    @Override
    public void process(
            ExecContextApiData.SimpleExecContext simpleExecContext, Long taskId, String taskContextId,
            TaskParamsYaml taskParamsYaml) {

        // 076 Phase 7: graph and task state of the Function Task's segment; the task-state record of its lines' join (partRecordIdsOfProduction); any other record the
        // production writes come through the retry (SegmentLocks). Was: ExecContextGraphSyncService.getWithSync(ecId, ()->
        // ExecContextTaskStateSyncService.getWithSync(ecId, ()-> ...))
        SegmentLocks.withLocks(segmentReadService.partRecordIdsOfProduction(simpleExecContext.execContextId, taskId), ()->
                    subProcessesTxService.processSubProcesses(simpleExecContext, taskId, taskParamsYaml));

        log.debug("055.020 Nop function was invoked");
    }
}
