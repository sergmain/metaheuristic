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
import ai.metaheuristic.ai.data.DispatcherData;
import ai.metaheuristic.ai.processor.DispatcherContextInfoHolder;
import ai.metaheuristic.ai.processor.ProcessorAndCoreData;
import ai.metaheuristic.ai.processor.net.HttpClientExecutor;
import ai.metaheuristic.ai.processor.processor_environment.ProcessorEnvironment;
import ai.metaheuristic.ai.utils.RestUtils;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupParamsYaml;
import ai.metaheuristic.commons.comm.AssetAccess;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.CommStatus;
import ai.metaheuristic.commons.comm.ContextInfo;
import ai.metaheuristic.commons.utils.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.HttpResponseException;
import org.apache.hc.client5.http.fluent.Executor;
import org.apache.hc.client5.http.fluent.Request;
import org.apache.hc.client5.http.fluent.Response;
import org.apache.hc.core5.net.URIBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;

/**
 * plan 081: comm-remote - the asset manager channels over HTTP with the asset manager's credentials:
 * /rest/v1/asset/context-info (GetDispatcherContextInfoService before), the chunked /rest/v1/asset/function
 * (DownloadFunctionService before) and /rest/v1/asset/function-config (ProcessorFunctionUtils before).
 *
 * <p>Error code prefix: {@code 01.863.} (unique to this class).
 */
@Service
@Slf4j
@Profile("processor & comm-remote")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class RemoteAssetAccess implements AssetAccess {

    private final ProcessorEnvironment processorEnvironment;

    private DispatcherLookupParamsYaml.AssetManager assetManager(String assetManagerUrl) {
        final DispatcherLookupParamsYaml.AssetManager assetManager = processorEnvironment.getProcessorEnv().dispatcherLookupExtendedService()
            .getAssetManager(new ProcessorAndCoreData.AssetManagerUrl(assetManagerUrl));
        if (assetManager==null) {
            throw new IllegalStateException("01.863.010 assetManager server wasn't found for url " + assetManagerUrl);
        }
        return assetManager;
    }

    private static Executor executor(DispatcherLookupParamsYaml.AssetManager assetManager) {
        return HttpClientExecutor.getExecutor(assetManager.url, assetManager.username, assetManager.password);
    }

    @Override
    public CommResult<ContextInfo> contextInfo(String assetManagerUrl) {
        final DispatcherLookupParamsYaml.AssetManager assetManager = assetManager(assetManagerUrl);
        final String targetUrl = assetManagerUrl + Consts.REST_ASSET_URL + "/context-info";
        try {
            final String randomPartUri = '/' + UUID.randomUUID().toString().substring(0, 8);
            final URIBuilder builder = new URIBuilder(targetUrl + randomPartUri).setCharset(StandardCharsets.UTF_8);
            final Request request = Request.get(builder.build()).connectTimeout(Timeout.ofSeconds(5));
            RestUtils.addHeaders(request);

            final Response response = executor(assetManager).execute(request);
            final String json = response.returnContent().asString(StandardCharsets.UTF_8);

            final DispatcherData.DispatcherContextInfo contextInfo = JsonUtils.getMapper().readValue(json, DispatcherData.DispatcherContextInfo.class);
            return CommResult.ok(new ContextInfo(contextInfo.chunkSize, contextInfo.maxVersionOfProcessor==null ? 0 : contextInfo.maxVersionOfProcessor));
        }
        catch (HttpResponseException e) {
            return RemoteCommUtils.resultOf(e);
        }
        catch (IOException e) {
            return CommResult.unreachable(e);
        }
        catch (URISyntaxException e) {
            throw new IllegalStateException("01.863.020 URISyntaxException, url: " + targetUrl, e);
        }
    }

    @Override
    public CommResult<Void> downloadFunction(String assetManagerUrl, String functionCode, Path target) {
        final DispatcherLookupParamsYaml.AssetManager assetManager = assetManager(assetManagerUrl);
        final DispatcherData.DispatcherContextInfo contextInfo = DispatcherContextInfoHolder.getCtx(new ProcessorAndCoreData.AssetManagerUrl(assetManagerUrl));
        if (contextInfo==null || contextInfo.chunkSize==null) {
            log.warn("01.863.030 Asset dispatcher {} wasn't initialized yet, chunkSize is undefined", assetManagerUrl);
            return new CommResult<>(CommStatus.OTHER, null, "DispatcherContextInfo isn't inited");
        }
        final String chunkSize = contextInfo.chunkSize.toString();
        final String targetUrl = assetManagerUrl + Consts.REST_ASSET_URL + "/function";
        final Executor executor = executor(assetManager);
        try {
            return RemoteCommUtils.downloadInChunks(
                chunkNum -> {
                    final String randomPartUri = '/' + UUID.randomUUID().toString().substring(0, 8);
                    final URI uri = new URIBuilder(targetUrl + randomPartUri).setCharset(StandardCharsets.UTF_8)
                        .addParameter("code", functionCode)
                        .addParameter("chunkSize", chunkSize)
                        .addParameter("chunkNum", Integer.toString(chunkNum))
                        .build();
                    final Request request = Request.get(uri).connectTimeout(Timeout.ofSeconds(5));
                    RestUtils.addHeaders(request);
                    return request;
                },
                executor::execute, target);
        }
        catch (HttpResponseException e) {
            return RemoteCommUtils.resultOf(e);
        }
        catch (IOException e) {
            return CommResult.unreachable(e);
        }
        catch (URISyntaxException e) {
            throw new IllegalStateException("01.863.040 URISyntaxException, url: " + targetUrl, e);
        }
    }

    @Override
    public CommResult<String> functionConfig(String assetManagerUrl, String functionCode) {
        final DispatcherLookupParamsYaml.AssetManager assetManager = assetManager(assetManagerUrl);
        final String functionConfigUrl = assetManagerUrl + Consts.REST_ASSET_URL + "/function-config";
        try {
            final URI uri = new URIBuilder(functionConfigUrl)
                    .setCharset(StandardCharsets.UTF_8)
                    .addParameter("code", functionCode).build();

            final Request request = Request.get(uri).connectTimeout(Timeout.ofSeconds(5));
            RestUtils.addHeaders(request);

            final Response response = executor(assetManager).execute(request);
            return CommResult.ok(response.returnContent().asString(StandardCharsets.UTF_8));
        }
        catch (HttpResponseException e) {
            return RemoteCommUtils.resultOf(e);
        }
        catch (IOException e) {
            return CommResult.unreachable(e);
        }
        catch (URISyntaxException e) {
            throw new IllegalStateException("01.863.050 URISyntaxException, url: " + functionConfigUrl, e);
        }
    }
}
