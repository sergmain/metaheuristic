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

package ai.metaheuristic.ai.processor;

import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.dispatcher.event.events.NewWebsocketEvent;
import ai.metaheuristic.ai.yaml.ws_event.WebsocketEventParams;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 081, Phase 12 - comm-jvm routes the Dispatcher's NewWebsocketEvent to the requestor of the in-JVM Dispatcher.
 * The list is where the routed WebsocketEventParams - routeNewWebsocketEvent's output - lands; production hands the
 * same parameter DispatcherRequestor::consumeDispatcherEvent.
 */
@Execution(ExecutionMode.CONCURRENT)
public class DispatcherRequestorHolderServiceEventTest {

    private static final ProcessorAndCoreData.DispatcherUrl JVM = new ProcessorAndCoreData.DispatcherUrl("http://localhost:64967");
    private static final ProcessorAndCoreData.DispatcherUrl OTHER = new ProcessorAndCoreData.DispatcherUrl("http://localhost:8080");

    @Test
    public void test_routesToTheRequestorOfTheUrl_withTheTypeAndANewIdEachTime() {
        final List<WebsocketEventParams> routed = new ArrayList<>();
        final Function<ProcessorAndCoreData.DispatcherUrl, @Nullable Consumer<WebsocketEventParams>> consumerByUrl =
            url -> url.equals(JVM) ? routed::add : null;
        final AtomicLong ids = new AtomicLong();

        DispatcherRequestorHolderService.routeNewWebsocketEvent(new NewWebsocketEvent(Enums.WebsocketEventType.task), JVM, consumerByUrl, ids::incrementAndGet);
        DispatcherRequestorHolderService.routeNewWebsocketEvent(new NewWebsocketEvent(Enums.WebsocketEventType.task), JVM, consumerByUrl, ids::incrementAndGet);

        assertEquals(2, routed.size());
        assertEquals(Enums.WebsocketEventType.task, routed.get(0).type);
        assertEquals(Enums.WebsocketEventType.task, routed.get(1).type);
        assertEquals(1L, routed.get(0).eventId);
        assertEquals(2L, routed.get(1).eventId);
    }

    @Test
    public void test_keepsTheEventsType() {
        final List<WebsocketEventParams> routed = new ArrayList<>();
        DispatcherRequestorHolderService.routeNewWebsocketEvent(new NewWebsocketEvent(Enums.WebsocketEventType.function), JVM,
            url -> routed::add, () -> 7L);

        assertEquals(1, routed.size());
        assertEquals(Enums.WebsocketEventType.function, routed.get(0).type);
        assertEquals(7L, routed.get(0).eventId);
    }

    @Test
    public void test_noRequestorForTheUrl_nothingIsRouted() {
        final List<WebsocketEventParams> routed = new ArrayList<>();
        final Function<ProcessorAndCoreData.DispatcherUrl, @Nullable Consumer<WebsocketEventParams>> consumerByUrl =
            url -> url.equals(OTHER) ? routed::add : null;
        final AtomicLong ids = new AtomicLong();

        DispatcherRequestorHolderService.routeNewWebsocketEvent(new NewWebsocketEvent(Enums.WebsocketEventType.task), JVM, consumerByUrl, ids::incrementAndGet);

        assertTrue(routed.isEmpty());
        assertEquals(0L, ids.get(), "no event id is taken when nothing is routed");
    }
}
