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
import ai.metaheuristic.ai.dispatcher.event.events.LaunchScheduleRunEvent;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

/**
 * Every way out of the state CLAIMED is one conditional update here, and the number of updated records decides: 0 - somebody
 * else was faster, and the caller has to give up what it was doing.
 *
 * <p>Date: 12/22/2026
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

    /** The newest run of each of the schedules. */
    @Transactional(readOnly = true)
    @Query(value="select r from ScheduleRun r where r.id in " +
            "(select max(r1.id) from ScheduleRun r1 where r1.scheduleId in :scheduleIds group by r1.scheduleId)")
    List<ScheduleRun> findNewest(Collection<Long> scheduleIds);

    /** The LAUNCHED runs whose ExecContext is in one of the states or doesn't exist any more. */
    @Transactional(readOnly = true)
    @Query(value="select r.id from ScheduleRun r left join ExecContextImpl e on e.id=r.execContextId " +
            "where r.state='LAUNCHED' and (e.id is null or e.state in :endStates) order by r.id")
    List<Long> findIdsOfEnded(Collection<Integer> endStates);

    /** The CLAIMED runs whose next attempt to launch is due. */
    @Transactional(readOnly = true)
    @Query(value="select new ai.metaheuristic.ai.dispatcher.event.events.LaunchScheduleRunEvent(r.scheduleId, r.id) from ScheduleRun r " +
            "where r.state='CLAIMED' and (r.nextAttemptOn is null or r.nextAttemptOn<=:now) order by r.id")
    List<LaunchScheduleRunEvent> findWaitingForLaunch(long now);

    @Transactional(readOnly = true)
    @Query(value="select count(r) from ScheduleRun r where r.scheduleId=:scheduleId and r.state='CLAIMED'")
    int countClaimed(Long scheduleId);

    /** The timed runs of a schedule which are still going. */
    @Transactional(readOnly = true)
    @Query(value="select count(r) from ScheduleRun r where r.scheduleId=:scheduleId and r.kind='TIMER' and r.state in ('CLAIMED', 'LAUNCHED')")
    int countOpenTimed(Long scheduleId);

    /** Newest first. */
    @Transactional(readOnly = true)
    @Query(value="select r.id from ScheduleRun r where r.scheduleId=:scheduleId order by r.id desc")
    List<Long> findIds(Pageable pageable, Long scheduleId);

    /** The runs whose ExecContext ran to its end, newest first. */
    @Transactional(readOnly = true)
    @Query(value="select r.id from ScheduleRun r where r.scheduleId=:scheduleId and r.state in ('FINISHED', 'FINISHED_WITH_ERRORS') order by r.id desc")
    List<Long> findFinishedIds(Pageable pageable, Long scheduleId);

    /** The ExecContexts of finished runs older than {@code beforeRunId}, which are in one of the states, the oldest run first. */
    @Transactional(readOnly = true)
    @Query(value="select e.id from ScheduleRun r, ExecContextImpl e where r.scheduleId=:scheduleId and r.id<:beforeRunId " +
            "and r.state in ('FINISHED', 'FINISHED_WITH_ERRORS') and e.id=r.execContextId and e.state in :states order by r.id")
    List<Long> findExecContextIdsOfFinished(Long scheduleId, Long beforeRunId, Collection<Integer> states);

    /** Closed runs without an ExecContext. */
    @Modifying
    @Query(value="delete from ScheduleRun r where r.scheduleId=:scheduleId and r.id<:beforeRunId and r.finishedOn<:finishedBefore " +
            "and r.state not in ('CLAIMED', 'LAUNCHED') and not exists (select e.id from ExecContextImpl e where e.id=r.execContextId)")
    int deleteOld(Long scheduleId, Long beforeRunId, long finishedBefore);

    /** CLAIMED -> LAUNCHED. */
    @Modifying
    @Query(value="update ScheduleRun r set r.state='LAUNCHED', r.execContextId=:execContextId, r.nextAttemptOn=null, r.params=:params, " +
            "r.version=r.version+1 where r.id=:id and r.state='CLAIMED'")
    int toLaunched(Long id, Long execContextId, String params);

    /** The run stays CLAIMED, its launch is tried again later. */
    @Modifying
    @Query(value="update ScheduleRun r set r.nextAttemptOn=:nextAttemptOn, r.params=:params, " +
            "r.version=r.version+1 where r.id=:id and r.state='CLAIMED'")
    int toNextAttempt(Long id, long nextAttemptOn, String params);

    /** From CLAIMED or LAUNCHED to a state in which the run is over. */
    @Modifying
    @Query(value="update ScheduleRun r set r.state=:to, r.finishedOn=:finishedOn, r.nextAttemptOn=null, r.params=:params, " +
            "r.version=r.version+1 where r.id=:id and r.state=:from")
    int close(Long id, String from, String to, long finishedOn, String params);

    /** CLAIMED -> CANCELLED, every run of the schedule. */
    @Modifying
    @Query(value="update ScheduleRun r set r.state='CANCELLED', r.finishedOn=:finishedOn, r.nextAttemptOn=null, " +
            "r.version=r.version+1 where r.scheduleId=:scheduleId and r.state='CLAIMED'")
    int cancelClaimed(Long scheduleId, long finishedOn);

    @Modifying
    @Query(value="delete from ScheduleRun r where r.scheduleId=:scheduleId")
    void deleteByScheduleId(Long scheduleId);
}
