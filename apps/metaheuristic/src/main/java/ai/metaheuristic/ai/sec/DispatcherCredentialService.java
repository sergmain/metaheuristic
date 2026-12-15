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

package ai.metaheuristic.ai.sec;

import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupParamsYaml;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.threea.spi.MhDispatcherCredentialProvider;
import ai.metaheuristic.threea.spi.MhDispatcherCredentialRequest;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Processor side of 3A (plan 079): the {@code Authorization} header of a request to a Dispatcher, from the
 * {@link MhDispatcherCredentialProvider} that serves the auth type of that Dispatcher's lookup. A lookup without an
 * auth type is {@code basic}.
 *
 * <p>Error code prefix: {@code 01.791.} (unique to this class).
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Service
public class DispatcherCredentialService {

    private final Map<String, MhDispatcherCredentialProvider> providers;

    public DispatcherCredentialService(List<MhDispatcherCredentialProvider> providers) {
        final Map<String, MhDispatcherCredentialProvider> map = new HashMap<>();
        for (MhDispatcherCredentialProvider provider : providers) {
            final MhDispatcherCredentialProvider other = map.putIfAbsent(provider.authType(), provider);
            if (other != null) {
                throw new IllegalStateException("01.791.010 two MhDispatcherCredentialProviders serve the auth type '" +
                        provider.authType() + "': " + other.getClass().getName() + ", " + provider.getClass().getName());
            }
        }
        this.providers = Map.copyOf(map);
    }

    public String authorizationHeader(DispatcherLookupParamsYaml.DispatcherLookup lookup) {
        final String authType = (lookup.authType == null ? EnumsApi.AuthType.basic : lookup.authType).name();
        final MhDispatcherCredentialProvider provider = providers.get(authType);
        if (provider == null) {
            throw new IllegalStateException("01.791.020 no MhDispatcherCredentialProvider serves the auth type '" + authType +
                    "' of the dispatcher " + lookup.url + ", known auth types: " + providers.keySet());
        }
        return provider.authorizationHeader(new MhDispatcherCredentialRequest(lookup.url, lookup.restUsername, lookup.restPassword));
    }
}
