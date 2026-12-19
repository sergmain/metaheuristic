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

package ai.metaheuristic.ai.utils;

import ai.metaheuristic.ai.processor.utils.DispatcherUtils;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Characterization of RestUtils.makeRequest() - the single call through which the Processor posts to the
 * Dispatcher (DispatcherRequestor, ProcessorKeepAliveRequestor, FunctionRepositoryRequestor).
 *
 * The endpoint is a real HTTP server on the loopback with one fixed behaviour for every test:
 * /echo answers 200 (text/plain, no charset) with what it received, /status/{code} answers with that status.
 * Every assertion is on what makeRequest() returned or threw.
 */
@Execution(ExecutionMode.CONCURRENT)
public class RestUtilsTest {

    private static final String AUTH_HEADER = "Basic cmVzdDpwYXNzd29yZA==";

    private static final RestClient CLIENT = dispatcherClient();

    // what /reply answers, in UTF-8, with a Content-Type that carries no charset
    private static final String REPLY = "Привет, processor";

    // the bytes of REPLY decoded as ISO-8859-1 - StringHttpMessageConverter's own default charset
    private static final String REPLY_READ_AS_ISO_8859_1 = new String(REPLY.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);

    private static HttpServer server;
    private static ExecutorService executor;
    private static String baseUrl;

    private static RestClient dispatcherClient() {
        // the same client the three requestors build
        return RestUtils.createRestClient(DispatcherUtils.getHttpRequestFactory());
    }

    // the dispatcher client without the UTF-8 StringHttpMessageConverter - Spring's default converters only
    private static RestClient defaultConvertersClient() {
        return RestClient.builder()
            .requestFactory(DispatcherUtils.getHttpRequestFactory())
            .configureMessageConverters(converters -> converters.registerDefaults())
            .build();
    }

    // the dispatcher client with the UTF-8 StringHttpMessageConverter appended after the default converters, not ahead of them
    private static RestClient utf8ConverterLastClient() {
        return RestClient.builder()
            .requestFactory(DispatcherUtils.getHttpRequestFactory())
            .configureMessageConverters(converters -> converters
                .registerDefaults()
                .configureMessageConvertersList(list -> list.add(new StringHttpMessageConverter(StandardCharsets.UTF_8))))
            .build();
    }

    @BeforeAll
    static void startServer() throws IOException {
        executor = Executors.newVirtualThreadPerTaskExecutor();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/echo", RestUtilsTest::echo);
        server.createContext("/status", RestUtilsTest::status);
        server.createContext("/reply", RestUtilsTest::reply);
        server.setExecutor(executor);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
        executor.close();
    }

