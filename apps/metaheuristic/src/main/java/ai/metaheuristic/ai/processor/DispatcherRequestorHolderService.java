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

package ai.metaheuristic.ai.processor;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.dispatcher.event.events.NewWebsocketEvent;
import ai.metaheuristic.ai.functions.FunctionRepositoryProcessorService;
import ai.metaheuristic.ai.functions.FunctionRepositoryRequestor;
import ai.metaheuristic.ai.processor.processor_environment.JvmDispatcherLookupExtendedParams;
import ai.metaheuristic.ai.processor.processor_environment.ProcessorEnvironment;
import ai.metaheuristic.ai.shutdown.ProcessorShutdownInterface;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupExtendedParams;
import ai.metaheuristic.ai.yaml.ws_event.WebsocketEventParams;
import ai.metaheuristic.commons.comm.DispatcherExchange;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

import static ai.metaheuristic.ai.processor.ProcessorAndCoreData.DispatcherUrl;

/**
 * @author Serge
 * Date: 11/21/2020
 * Time: 10:40 AM
 *
 * <p>Error code prefix: {@code 01.869.} (unique to this class).
 */
@Service
//@EnableScheduling
@Slf4j
@Profile("processor")
public class DispatcherRequestorHolderService implements ProcessorShutdownInterface {

    private volatile boolean shutdown = false;

    public void shutdown() {
        shutdown = true;
        dispatcherRequestorMap.forEach((k,v) -> {
            log.warn("inform {}, {}  about shutdown", k.url, v.functionRepositoryRequestor.getClass().getSimpleName());
            v.functionRepositoryRequestor.shutdown();
            log.warn("inform {}, {}  about shutdown", k.url, v.processorKeepAliveRequestor.getClass().getSimpleName());
            v.processorKeepAliveRequestor.shutdown();
            log.warn("inform {}, {}  about shutdown", k.url, v.dispatcherRequestor.getClass().getSimpleName());
            v.dispatcherRequestor.shutdown();
        });
    }

    public boolean isShutdown() {
        return shutdown;
    }

    public record Requesters(DispatcherRequestor dispatcherRequestor,
                             ProcessorKeepAliveRequestor processorKeepAliveRequestor,
                             FunctionRepositoryRequestor functionRepositoryRequestor) {
    }
    public final Map<DispatcherUrl, Requesters> dispatcherRequestorMap = new HashMap<>();

    // plan 081: comm-jvm - the Dispatcher's push arrives as NewWebsocketEvent, not over STOMP
    private final boolean commJvm;
    private final AtomicLong jvmEventId = new AtomicLong();

    @Autowired
    public DispatcherRequestorHolderService(
        Globals globals,
        ProcessorService processorService,
        ProcessorTaskService processorTaskService,
        CurrentExecState currentExecState,
        ProcessorCommandProcessor processorCommandProcessor,
        ProcessorKeepAliveProcessor processorKeepAliveProcessor,
        ProcessorEnvironment processorEnvironment,
        FunctionRepositoryProcessorService functionRepositoryProcessorService,
        DispatcherExchange dispatcherExchange
    ) {
        this.commJvm = globals.activeProfilesSet.contains(Consts.COMM_JVM_PROFILE);

        for (Map.Entry<DispatcherUrl, DispatcherLookupExtendedParams.DispatcherLookupExtended> entry : processorEnvironment.getProcessorEnv().dispatcherLookupExtendedService().lookupExtendedMap.entrySet()) {
            final DispatcherLookupExtendedParams.DispatcherLookupExtended dispatcher = entry.getValue();
            final DispatcherRequestor dispatcherRequestor = new DispatcherRequestor(dispatcher.getDispatcherUrl(), globals,
                processorTaskService, processorService, processorEnvironment.getProcessorEnv().metadataParams(), currentExecState,
                processorEnvironment.getProcessorEnv().dispatcherLookupExtendedService(), processorCommandProcessor,
                // a comm-jvm Processor starts no STOMP client
                dispatcherExchange, !commJvm && globals.activeProfilesSet.contains(Consts.WEBSOCKET_PROFILE)
            );

            final ProcessorKeepAliveRequestor keepAliveRequestor = new ProcessorKeepAliveRequestor(
                    dispatcher.dispatcherUrl, globals, processorService, processorKeepAliveProcessor, processorEnvironment, dispatcherExchange);

            final FunctionRepositoryRequestor functionRepositoryRequestor = new FunctionRepositoryRequestor(dispatcher.dispatcherUrl, globals, processorEnvironment, functionRepositoryProcessorService, dispatcherExchange);

            dispatcherRequestorMap.put(dispatcher.dispatcherUrl, new Requesters(dispatcherRequestor, keepAliveRequestor, functionRepositoryRequestor));
        }
    }

    /**
     * plan 081: comm-jvm - the Dispatcher in this JVM publishes NewWebsocketEvent for new Tasks, the same event
     * DispatcherWebsocketService turns into a STOMP frame for remote Processors. It goes to the DispatcherRequestor of
     * the in-JVM Dispatcher, as the STOMP client hands that requestor a frame. Under comm-remote nothing is done here.
     */
    @Async
    @EventListener
    public void handleNewWebsocketEvent(NewWebsocketEvent event) {
        if (!commJvm || shutdown) {
            return;
        }
        try {
            routeNewWebsocketEvent(event, JvmDispatcherLookupExtendedParams.JVM_DISPATCHER,
                url -> {
                    final Requesters requesters = dispatcherRequestorMap.get(url);
                    return requesters==null ? null : requesters.dispatcherRequestor()::consumeDispatcherEvent;
                },
                jvmEventId::incrementAndGet);
        } catch (Throwable th) {
            log.error("01.869.010 Error while routing NewWebsocketEvent", th);
        }
    }

    /**
     * Hands the requestor of dispatcherUrl a WebsocketEventParams with the event's type and a new id; nothing is called
     * when that url has no requestor.
     */
    static void routeNewWebsocketEvent(NewWebsocketEvent event, DispatcherUrl dispatcherUrl,
            Function<DispatcherUrl, @Nullable Consumer<WebsocketEventParams>> consumerByUrl, LongSupplier eventId) {
        final Consumer<WebsocketEventParams> consumer = consumerByUrl.apply(dispatcherUrl);
        if (consumer==null) {
            return;
        }
        final WebsocketEventParams params = new WebsocketEventParams();
        params.type = event.type;
        params.eventId = eventId.getAsLong();
        consumer.accept(params);
    }

}
