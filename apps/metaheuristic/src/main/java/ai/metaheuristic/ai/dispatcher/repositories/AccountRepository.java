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

package ai.metaheuristic.ai.dispatcher.repositories;

import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.api.data.account.SimpleAccount;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * User: Serg
 * Date: 13.07.2017
 * Time: 15:41
 */
@Repository
@Transactional
@Profile("dispatcher")
public interface AccountRepository extends CrudRepository<Account, Long> {

    @Override
    @Modifying
    @Query(value="delete from Account t where t.id=:id")
    void deleteById(Long id);

    @Nullable
    @Query(value="select a from Account a where a.id=:id")
    Account findByIdForUpdate(Long id);

    @Transactional(readOnly = true)
    @Nullable
    Account findByUsername(String username);

    @Transactional(readOnly = true)
    Page<Account> findAll(Pageable pageable);

    @Transactional(readOnly = true)
    @Query(value="select new ai.metaheuristic.api.data.account.SimpleAccount(a.id, a.companyId, a.username, r.publicName, a.enabled, a.createdOn, r.updatedOn, a.roles) " +
            " from Account a, AccountRevision r" +
            " where r.id = a.headRevisionId and a.companyId=:companyUniqueId")
    Page<SimpleAccount> findAllByCompanyUniqueId(Pageable pageable, Long companyUniqueId);

    @Transactional(readOnly = true)
    @Query(value="select a.username from Account a")
    List<String> findAllUsernames();

    /** plan 079: the external account of a subject (NameID, role ARN) in a company - at most one. */
    @Transactional(readOnly = true)
    @Nullable
    Account findByExtSubjectAndCompanyId(String extSubject, Long companyId);
}
