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

package ai.metaheuristic.ai.processor.processor_environment;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.processor.ProcessorAndCoreData;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupExtendedParams;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupParamsYaml;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupParamsYamlUtils;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupParamsYamlV1;
import ai.metaheuristic.api.EnumsApi;

/**
 * plan 081: the lookup of a comm-jvm Processor - exactly one Dispatcher, the one in the Processor's own JVM.
 *
 * <p>Its identity URL is {@code http://localhost:64967} ({@link Consts#STANDALONE_PORT_NUMBER}) - the identity standalone and
 * the dev box use, so processorId, metadata and Task dirs carry over. The same URL is its asset manager. No request leaves
 * the JVM, so there is no credential and no Authorization header.
 */
public class JvmDispatcherLookupExtendedParams extends DispatcherLookupExtendedParams {

    public static final String JVM_DISPATCHER_URL = "http://localhost:" + Consts.STANDALONE_PORT_NUMBER;
    public static final ProcessorAndCoreData.DispatcherUrl JVM_DISPATCHER = new ProcessorAndCoreData.DispatcherUrl(JVM_DISPATCHER_URL);

    public JvmDispatcherLookupExtendedParams() {
        // comm-jvm calls the Dispatcher's services directly - nothing carries an Authorization header
        super(getDispatcherLookupParamsYaml(), lookup -> null);
    }

    private static DispatcherLookupParamsYaml getDispatcherLookupParamsYaml() {
        DispatcherLookupParamsYamlV1.DispatcherLookupV1 lookup = new DispatcherLookupParamsYamlV1.DispatcherLookupV1();
        DispatcherLookupParamsYamlV1 dispatcherLookupConfig = new DispatcherLookupParamsYamlV1();
        dispatcherLookupConfig.dispatchers.add(lookup);

        lookup.signatureRequired = false;
        lookup.url = JVM_DISPATCHER_URL;
        lookup.disabled = false;
        lookup.lookupType = Enums.DispatcherLookupType.direct;
        lookup.authType = EnumsApi.AuthType.basic;
        lookup.taskProcessingTime = "";
        lookup.publicKey = null;
        lookup.priority = 1;

        // the round trip upgrades V1 to the current version, which adds the asset manager with the Dispatcher's url
        final String s = DispatcherLookupParamsYamlUtils.BASE_YAML_UTILS.toString(dispatcherLookupConfig);
        return DispatcherLookupParamsYamlUtils.BASE_YAML_UTILS.to(s);
    }
}
