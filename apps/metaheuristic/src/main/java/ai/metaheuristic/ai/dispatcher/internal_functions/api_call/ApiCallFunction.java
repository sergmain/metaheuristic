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

package ai.metaheuristic.ai.dispatcher.internal_functions.api_call;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.dispatcher.event.events.FindUnassignedTasksAndRegisterInQueueTxEvent;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService;
import ai.metaheuristic.ai.dispatcher.exec_context_segment.SegmentLocks;
import ai.metaheuristic.api.dispatcher.InternalFunction;
import ai.metaheuristic.ai.dispatcher.internal_functions.SubProcessesTxService;
import ai.metaheuristic.ai.mhbp.provider.ProviderData;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * @author Sergio Lissner
 * Date: 5/14/2023
 * Time: 2:17 AM
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ApiCallFunction implements InternalFunction {

    private final ApplicationEventPublisher eventPublisher;
    private final ApiCallService apiCallService;
    private final SubProcessesTxService subProcessesTxService;
    // 076 Phase 7: the lock set of the sub-process production - the part records of the Function Task's segment
    private final ExecContextSegmentReadService segmentReadService;

    @Override
    public String getCode() {
        return Consts.MH_API_CALL_FUNCTION;
    }

    @Override
    public String getName() {
        return Consts.MH_API_CALL_FUNCTION;
    }

    public boolean isCachable() {
        return true;
    }

    // we don't specify this function as compatible with scenario
    // because this function will be included in any way in dedicated UI
//    public boolean isScenarioCompatible() {
//        return true;
//    }

    @SneakyThrows
    @Override
    public void process(
            ExecContextApiData.SimpleExecContext simpleExecContext, Long taskId, String taskContextId,
            TaskParamsYaml taskParamsYaml) {

        ProviderData.QuestionAndAnswer answer = apiCallService.callApi(simpleExecContext, taskId, taskContextId, taskParamsYaml);

        // 076 Phase 7: graph and task state of the Function Task's segment; the task-state record of its lines' join (partRecordIdsOfProduction); any other record the
        // production writes come through the retry (SegmentLocks). Was: ExecContextGraphSyncService.getWithSync(ecId, ()->
        // ExecContextTaskStateSyncService.getWithSync(ecId, ()-> ...))
        SegmentLocks.withLocks(segmentReadService.partRecordIdsOfProduction(simpleExecContext.execContextId, taskId), ()->
                        subProcessesTxService.processSubProcesses(simpleExecContext, taskId, taskParamsYaml));

        eventPublisher.publishEvent(new FindUnassignedTasksAndRegisterInQueueTxEvent());

        //noinspection unused
        int i=0;
    }

}
