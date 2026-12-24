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

package ai.metaheuristic.ai.dispatcher.internal_functions.finish;

import ai.metaheuristic.ai.dispatcher.event.events.FinishLongRunningExecContextEvent;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextFSM;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.api.dispatcher.InternalFunction;
import ai.metaheuristic.ai.dispatcher.variable.VariableService;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.commons.CommonConsts;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import ai.metaheuristic.commons.S;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * @author Serge
 * Date: 3/13/2020
 * Time: 11:13 PM
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class FinishFunction implements InternalFunction {

    private final ExecContextFSM execContextFSM;
    private final VariableService variableTopLevelService;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    public String getCode() {
        return CommonConsts.MH_FINISH_FUNCTION;
    }

    @Override
    public String getName() {
        return CommonConsts.MH_FINISH_FUNCTION;
    }

    @Override
    public void process(
            ExecContextApiData.SimpleExecContext simpleExecContext, Long taskId, String taskContextId,
            TaskParamsYaml taskParamsYaml) {
        TxUtils.checkTxNotExists();

        try {
            variableTopLevelService.checkFinalOutputVariables(taskParamsYaml, simpleExecContext.execContextId);
            // plan 078 Phase 0, defect 5: a child ExecContext ends ERROR when it didn't set every output it declares
            variableTopLevelService.checkDeclaredOutputsOfChild(simpleExecContext.execContextId);

            log.info(S.f("054.010 change state of task #%s with internal function %s to 'OK'", taskId, CommonConsts.MH_FINISH_FUNCTION));
            ExecContextSyncService.getWithSyncVoid(simpleExecContext.execContextId,
                    () -> execContextFSM.toFinished(simpleExecContext.execContextId));
        } catch (Throwable e) {
            log.error("054.040 error", e);
            ExecContextSyncService.getWithSync(simpleExecContext.execContextId,
                    () -> execContextFSM.changeExecContextStateWithTx(EnumsApi.ExecContextState.ERROR, simpleExecContext.execContextId, simpleExecContext.companyId));
        }
        eventPublisher.publishEvent(new FinishLongRunningExecContextEvent(simpleExecContext.execContextId));
    }
}
