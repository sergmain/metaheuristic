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

package ai.metaheuristic.ai.dispatcher.internal_functions.exec_source_code;

import ai.metaheuristic.ai.dispatcher.internal_functions.TaskWithInternalContextTopLevelService;
import ai.metaheuristic.ai.dispatcher.task.TaskFinishingTxService;
import ai.metaheuristic.ai.dispatcher.task.TaskSyncService;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.ai.yaml.dispatcher.DispatcherParamsYaml;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.S;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * @author Serge
 * Date: 6/19/2021
 * Time: 11:20 PM
 */
@Service
@Slf4j
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ExecSourceCodeTopLevelService {

    private final TaskFinishingTxService taskFinishingTxService;
    private final TaskWithInternalContextTopLevelService taskWithInternalContextTopLevelService;

    /**
     * Plan 078 Phase 0, defect 2: the Task of a long-running ExecContext that can't end normally - its child no longer
     * exists - ends with an error.
     */
    public void finishLongRunningTaskWithError(DispatcherParamsYaml.LongRunningExecContext longRunningExecContext, String console) {
        TxUtils.checkTxNotExists();
        TaskSyncService.getWithSyncVoid(longRunningExecContext.taskId,
                () -> taskFinishingTxService.finishWithErrorWithTx(longRunningExecContext.taskId, console));
    }

    public void finishLongRunningTask(DispatcherParamsYaml.LongRunningExecContext longRunningExecContext, EnumsApi.ExecContextState state) {
        TxUtils.checkTxNotExists();

        TaskSyncService.getWithSyncVoid(longRunningExecContext.taskId,
                () -> {
                    switch (state) {
                        case ERROR:
                            taskFinishingTxService.finishWithErrorWithTx(longRunningExecContext.taskId,
                                    S.f("035.020 long-running execContext #%d was finished with an error", longRunningExecContext.execContextId));
                            break;
                        case FINISHED:
                            try {
                                taskWithInternalContextTopLevelService.storeResult(longRunningExecContext.taskId, longRunningExecContext.execContextId);
                                taskFinishingTxService.finishAsOk(longRunningExecContext.taskId);
                            } catch (Throwable th) {
                                String es = S.f("035.040 error while finishing a long-running task #%s in execContext #%s with OK, error: %s",
                                        longRunningExecContext.taskId, longRunningExecContext.execContextId, th.getMessage());
                                log.error(es, th);
                                taskFinishingTxService.finishWithErrorWithTx(longRunningExecContext.taskId, es);
                            }
                            break;
                        default:
                            throw new IllegalStateException("035.100 must be FINISHED or ERROR only, actual: " + state);
                    }
                });
    }
}
