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

package ai.metaheuristic.ai.processor.actors;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.data.DispatcherData;
import ai.metaheuristic.ai.processor.DispatcherContextInfoHolder;
import ai.metaheuristic.ai.processor.net.HttpClientExecutor;
import ai.metaheuristic.ai.processor.processor_environment.ProcessorEnvironment;
import ai.metaheuristic.ai.processor.tasks.GetDispatcherContextInfoTask;
import ai.metaheuristic.commons.utils.JsonUtils;
import ai.metaheuristic.ai.utils.RestUtils;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupParamsYaml;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.comm.AssetAccess;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.CommStatus;
import ai.metaheuristic.commons.comm.ContextInfo;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.HttpHostConnectException;
import org.apache.hc.client5.http.HttpResponseException;
import org.apache.hc.client5.http.fluent.Request;
import org.apache.hc.client5.http.fluent.Response;
import org.apache.hc.core5.net.URIBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * @author Serge
 * Date: 1/2/2021
 * Time: 10:38 AM
 *
 * <p>Error code prefix: {@code 01.806.} (unique to this class).
 */
@Service
@Slf4j
@Profile("processor")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class GetDispatcherContextInfoService extends AbstractTaskQueue<GetDispatcherContextInfoTask> implements QueueProcessor {

    private final Globals globals;

    private final ProcessorEnvironment processorEnvironment;
    // plan 081: the transport of the asset manager channels
    private final AssetAccess assetAccess;

    @Override
    public void process() {
        if (globals.testing) {
            return;
        }
        if (!globals.processor.enabled) {
            return;
        }

        GetDispatcherContextInfoTask task;
        while ((task = poll()) != null) {

            final DispatcherLookupParamsYaml.AssetManager assetManager = processorEnvironment.getProcessorEnv().dispatcherLookupExtendedService().getAssetManager(task.assetManagerUrl);
            if (assetManager==null) {
                log.error("806.020 assetManager server wasn't found for url {}", task.assetManagerUrl.url);
                continue;
            }

            try {
                final CommResult<ContextInfo> result = assetAccess.contextInfo(task.assetManagerUrl.url);
                final ContextInfo contextInfo = result.value();
                if (result.status()==CommStatus.OK && contextInfo!=null) {
                    DispatcherContextInfoHolder.put(task.assetManagerUrl,
                        new DispatcherData.DispatcherContextInfo(contextInfo.chunkSize(), contextInfo.processorCommVersion()));
                    continue;
                }
                switch (result.status()) {
                    case FORBIDDEN -> log.warn("806.200 Access denied to Asset manager at {}", assetManager.url);
                    case NOT_FOUND -> log.warn("806.203 Asset manager at {} wasn't found. Need to check the dispatcher.yaml config file", assetManager.url);
                    case GONE -> log.warn("806.205 Functions wasn't found at {}", assetManager.url);
                    case CONFLICT -> log.warn("806.210 Functions are broken and need to be recreated");
                    case SERVICE_UNAVAILABLE -> log.warn("806.210 Service Unavailable for url {}", assetManager.url);
                    case UNREACHABLE -> log.error("01.806.170 {}, assetManagerUrl: {}", result.detail(), assetManager.url);
                    default -> log.error("01.806.220 Error for url: {}, status: {}, detail: {}", assetManager.url, result.status(), result.detail());
                }
            }
            catch (Throwable th) {
                log.error(S.f("806.190 Throwable, assetManagerUrl: %s", assetManager.url), th);
            }
        }
    }
}
