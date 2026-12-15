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

import ai.metaheuristic.ai.dispatcher.beans.SsoProvider;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * plan 079: the SSO identity providers.
 */
@Repository
@Transactional
@Profile("dispatcher")
public interface SsoProviderRepository extends CrudRepository<SsoProvider, Long> {

    @Transactional(readOnly = true)
    @Nullable
    SsoProvider findByEntityId(String entityId);

    @Transactional(readOnly = true)
    @Query(value="select p from SsoProvider p where p.enabled=true order by p.id")
    List<SsoProvider> findAllEnabled();

    @Transactional(readOnly = true)
    @Query(value="select p from SsoProvider p order by p.id")
    List<SsoProvider> findAllOrdered();
}
