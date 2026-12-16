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

import ai.metaheuristic.ai.dispatcher.beans.IamRoleMapping;
import org.springframework.context.annotation.Profile;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * plan 079, item 20: the IAM role mapping of machines on AWS.
 */
@Repository
@Transactional
@Profile("dispatcher")
public interface IamRoleMappingRepository extends CrudRepository<IamRoleMapping, Long> {

    @Transactional(readOnly = true)
    @Query(value="select m from IamRoleMapping m where m.roleArn=:roleArn order by m.id")
    List<IamRoleMapping> findByRoleArn(String roleArn);

    @Transactional(readOnly = true)
    @Query(value="select m from IamRoleMapping m order by m.id")
    List<IamRoleMapping> findAllOrdered();
}
