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

import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.exceptions.InternalFunctionException;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.dispatcher.InternalFunction;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A test internal Function that does nothing, or fails ({@link Enums.InternalFunctionProcessing#general_error}) in an
 * ExecContext listed in {@link #FAIL_IN} - so a test makes a Task of one ExecContext fail while the same Function passes in
 * another (the source of a copy by reference passes, the copy fails).
 */
@Service
@Profile("dispatcher")
public class FailOnDemandInternalFunctionForTest implements InternalFunction {

    public static final String CODE = "mh.test.fail-on-demand";

    /** The ExecContexts in which the Function fails; a test adds an id before the run and removes it after. */
    public static final Set<Long> FAIL_IN = ConcurrentHashMap.newKeySet();

    @Override
    public String getCode() {
        return CODE;
    }

    @Override
    public String getName() {
        return CODE;
    }

    @Override
    public void process(ExecContextApiData.SimpleExecContext simpleExecContext, Long taskId, String taskContextId,
                        TaskParamsYaml taskParamsYaml) {
        if (FAIL_IN.contains(simpleExecContext.execContextId)) {
            throw new InternalFunctionException(Enums.InternalFunctionProcessing.general_error,
                    "Task #" + taskId + " fails on demand in ExecContext #" + simpleExecContext.execContextId);
        }
    }
}
