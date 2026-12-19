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
import ai.metaheuristic.ai.dispatcher.southbridge.UploadResult;
import ai.metaheuristic.ai.processor.DispatcherContextInfoHolder;
import ai.metaheuristic.ai.processor.ProcessorAndCoreData;
import ai.metaheuristic.ai.processor.net.HttpClientExecutor;
import ai.metaheuristic.ai.processor.processor_environment.ProcessorEnvironment;
import ai.metaheuristic.ai.utils.RestUtils;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupExtendedParams;
import ai.metaheuristic.commons.CommonConsts;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.CommStatus;
import ai.metaheuristic.commons.comm.UploadOutcome;
import ai.metaheuristic.commons.comm.VariableTransfer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.IOUtils;
import org.apache.hc.client5.http.HttpResponseException;
import org.apache.hc.client5.http.entity.mime.HttpMultipartMode;
import org.apache.hc.client5.http.entity.mime.MultipartEntityBuilder;
import org.apache.hc.client5.http.fluent.Executor;
import org.apache.hc.client5.http.fluent.Form;
import org.apache.hc.client5.http.fluent.Request;
import org.apache.hc.client5.http.fluent.Response;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.net.URIBuilder;
import org.apache.hc.core5.util.Timeout;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.UUID;

/**
 * plan 081: comm-remote - Variable data over HTTP: the chunked GET of /rest/v1/payload/resource (DownloadVariableService
 * before), the multipart POST of /rest/v1/upload and the POST of /rest/v1/variable-status (UploadVariableService before).
 *
 * <p>Error code prefix: {@code 01.862.} (unique to this class).
 */
