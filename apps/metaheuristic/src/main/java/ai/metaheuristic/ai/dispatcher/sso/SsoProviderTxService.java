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

package ai.metaheuristic.ai.dispatcher.sso;

import ai.metaheuristic.ai.dispatcher.beans.SsoGroupMapping;
import ai.metaheuristic.ai.dispatcher.beans.SsoProvider;
import ai.metaheuristic.ai.dispatcher.repositories.SsoGroupMappingRepository;
import ai.metaheuristic.ai.dispatcher.repositories.SsoProviderRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * plan 079: the writes of MH_SSO_PROVIDER and MH_SSO_GROUP_MAPPING that must be one transaction - a provider and its
 * group mapping are stored together or not at all. Used by the {@code sso} module's bootstrap (item 18) and, from
 * Phase 12, its management API. In {@code srv}, with the tables it writes, so UTHv3 tests it against a real database.
 *
 * <p>Error code prefix: {@code 01.796.} (unique to this class).
 */
@Service
@Profile("dispatcher")
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class SsoProviderTxService {

    private final SsoProviderRepository ssoProviderRepository;
    private final SsoGroupMappingRepository ssoGroupMappingRepository;

    @Transactional(readOnly = true)
    public @Nullable SsoProvider findByEntityId(String entityId) {
        return ssoProviderRepository.findByEntityId(entityId);
    }

    /**
     * A new provider and its group mapping, in one transaction: a mapping that can't be stored (a repeated
     * (group value, company), a value too long) rolls the provider back too.
     *
     * @param mappings unsaved mappings; their PROVIDER_ID is set to the new provider's
     */
    @Transactional
    public SsoProvider createWithMappings(SsoProvider provider, List<SsoGroupMapping> mappings) {
        if (provider.id != null) {
            throw new IllegalArgumentException("01.796.010 createWithMappings() expects a new provider; got id=" + provider.id);
        }
        final SsoProvider saved = ssoProviderRepository.save(provider);
        for (SsoGroupMapping m : mappings) {
            if (m.id != null) {
                throw new IllegalArgumentException("01.796.020 createWithMappings() expects new mappings; got id=" + m.id);
            }
            m.providerId = saved.id;
            ssoGroupMappingRepository.save(m);
        }
        return saved;
    }
}