    private static void echo(HttpExchange exchange) throws IOException {
        final String body;
        try (InputStream is = exchange.getRequestBody()) {
            body = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
        final var h = exchange.getRequestHeaders();
        final String answer =
            "method=" + exchange.getRequestMethod() +
            "\ncontent-type=" + h.getFirst("Content-Type") +
            "\naccept=" + h.getFirst("Accept") +
            "\nauthorization=" + h.getFirst("Authorization") +
            "\ncontent-length=" + h.getFirst("Content-Length") +
            "\nbody=" + body;
        respond(exchange, 200, "text/plain", answer);
    }

    // /status/{code}/{random}
    private static void status(HttpExchange exchange) throws IOException {
        try (InputStream is = exchange.getRequestBody()) {
            is.readAllBytes();
        }
        final int code = Integer.parseInt(exchange.getRequestURI().getPath().split("/")[2]);
        respond(exchange, code, "text/plain", "status " + code);
    }

    // /reply/{text|json}/{random} - answers REPLY in UTF-8; the Content-Type carries no charset
    private static void reply(HttpExchange exchange) throws IOException {
        try (InputStream is = exchange.getRequestBody()) {
            is.readAllBytes();
        }
        final String kind = exchange.getRequestURI().getPath().split("/")[2];
        final String contentType = switch (kind) {
            case "text" -> "text/plain";
            case "json" -> "application/json";
            default -> throw new IllegalStateException("unknown kind: " + kind);
        };
        respond(exchange, 200, contentType, REPLY);
    }

    private static void respond(HttpExchange exchange, int code, String contentType, String text) throws IOException {
        final byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String requestReply(RestClient client, String kind) throws InterruptedException {
        return RestUtils.makeRequest(client, baseUrl + "/reply/" + kind + "/123456", "request", AUTH_HEADER, baseUrl + "/reply");
    }

    private static String requestWithStatus(int code) throws InterruptedException {
        return RestUtils.makeRequest(CLIENT, baseUrl + "/status/" + code + "/123456", "request", AUTH_HEADER, baseUrl + "/status");
    }

    @Test
    public void test_makeRequest_postsBodyAndHeaders_andReadsResponseAsUtf8() throws InterruptedException {
        final String result = RestUtils.makeRequest(CLIENT, baseUrl + "/echo/123456", "Привет, dispatcher", AUTH_HEADER, baseUrl + "/echo");

        assertEquals("""
            method=POST
            content-type=application/json
            accept=application/json
            authorization=Basic cmVzdDpwYXNzd29yZA==
            content-length=24
            body=Привет, dispatcher""", result);
    }

    @Test
    public void test_makeRequest_401_returnsNull() throws InterruptedException {
        assertNull(requestWithStatus(401));
    }

    @Test
    public void test_makeRequest_403_returnsNull() throws InterruptedException {
        assertNull(requestWithStatus(403));
    }

    @Test
    public void test_makeRequest_404_returnsNull() throws InterruptedException {
        assertNull(requestWithStatus(404));
    }

    @Test
    public void test_makeRequest_other4xx_isRethrown() {
        final HttpClientErrorException e = assertThrows(HttpClientErrorException.class, () -> requestWithStatus(400));
        assertEquals(400, e.getStatusCode().value());
    }

    @Test
    public void test_makeRequest_500_returnsNull() throws InterruptedException {
        assertNull(requestWithStatus(500));
    }

    @Test
    public void test_makeRequest_502_returnsNull() throws InterruptedException {
        assertNull(requestWithStatus(502));
    }

    @Test
    public void test_makeRequest_503_returnsNull() throws InterruptedException {
        assertNull(requestWithStatus(503));
    }

    @Test
    public void test_makeRequest_connectionRefused_returnsNull() throws IOException, InterruptedException {
        final int port;
        try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        final String url = "http://127.0.0.1:" + port + "/rest/v1/srv-v2";
        assertNull(RestUtils.makeRequest(CLIENT, url + "/123456", "request", AUTH_HEADER, url));
    }

    @Test
    public void test_utf8StringConverter_readsTextPlainWithoutCharsetAsUtf8() throws InterruptedException {
        assertEquals(REPLY, requestReply(CLIENT, "text"));
    }

    @Test
    public void test_withoutUtf8StringConverter_readsTextPlainWithoutCharsetAsIso88591() throws InterruptedException {
        final String result = requestReply(defaultConvertersClient(), "text");
        assertNotEquals(REPLY, result);
        assertEquals(REPLY_READ_AS_ISO_8859_1, result);
    }

    @Test
    public void test_utf8StringConverterAfterDefaults_isNotUsed() throws InterruptedException {
        final String result = requestReply(utf8ConverterLastClient(), "text");
        assertNotEquals(REPLY, result);
        assertEquals(REPLY_READ_AS_ISO_8859_1, result);
    }

    @Test
    public void test_withoutUtf8StringConverter_readsApplicationJsonWithoutCharsetAsUtf8() throws InterruptedException {
        assertEquals(REPLY, requestReply(defaultConvertersClient(), "json"));
    }

    @Test
    public void test_utf8StringConverter_readsApplicationJsonWithoutCharsetAsUtf8() throws InterruptedException {
        assertEquals(REPLY, requestReply(CLIENT, "json"));
    }
}
