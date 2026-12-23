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

import ai.metaheuristic.ai.dispatcher.beans.ScheduleRun;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Date: 12/22/2026
 */
@Repository
@Profile("dispatcher")
public interface ScheduleRunRepository extends CrudRepository<ScheduleRun, Long> {

    @Nullable
    @Transactional(readOnly = true)
    @Query(value="select r from ScheduleRun r where r.id=:id")
    ScheduleRun findByIdNullable(Long id);

    /** Newest first. */
    @Transactional(readOnly = true)
    @Query(value="select r from ScheduleRun r where r.scheduleId=:scheduleId order by r.id desc")
    Slice<ScheduleRun> findByScheduleId(Pageable pageable, Long scheduleId);
}
