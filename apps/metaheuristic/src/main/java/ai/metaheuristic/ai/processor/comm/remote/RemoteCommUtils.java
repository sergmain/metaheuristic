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

import ai.metaheuristic.ai.processor.actors.DownloadUtils;
import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.CommStatus;
import org.apache.hc.client5.http.HttpResponseException;
import org.apache.hc.client5.http.fluent.Request;
import org.apache.hc.client5.http.fluent.Response;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpResponse;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * plan 081: HTTP status code -> {@link CommStatus} for the comm-remote implementations.
 */
public class RemoteCommUtils {

    public static CommStatus fromHttpStatus(int code) {
        return switch (code) {
            case 200 -> CommStatus.OK;
            case 204 -> CommStatus.NO_CONTENT;
            case 401 -> CommStatus.UNAUTHORIZED;
            case 403 -> CommStatus.FORBIDDEN;
            case 404 -> CommStatus.NOT_FOUND;
            case 406 -> CommStatus.NOT_ACCEPTABLE;
            case 409 -> CommStatus.CONFLICT;
            case 410 -> CommStatus.GONE;
            case 416 -> CommStatus.RANGE_NOT_SATISFIABLE;
            case 422 -> CommStatus.UNPROCESSABLE;
            case 423 -> CommStatus.LOCKED;
            case 500 -> CommStatus.SERVER_ERROR;
            case 502 -> CommStatus.BAD_GATEWAY;
            case 503 -> CommStatus.SERVICE_UNAVAILABLE;
            default -> CommStatus.OTHER;
        };
    }

    /**
     * A result without a value for an HTTP status code; the code goes to detail for {@link CommStatus#OTHER}.
     */
    public static <T> CommResult<T> resultOf(int code) {
        final CommStatus status = fromHttpStatus(code);
        return new CommResult<>(status, null, status==CommStatus.OTHER ? Integer.toString(code) : null);
    }

    /**
     * A status reached through the fluent client's HttpResponseException. detail - the exception's class name and the code,
     * so an actor that logs this path under its own codes can tell it from a status read off the response.
     */
    public static <T> CommResult<T> resultOf(HttpResponseException e) {
        return new CommResult<>(fromHttpStatus(e.getStatusCode()), null, e.getClass().getName() + ' ' + e.getStatusCode());
    }

    @FunctionalInterface
    public interface ChunkRequestFactory {
        Request create(int chunkNum) throws URISyntaxException;
    }

    @FunctionalInterface
    public interface RequestExecutor {
        Response execute(Request request) throws IOException;
    }

    /**
     * The chunked GET of the Dispatcher's payload and asset endpoints: chunk #N is written to
     * {@code <target>.N.tmp}, then all chunks are combined into target.
     * Any status other than 200 ends the download with that status; nothing is combined then.
     */
    public static CommResult<Void> downloadInChunks(ChunkRequestFactory requestFactory, RequestExecutor executor, Path target) throws IOException, URISyntaxException {
        int idx = 0;
        do {
            final Response response = executor.execute(requestFactory.create(idx));
            final HttpResponse httpResponse = response.returnResponse();
            if (!(httpResponse instanceof ClassicHttpResponse classicHttpResponse)) {
                throw new IllegalStateException("(!(httpResponse instanceof ClassicHttpResponse classicHttpResponse))");
            }
            final int statusCode = classicHttpResponse.getCode();
            if (statusCode != 200) {
                return resultOf(statusCode);
            }
            final Path partFile = Path.of(target.toAbsolutePath() + "." + idx + ".tmp");
            try (OutputStream out = Files.newOutputStream(partFile)) {
                final HttpEntity entity = classicHttpResponse.getEntity();
                if (entity != null) {
                    entity.writeTo(out);
                }
            }
            final Header[] headers = httpResponse.getHeaders();
            if (!DownloadUtils.isChunkConsistent(partFile, headers)) {
                return new CommResult<>(CommStatus.OTHER, null, "size of chunk #" + idx + " is different");
            }
            if (DownloadUtils.isLastChunk(headers) || Files.size(partFile)==0) {
                DownloadUtils.combineParts(target, target, idx);
                return CommResult.ok(null);
            }
            idx++;
        } while (idx < 1000);
        return new CommResult<>(CommStatus.OTHER, null, "no last chunk in 1000 chunks, is file too big or chunkSize too small?");
    }
}
