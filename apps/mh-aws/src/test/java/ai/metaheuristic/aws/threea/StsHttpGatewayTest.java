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

package ai.metaheuristic.aws.threea;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 20 - the Dispatcher's STS call over a local HTTP server standing in for STS: the request arrives as
 * it was signed - method, signed headers, body - with {@code Host} and {@code Content-Length} set by the HTTP client;
 * the answer comes back as it is; a redirect is not followed.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class StsHttpGatewayTest {

    private record Received(String method, Map<String, List<String>> headers, String body) {}

    @Test
    public void test_theRequestArrivesAsSigned() throws Exception {
        final AtomicReference<Received> received = new AtomicReference<>();
        final HttpServer server = server(exchange -> {
            received.set(new Received(exchange.getRequestMethod(), Map.copyOf(exchange.getRequestHeaders()),
                    new String(exchange.getRequestBody().readAllBytes(), UTF_8)));
            answer(exchange, 200, IamTestSigning.answerFor(IamTestSigning.PROCESSOR_SESSION));
        });
        try {
            final String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            final IamSignedRequest request = new IamSignedRequest("POST", url, Map.of(
                    "Authorization", List.of("AWS4-HMAC-SHA256 Credential=A/20261215/us-east-1/sts/aws4_request, SignedHeaders=host;x-amz-date;x-mh-server-id, Signature=abc"),
                    "X-Amz-Date", List.of("20261215T120000Z"),
                    "X-MH-Server-ID", List.of(IamTestSigning.DISPATCHER),
                    "Content-Type", List.of(IamSignedRequest.CONTENT_TYPE),
                    "Host", List.of("sts.us-east-1.amazonaws.com"),
                    "Content-Length", List.of("999")),
                    IamSignedRequest.GET_CALLER_IDENTITY_BODY);

            final StsGateway.Answer answer = new StsHttpGateway(Duration.ofSeconds(5)).send(request);

            assertEquals(200, answer.status());
            assertEquals(IamTestSigning.answerFor(IamTestSigning.PROCESSOR_SESSION), answer.body());
            final Received r = received.get();
            assertEquals("POST", r.method());
            assertEquals(IamSignedRequest.GET_CALLER_IDENTITY_BODY, r.body());
            assertEquals(request.header("Authorization"), header(r, "Authorization"));
            assertEquals(List.of("20261215T120000Z"), header(r, "X-Amz-Date"));
            assertEquals(List.of(IamTestSigning.DISPATCHER), header(r, "X-MH-Server-ID"));
            assertEquals(List.of(IamSignedRequest.CONTENT_TYPE), header(r, "Content-Type"));
            assertEquals(List.of("127.0.0.1:" + server.getAddress().getPort()), header(r, "Host"), "the HTTP client's own, from the URL");
            assertEquals(List.of(String.valueOf(IamSignedRequest.GET_CALLER_IDENTITY_BODY.length())), header(r, "Content-Length"));
        }
        finally {
            server.stop(0);
        }
    }

    @Test
    public void test_aRedirectIsNotFollowed() throws Exception {
        final HttpServer server = server(exchange -> {
            exchange.getResponseHeaders().add("Location", "http://127.0.0.1:1/elsewhere");
            answer(exchange, 302, "");
        });
        try {
            final String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            final StsGateway.Answer answer = new StsHttpGateway(Duration.ofSeconds(5))
                    .send(new IamSignedRequest("POST", url, Map.of(), IamSignedRequest.GET_CALLER_IDENTITY_BODY));

            assertEquals(302, answer.status(), "PHASE #20: the Dispatcher calls no host but its STS endpoint");
        }
        finally {
            server.stop(0);
        }
    }

    @Test
    public void test_noAnswerIsAnIOException() {
        assertThrows(IOException.class, () -> new StsHttpGateway(Duration.ofSeconds(2))
                .send(new IamSignedRequest("POST", "http://127.0.0.1:1/", Map.of(), IamSignedRequest.GET_CALLER_IDENTITY_BODY)));
    }

    // ---------------------------------------------------------------------------------------------------------

    @FunctionalInterface
    private interface Handler {
        void handle(HttpExchange exchange) throws IOException;
    }

    private static HttpServer server(Handler handler) throws IOException {
        final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                handler.handle(exchange);
            }
        });
        server.start();
        return server;
    }

    private static void answer(HttpExchange exchange, int status, String body) throws IOException {
        final byte[] bytes = body.getBytes(UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        }
    }

    private static List<String> header(Received r, String name) {
        return r.headers().entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name)).flatMap(e -> e.getValue().stream()).toList();
    }
}
