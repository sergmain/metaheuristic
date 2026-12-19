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

import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.data.DispatcherData;
import ai.metaheuristic.ai.dispatcher.function.FunctionService;
import ai.metaheuristic.ai.dispatcher.southbridge.SouthbridgeService;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.comm.AssetAccess;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.CommStatus;
import ai.metaheuristic.commons.comm.ContextInfo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.nio.file.Path;

/**
 * plan 081: comm-jvm - the asset channels as direct calls of the Dispatcher in the same JVM, which is its own asset
 * manager.
 *
 * <p>Error code prefix: {@code 01.867.} (unique to this class).
 */
@Service
@Slf4j
@Profile("processor & dispatcher & comm-jvm")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class JvmAssetAccess implements AssetAccess {

    private final Globals globals;
    private final SouthbridgeService southbridgeService;
    private final FunctionService functionService;

    @Override
    public CommResult<ContextInfo> contextInfo(String assetManagerUrl) {
        final DispatcherData.DispatcherContextInfo contextInfo = southbridgeService.contextInfo();
        return CommResult.ok(new ContextInfo(contextInfo.chunkSize, contextInfo.maxVersionOfProcessor==null ? 0 : contextInfo.maxVersionOfProcessor));
    }

    @Override
    public CommResult<Void> downloadFunction(String assetManagerUrl, String functionCode, Path target) {
        // as AssetController.deliverFunction answers 422
        if (globals.dispatcher.asset.mode== EnumsApi.DispatcherAssetMode.replicated) {
            log.error("01.867.010 Current dispatcher is configured with assetMode==replicated, but you're trying to use it as the source for downloading of functions");
            return CommResult.of(CommStatus.UNPROCESSABLE);
        }
        // chunkSize null - the whole Function in one stream
        return JvmVariableTransfer.copyDelivered(() -> southbridgeService.deliverData(null, EnumsApi.DataType.function, functionCode, null, 0), target);
    }

    @Override
    public CommResult<String> functionConfig(String assetManagerUrl, String functionCode) {
        final String yaml = functionService.getFunctionConfigYaml(functionCode);
        // as FunctionService.getFunctionConfig answers 410
        return yaml==null ? CommResult.of(CommStatus.GONE) : CommResult.ok(yaml);
    }
}
