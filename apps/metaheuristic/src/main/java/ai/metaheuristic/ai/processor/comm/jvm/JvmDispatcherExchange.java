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

package ai.metaheuristic.ai.processor.comm.jvm;

import ai.metaheuristic.ai.dispatcher.commons.ArtifactCleanerAtDispatcher;
import ai.metaheuristic.ai.dispatcher.southbridge.SouthbridgeService;
import ai.metaheuristic.ai.functions.FunctionRepositoryDispatcherService;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.DispatcherExchange;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * plan 081: comm-jvm - the YAML request channels as direct calls of the Dispatcher's services in the same JVM,
 * with what SouthbridgeController does around them. The payloads stay the YAML strings of the HTTP channels.
 */
@Service
@Slf4j
@Profile("processor & dispatcher & comm-jvm")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class JvmDispatcherExchange implements DispatcherExchange {

    // the remote address the Dispatcher's services log and record for an in-JVM Processor
    public static final String REMOTE_ADDRESS = "127.0.0.1";

    private final SouthbridgeService southbridgeService;
    private final FunctionRepositoryDispatcherService functionRepositoryDispatcherService;

    @Override
    public CommResult<String> exchange(String dispatcherUrl, String processorCommParamsYaml) {
        if (S.b(processorCommParamsYaml)) {
            return CommResult.other(400);
        }
        // as SouthbridgeController.processRequestWithAuth does
        ArtifactCleanerAtDispatcher.setBusy();
        try {
            return CommResult.ok(southbridgeService.processRequest(processorCommParamsYaml, REMOTE_ADDRESS));
        }
        finally {
            ArtifactCleanerAtDispatcher.notBusy();
        }
    }

    @Override
    public CommResult<String> keepAlive(String dispatcherUrl, String keepAliveRequestYaml) {
        if (S.b(keepAliveRequestYaml)) {
            return CommResult.other(400);
        }
        // there isn't ArtifactCleanerAtDispatcher.setBusy(), as in SouthbridgeController.keepAlive
        return CommResult.ok(southbridgeService.keepAlive(keepAliveRequestYaml, REMOTE_ADDRESS));
    }

    @Override
    public CommResult<String> functionRepository(String dispatcherUrl, String functionRepositoryRequestYaml) {
        if (S.b(functionRepositoryRequestYaml)) {
            return CommResult.other(400);
        }
        return CommResult.ok(functionRepositoryDispatcherService.processRequest(functionRepositoryRequestYaml, REMOTE_ADDRESS));
    }
}
