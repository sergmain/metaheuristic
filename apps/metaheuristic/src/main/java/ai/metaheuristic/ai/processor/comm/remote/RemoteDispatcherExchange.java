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

package ai.metaheuristic.ai.processor.comm.remote;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.processor.ProcessorAndCoreData;
import ai.metaheuristic.ai.processor.processor_environment.ProcessorEnvironment;
import ai.metaheuristic.ai.processor.utils.DispatcherUtils;
import ai.metaheuristic.ai.utils.RestUtils;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupExtendedParams;
import ai.metaheuristic.commons.CommonConsts;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.CommStatus;
import ai.metaheuristic.commons.comm.DispatcherExchange;
import ai.metaheuristic.commons.exceptions.CustomInterruptedException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.Random;

/**
 * plan 081: comm-remote - the YAML request channels over HTTP POST (RestUtils.makeRequest), as DispatcherRequestor,
 * ProcessorKeepAliveRequestor and FunctionRepositoryRequestor did.
 *
 * <p>Error code prefix: {@code 01.861.} (unique to this class).
 */
@Service
@Slf4j
@Profile("processor & comm-remote")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class RemoteDispatcherExchange implements DispatcherExchange {

    private static final HttpComponentsClientHttpRequestFactory REQUEST_FACTORY = DispatcherUtils.getHttpRequestFactory();
    private static final Random R = new Random();

    private final ProcessorEnvironment processorEnvironment;
    private final RestClient restClient = RestUtils.createRestClient(REQUEST_FACTORY);

    @Override
    public CommResult<String> exchange(String dispatcherUrl, String processorCommParamsYaml) {
        return post(dispatcherUrl, Consts.SERVER_REST_URL_V2, processorCommParamsYaml);
    }

    @Override
    public CommResult<String> keepAlive(String dispatcherUrl, String keepAliveRequestYaml) {
        return post(dispatcherUrl, Consts.KEEP_ALIVE_REST_URL, keepAliveRequestYaml);
    }

    @Override
    public CommResult<String> functionRepository(String dispatcherUrl, String functionRepositoryRequestYaml) {
        return post(dispatcherUrl, Consts.FUNCTION_REPOSITORY_REST_URL, functionRepositoryRequestYaml);
    }

    private CommResult<String> post(String dispatcherUrl, String restPath, String yaml) {
        final DispatcherLookupExtendedParams.DispatcherLookupExtended dispatcher =
            processorEnvironment.getProcessorEnv().dispatcherLookupExtendedService().lookupExtendedMap.get(new ProcessorAndCoreData.DispatcherUrl(dispatcherUrl));
        if (dispatcher == null) {
            throw new IllegalStateException("01.861.010 Can't find dispatcher config for url " + dispatcherUrl);
        }
        final String serverRestUrl = dispatcherUrl + CommonConsts.REST_V1_URL + restPath;
        final String url = serverRestUrl + '/' + R.nextInt(100_000, 1_000_000);
        try {
            final String result = RestUtils.makeRequest(restClient, url, yaml, dispatcher.authHeader(), serverRestUrl);
            // null - RestUtils.makeRequest has already logged why there is no response
            return result==null ? new CommResult<>(CommStatus.OTHER, null, null) : CommResult.ok(result);
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CustomInterruptedException();
        }
    }
}
