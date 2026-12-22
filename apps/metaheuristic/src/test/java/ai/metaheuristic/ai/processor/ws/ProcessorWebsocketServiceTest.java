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

package ai.metaheuristic.ai.processor.ws;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.http.HttpHeaders;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 20 - the Processor's websocket handshake carries the {@code Authorization} header of the lookup's
 * auth type, asked for at every connect; a lookup without a username and password ({@code authType: iam}) builds its
 * websocket client too. Nothing connects.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class ProcessorWebsocketServiceTest {

    @Test
    public void test_theHandshakeCarriesTheHeaderOfTheLookup() {
        final AtomicInteger asked = new AtomicInteger();
        final ProcessorWebsocketService.WebSocketInfra infra = new ProcessorWebsocketService.WebSocketInfra(
                "ws://127.0.0.1:1/ws/dispatcher", null, null, () -> "MH-AWS-IAM signed-" + asked.incrementAndGet(), s -> {});

        assertEquals(List.of("MH-AWS-IAM signed-1"), infra.handshakeHeaders().get(HttpHeaders.AUTHORIZATION),
                "PHASE #20: no password - the IAM-signed header authenticates the handshake");
        assertEquals(List.of("MH-AWS-IAM signed-2"), infra.handshakeHeaders().get(HttpHeaders.AUTHORIZATION),
                "PHASE #20: asked for at every connect - a signed request expires");
    }

    @Test
    public void test_aBasicLookupKeepsItsCredentials() {
        final ProcessorWebsocketService.WebSocketInfra infra = new ProcessorWebsocketService.WebSocketInfra(
                "ws://127.0.0.1:1/ws/dispatcher", "rest_user", "made-up", () -> "Basic cmVzdF91c2VyOm1hZGUtdXA=", s -> {});

        assertEquals(List.of("Basic cmVzdF91c2VyOm1hZGUtdXA="), infra.handshakeHeaders().get(HttpHeaders.AUTHORIZATION));
    }
}
