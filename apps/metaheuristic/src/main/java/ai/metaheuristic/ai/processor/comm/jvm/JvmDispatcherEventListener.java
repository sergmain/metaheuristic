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

package ai.metaheuristic.ai.processor.comm.jvm;

import ai.metaheuristic.ai.dispatcher.event.events.NewWebsocketEvent;
import ai.metaheuristic.ai.processor.DispatcherRequestorHolderService;
import ai.metaheuristic.ai.processor.processor_environment.JvmDispatcherLookupExtendedParams;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicLong;

/**
 * plan 081: comm-jvm - the Dispatcher in this JVM publishes NewWebsocketEvent for new Tasks, the same event
 * DispatcherWebsocketService turns into a STOMP frame for remote Processors. It goes to the DispatcherRequestor of
 * the in-JVM Dispatcher, as the STOMP client hands that requestor a frame.
 *
 * <p>A bean of its own, not a method of DispatcherRequestorHolderService: an @Async method makes Spring proxy its class,
 * and Schedulers and ProcessorEventBusService read the holder's public field dispatcherRequestorMap, which a proxy
 * never initializes.
 *
 * <p>Error code prefix: {@code 01.870.} (unique to this class).
 */
@Service
@Slf4j
@Profile("processor & dispatcher & comm-jvm")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class JvmDispatcherEventListener {

    private final DispatcherRequestorHolderService dispatcherRequestorHolderService;
    private final AtomicLong eventId = new AtomicLong();

    @Async
    @EventListener
    public void handleNewWebsocketEvent(NewWebsocketEvent event) {
        if (dispatcherRequestorHolderService.isShutdown()) {
            return;
        }
        try {
            DispatcherRequestorHolderService.routeNewWebsocketEvent(event, JvmDispatcherLookupExtendedParams.JVM_DISPATCHER,
                url -> {
                    final DispatcherRequestorHolderService.Requesters requesters = dispatcherRequestorHolderService.dispatcherRequestorMap.get(url);
                    return requesters==null ? null : requesters.dispatcherRequestor()::consumeDispatcherEvent;
                },
                eventId::incrementAndGet);
        } catch (Throwable th) {
            log.error("01.870.010 Error while routing NewWebsocketEvent", th);
        }
    }
}
