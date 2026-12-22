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

import ai.metaheuristic.ai.dispatcher.data.SealedSecretData;
import ai.metaheuristic.ai.processor.ProcessorAndCoreData;
import ai.metaheuristic.ai.processor.net.HttpClientExecutor;
import ai.metaheuristic.ai.processor.processor_environment.ProcessorEnvironment;
import ai.metaheuristic.ai.utils.RestUtils;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupExtendedParams;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.SealedSecret;
import ai.metaheuristic.commons.comm.SealedSecretAccess;
import ai.metaheuristic.commons.utils.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.HttpResponseException;
import org.apache.hc.client5.http.fluent.Form;
import org.apache.hc.client5.http.fluent.Request;
import org.apache.hc.client5.http.fluent.Response;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.net.URIBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;

/**
 * plan 081: comm-remote - POST /rest/v1/processor/sealed-secret with form params processorId, companyId, keyCode
 * (DownloadSealedSecretService before).
 *
 * <p>Error code prefix: {@code 01.864.} (unique to this class).
 */
@Service
@Slf4j
@Profile("processor & comm-remote")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class RemoteSealedSecretAccess implements SealedSecretAccess {

    private final ProcessorEnvironment processorEnvironment;

    @Override
    public CommResult<SealedSecret> sealedSecret(String dispatcherUrl, long processorId, long companyId, String keyCode) {
        final DispatcherLookupExtendedParams.DispatcherLookupExtended dispatcher =
            processorEnvironment.getProcessorEnv().dispatcherLookupExtendedService().lookupExtendedMap.get(new ProcessorAndCoreData.DispatcherUrl(dispatcherUrl));
        if (dispatcher == null) {
            throw new IllegalStateException("01.864.010 Can't find dispatcher config for url " + dispatcherUrl);
        }
        final String uri = dispatcherUrl + "/rest/v1/processor/sealed-secret";
        try {
            final URIBuilder builder = new URIBuilder(uri).setCharset(StandardCharsets.UTF_8);
            final Request request = Request.post(builder.build())
                    .bodyForm(Form.form()
                            .add("processorId", Long.toString(processorId))
                            .add("companyId", Long.toString(companyId))
                            .add("keyCode", keyCode)
                            .build(), StandardCharsets.UTF_8)
                    .connectTimeout(Timeout.ofSeconds(5));

            RestUtils.addHeaders(request);
            // plan 079: the credential comes from the MhDispatcherCredentialProvider of the lookup's auth type
            request.addHeader(HttpHeaders.AUTHORIZATION, dispatcher.authHeader());

            final Response response = HttpClientExecutor.getExecutor(dispatcherUrl).execute(request);

            final HttpResponse httpResponse = response.returnResponse();
            if (!(httpResponse instanceof ClassicHttpResponse classicHttpResponse)) {
                throw new IllegalStateException("(!(httpResponse instanceof ClassicHttpResponse classicHttpResponse))");
            }
            final int statusCode = classicHttpResponse.getCode();
            if (statusCode != 200) {
                return RemoteCommUtils.resultOf(statusCode);
            }
            final String json;
            try (var is = classicHttpResponse.getEntity().getContent()) {
                json = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
            final SealedSecretData.FetchResponse resp = JsonUtils.getMapper().readValue(json, SealedSecretData.FetchResponse.class);
            return CommResult.ok(new SealedSecret(resp.sealed(), resp.fingerprint(), resp.issuedOn(), resp.notAfter()));
        }
        catch (HttpResponseException e) {
            return RemoteCommUtils.resultOf(e);
        }
        catch (IOException e) {
            return CommResult.unreachable(e);
        }
        catch (URISyntaxException e) {
            throw new IllegalStateException("01.864.020 URISyntaxException, uri: " + uri, e);
        }
    }
}