@Service
@Slf4j
@Profile("processor & comm-remote")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class RemoteVariableTransfer implements VariableTransfer {

    private static final ObjectMapper mapper = JsonMapper.builder()
        .configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
        .build();
    private static final Random R = new Random();

    private final ProcessorEnvironment processorEnvironment;

    private String authHeader(String dispatcherUrl) {
        final DispatcherLookupExtendedParams.DispatcherLookupExtended dispatcher =
            processorEnvironment.getProcessorEnv().dispatcherLookupExtendedService().lookupExtendedMap.get(new ProcessorAndCoreData.DispatcherUrl(dispatcherUrl));
        if (dispatcher == null) {
            throw new IllegalStateException("01.862.010 Can't find dispatcher config for url " + dispatcherUrl);
        }
        // plan 079: the credential comes from the MhDispatcherCredentialProvider of the lookup's auth type
        return dispatcher.authHeader();
    }

    @Override
    public CommResult<Void> download(String dispatcherUrl, String dataType, @Nullable Long taskId, String dataId, Path target) {
        final DispatcherData.DispatcherContextInfo dispatcherContextInfo = DispatcherContextInfoHolder.getCtx(new ProcessorAndCoreData.DispatcherUrl(dispatcherUrl));
        if (dispatcherContextInfo==null || dispatcherContextInfo.chunkSize==null) {
            log.warn("01.862.020 DispatcherContextInfo isn't inited for dispatcherUrl {}", dispatcherUrl);
            return new CommResult<>(CommStatus.OTHER, null, "DispatcherContextInfo isn't inited");
        }
        final String chunkSize = dispatcherContextInfo.chunkSize.toString();
        final String encodedDataId = URLEncoder.encode(dataId, StandardCharsets.UTF_8);
        final String uri = taskId==null
            ? dispatcherUrl + "/rest/v1/payload/resource/" + dataType + '/' + UUID.randomUUID().toString().substring(0, 8) + '-' + encodedDataId
            : dispatcherUrl + "/rest/v1/payload/resource/" + dataType + '/' + taskId + '/' + UUID.randomUUID().toString().substring(0, 8) + '-' + taskId + '-' + encodedDataId;
        final String authHeader = authHeader(dispatcherUrl);
        final Executor executor = HttpClientExecutor.getExecutor(dispatcherUrl);
        try {
            return RemoteCommUtils.downloadInChunks(
                chunkNum -> {
                    final URI build = new URIBuilder(uri).setCharset(StandardCharsets.UTF_8)
                        .addParameter("id", dataId)
                        .addParameter("chunkSize", chunkSize)
                        .addParameter("chunkNum", Integer.toString(chunkNum))
                        .build();
                    final Request request = Request.get(build).connectTimeout(Timeout.ofSeconds(5));
                    RestUtils.addHeaders(request);
                    request.addHeader(HttpHeaders.AUTHORIZATION, authHeader);
                    return request;
                },
                executor::execute, target);
        }
        catch (HttpResponseException e) {
            return RemoteCommUtils.resultOf(e.getStatusCode());
        }
        catch (IOException e) {
            return CommResult.unreachable(e);
        }
        catch (URISyntaxException e) {
            throw new IllegalStateException("01.862.030 URISyntaxException, uri: " + uri, e);
        }
    }

    @Override
    public CommResult<UploadOutcome> upload(String dispatcherUrl, long taskId, long variableId, Path file) {
        return uploadInternal(dispatcherUrl, taskId, variableId, file);
    }

    @Override
    public CommResult<UploadOutcome> uploadNull(String dispatcherUrl, long taskId, long variableId) {
        return uploadInternal(dispatcherUrl, taskId, variableId, null);
    }

    private CommResult<UploadOutcome> uploadInternal(String dispatcherUrl, long taskId, long variableId, @Nullable Path file) {
        final boolean nullified = file==null;
        try {
            final Executor executor = HttpClientExecutor.getExecutor(dispatcherUrl);
            final String uploadRestUrl = dispatcherUrl + CommonConsts.REST_V1_URL + Consts.UPLOAD_REST_URL;
            final String randomPart = "/" + R.nextInt(100_000, 1_000_000) + '-' + taskId;

            final MultipartEntityBuilder builder = MultipartEntityBuilder.create()
                .setMode(HttpMultipartMode.EXTENDED)
                .setCharset(StandardCharsets.UTF_8)
                .addTextBody("taskId", Long.toString(taskId))
                .addTextBody("variableId", Long.toString(variableId))
                .addTextBody("nullified", String.valueOf(nullified));
            if (file!=null) {
                log.info("variable #{} has length {}", variableId, Files.size(file));
                builder.addBinaryBody("file", file.toFile(), ContentType.APPLICATION_OCTET_STREAM, file.getFileName().toString());
            }
            final HttpEntity entity = builder.build();

            final Request request = Request.post(uploadRestUrl + randomPart)
                .connectTimeout(Timeout.ofSeconds(5))
                .responseTimeout(Timeout.ofSeconds(60))
                .body(entity);
            request.addHeader(HttpHeaders.AUTHORIZATION, authHeader(dispatcherUrl));

            log.info("Start uploading a variable to rest-server, {}", randomPart);
            final Response response;
            final long mills = System.currentTimeMillis();
            try {
                response = executor.execute(request);
            } finally {
                log.info("executor.execute() took {} mills", System.currentTimeMillis() - mills);
            }
            final String json = response.returnContent().asString(StandardCharsets.UTF_8);
            final UploadResult result = fromJson(json);
            log.info("Server response: {}", result);
            return CommResult.ok(new UploadOutcome(result.status.name(), result.error));
        }
        catch (HttpResponseException e) {
            return RemoteCommUtils.resultOf(e.getStatusCode());
        }
        catch (IOException e) {
            return CommResult.unreachable(e);
        }
    }

    private static UploadResult fromJson(String json) {
        try {
            return mapper.readValue(json, UploadResult.class);
        } catch (JacksonException e) {
            throw new RuntimeException("01.862.040 error", e);
        }
    }

    @Override
    public CommResult<String> variableStatus(String dispatcherUrl, long variableId) {
        final String variableStatusRestUrl = dispatcherUrl + CommonConsts.REST_V1_URL + Consts.VARIABLE_STATUS_REST_URL;
        try {
            final URI build = new URIBuilder(variableStatusRestUrl).setCharset(StandardCharsets.UTF_8).build();
            final Request request = Request.post(build)
                    .bodyForm(Form.form().add("variableId", Long.toString(variableId)).build(), StandardCharsets.UTF_8)
                    .connectTimeout(Timeout.ofSeconds(5));

            RestUtils.addHeaders(request);
            request.addHeader(HttpHeaders.AUTHORIZATION, authHeader(dispatcherUrl));
            final Response response = HttpClientExecutor.getExecutor(dispatcherUrl).execute(request);

            final HttpResponse httpResponse = response.returnResponse();
            if (!(httpResponse instanceof ClassicHttpResponse classicHttpResponse)) {
                throw new IllegalStateException("(!(httpResponse instanceof ClassicHttpResponse classicHttpResponse))");
            }
            final int statusCode = classicHttpResponse.getCode();
            if (statusCode!=200) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                final HttpEntity entity = classicHttpResponse.getEntity();
                if (entity != null) {
                    entity.writeTo(baos);
                }
                log.error("01.862.050 Server response:\n{}", baos);
                return RemoteCommUtils.resultOf(statusCode);
            }
            final HttpEntity entity = classicHttpResponse.getEntity();
            if (entity == null) {
                return CommResult.ok(null);
            }
            try (final InputStream content = entity.getContent()) {
                return CommResult.ok(IOUtils.toString(content, StandardCharsets.UTF_8));
            }
        }
        catch (URISyntaxException e) {
            throw new IllegalStateException("01.862.060 URISyntaxException, url: " + variableStatusRestUrl, e);
        }
        catch (IOException e) {
            log.error("01.862.070 Error: {}", e.getMessage());
            return CommResult.unreachable(e);
        }
    }
}
