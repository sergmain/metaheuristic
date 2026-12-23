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

import ai.metaheuristic.ai.dispatcher.beans.Schedule;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Date: 12/22/2026
 */
@Repository
@Profile("dispatcher")
public interface ScheduleRepository extends CrudRepository<Schedule, Long> {

    @Nullable
    @Transactional(readOnly = true)
    @Query(value="select s from Schedule s where s.id=:id")
    Schedule findByIdNullable(Long id);

    @Nullable
    @Transactional(readOnly = true)
    @Query(value="select s from Schedule s where s.companyId=:companyUniqueId and s.name=:name")
    Schedule findByCompanyIdAndName(Long companyUniqueId, String name);

    /** The schedules an occurrence of which is due. */
    @Transactional(readOnly = true)
    @Query(value="select s.id from Schedule s where s.state='ENABLED' and s.nextFireOn<=:now order by s.nextFireOn, s.id")
    List<Long> findIdsOfDue(long now);

    @Transactional(readOnly = true)
    @Query(value="select s from Schedule s where s.companyId=:companyUniqueId order by s.id desc")
    List<Schedule> findAllByCompanyId(Long companyUniqueId);
}
