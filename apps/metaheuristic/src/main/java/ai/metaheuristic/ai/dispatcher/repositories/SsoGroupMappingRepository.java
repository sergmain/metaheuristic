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

package ai.metaheuristic.ai.dispatcher.repositories;

import ai.metaheuristic.ai.dispatcher.beans.SsoGroupMapping;
import org.springframework.context.annotation.Profile;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

/**
 * plan 079: the group mapping of the SSO providers.
 */
@Repository
@Transactional
@Profile("dispatcher")
public interface SsoGroupMappingRepository extends CrudRepository<SsoGroupMapping, Long> {

    @Transactional(readOnly = true)
    @Query(value="select m from SsoGroupMapping m where m.providerId=:providerId order by m.id")
    List<SsoGroupMapping> findByProviderId(Long providerId);

    @Transactional(readOnly = true)
    @Query(value="select m from SsoGroupMapping m where m.providerId=:providerId and m.groupValue in :groupValues order by m.id")
    List<SsoGroupMapping> findByProviderIdAndGroupValues(Long providerId, Collection<String> groupValues);
}
