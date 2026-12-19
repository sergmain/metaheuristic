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
import ai.metaheuristic.ai.functions.FunctionRepositoryProcessorService;
import ai.metaheuristic.ai.functions.FunctionRepositoryRequestor;
import ai.metaheuristic.ai.processor.processor_environment.ProcessorEnvironment;
import ai.metaheuristic.ai.shutdown.ProcessorShutdownInterface;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupExtendedParams;
import ai.metaheuristic.commons.comm.DispatcherExchange;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

import static ai.metaheuristic.ai.processor.ProcessorAndCoreData.DispatcherUrl;

/**
 * @author Serge
 * Date: 11/21/2020
 * Time: 10:40 AM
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

        for (Map.Entry<DispatcherUrl, DispatcherLookupExtendedParams.DispatcherLookupExtended> entry : processorEnvironment.getProcessorEnv().dispatcherLookupExtendedService().lookupExtendedMap.entrySet()) {
            final DispatcherLookupExtendedParams.DispatcherLookupExtended dispatcher = entry.getValue();
            final DispatcherRequestor dispatcherRequestor = new DispatcherRequestor(dispatcher.getDispatcherUrl(), globals,
                processorTaskService, processorService, processorEnvironment.getProcessorEnv().metadataParams(), currentExecState,
                processorEnvironment.getProcessorEnv().dispatcherLookupExtendedService(), processorCommandProcessor,
                dispatcherExchange, globals.activeProfilesSet.contains(Consts.WEBSOCKET_PROFILE)
            );

            final ProcessorKeepAliveRequestor keepAliveRequestor = new ProcessorKeepAliveRequestor(
                    dispatcher.dispatcherUrl, globals, processorService, processorKeepAliveProcessor, processorEnvironment, dispatcherExchange);

            final FunctionRepositoryRequestor functionRepositoryRequestor = new FunctionRepositoryRequestor(dispatcher.dispatcherUrl, globals, processorEnvironment, functionRepositoryProcessorService, dispatcherExchange);

            dispatcherRequestorMap.put(dispatcher.dispatcherUrl, new Requesters(dispatcherRequestor, keepAliveRequestor, functionRepositoryRequestor));
        }
    }

}
