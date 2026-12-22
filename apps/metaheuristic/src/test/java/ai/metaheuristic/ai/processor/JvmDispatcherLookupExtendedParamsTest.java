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

import ai.metaheuristic.ai.processor.processor_environment.JvmDispatcherLookupExtendedParams;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupExtendedParams;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupParamsYaml;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 081, Phase 9 - the synthetic lookup of a comm-jvm Processor.
 */
@Execution(ExecutionMode.CONCURRENT)
public class JvmDispatcherLookupExtendedParamsTest {

    private static final String URL = "http://localhost:64967";

    @Test
    public void test_oneDispatcher_withTheStandaloneIdentity() {
        final JvmDispatcherLookupExtendedParams params = new JvmDispatcherLookupExtendedParams();

        assertEquals(1, params.lookupExtendedMap.size());
        final DispatcherLookupExtendedParams.DispatcherLookupExtended dispatcher =
            params.lookupExtendedMap.get(new ProcessorAndCoreData.DispatcherUrl(URL));
        assertNotNull(dispatcher, "lookup for " + URL + ", actual: " + params.lookupExtendedMap.keySet());
        assertEquals(URL, dispatcher.dispatcherLookup.url);
        assertEquals(URL, JvmDispatcherLookupExtendedParams.JVM_DISPATCHER_URL);
        assertEquals(new ProcessorAndCoreData.DispatcherUrl(URL), JvmDispatcherLookupExtendedParams.JVM_DISPATCHER);
        assertFalse(dispatcher.dispatcherLookup.disabled);
        assertEquals(List.of(new ProcessorAndCoreData.DispatcherUrl(URL)), params.getAllEnabledDispatchers());
    }

    @Test
    public void test_noSignatureAndNoAuthHeader() {
        final JvmDispatcherLookupExtendedParams params = new JvmDispatcherLookupExtendedParams();
        final DispatcherLookupExtendedParams.DispatcherLookupExtended dispatcher =
            params.lookupExtendedMap.get(new ProcessorAndCoreData.DispatcherUrl(URL));
        assertNotNull(dispatcher);

        assertFalse(dispatcher.dispatcherLookup.signatureRequired);
        assertNull(dispatcher.authHeader());
        assertNull(dispatcher.getPublicKey());
    }

    @Test
    public void test_theDispatcherIsItsOwnAssetManager() {
        final JvmDispatcherLookupExtendedParams params = new JvmDispatcherLookupExtendedParams();
        final DispatcherLookupExtendedParams.DispatcherLookupExtended dispatcher =
            params.lookupExtendedMap.get(new ProcessorAndCoreData.DispatcherUrl(URL));
        assertNotNull(dispatcher);

        assertEquals(URL, dispatcher.dispatcherLookup.assetManagerUrl);
        final DispatcherLookupParamsYaml.AssetManager assetManager = params.getAssetManager(new ProcessorAndCoreData.AssetManagerUrl(URL));
        assertNotNull(assetManager);
        assertEquals(URL, assetManager.url);
    }
}
