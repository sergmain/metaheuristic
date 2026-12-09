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

package ai.metaheuristic.ai.dispatcher.internal_functions.experiment_result_processor;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks;
import ai.metaheuristic.ai.dispatcher.experiment_result.ExperimentResultService;
import ai.metaheuristic.api.dispatcher.InternalFunction;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * @author Serge
 * Date: 4/19/2020
 * Time: 8:05 PM
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ExperimentResultProcessorFunction implements InternalFunction {

    private final ExperimentResultService experimentResultService;
    // 076 Phase 7: the lock set - the part records of the Function Task's segment
    private final ExecContextSegmentReadService segmentReadService;

    @Override
    public String getCode() {
        return Consts.MH_EXPERIMENT_RESULT_PROCESSOR;
    }

    @Override
    public String getName() {
        return Consts.MH_EXPERIMENT_RESULT_PROCESSOR;
    }

    @Override
    public void process(
            ExecContextApiData.SimpleExecContext simpleExecContext, Long taskId, String taskContextId,
            TaskParamsYaml taskParamsYaml) {
        TxUtils.checkTxNotExists();

        // 076 Phase 7: graph and task state of the Function Task's segment, as the ExecContext-keyed locks were taken;
        // any other record a write reaches comes through the retry (SegmentLocks). Was:
        // ExecContextGraphSyncService.getWithSyncVoid(ecId, ()-> ExecContextTaskStateSyncService.getWithSyncVoid(ecId, ()-> ...))
        SegmentLocks.withLocksVoid(segmentReadService.partRecordIdsOfTasks(simpleExecContext.execContextId, java.util.List.of(taskId),
                        SegmentLocks.PARTS_GRAPH_AND_TASK_STATE), ()->
                        experimentResultService.storeExperimentToExperimentResult(simpleExecContext, taskParamsYaml));
    }
}
