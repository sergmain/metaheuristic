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

import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentTaskState;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * Task-state records of ExecContext segments (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN): one per segment.
 */
@Repository
@Profile("dispatcher")
public interface ExecContextSegmentTaskStateRepository extends CrudRepository<ExecContextSegmentTaskState, Long> {

    @Nullable
    @Query(value="select t from ExecContextSegmentTaskState t where t.execContextSegmentId=:execContextSegmentId")
    ExecContextSegmentTaskState findByExecContextSegmentId(Long execContextSegmentId);

    @Query(value="select t from ExecContextSegmentTaskState t where t.execContextSegmentId in (:execContextSegmentIds)")
    List<ExecContextSegmentTaskState> findAllByExecContextSegmentIdIn(Collection<Long> execContextSegmentIds);

    /** 076 Phase 7: (segment id, task-state-record id) of the given segments - what a lock set is resolved from. */
    @Query(value="select t.execContextSegmentId, t.id from ExecContextSegmentTaskState t where t.execContextSegmentId in (:execContextSegmentIds)")
    List<Object[]> findIdsByExecContextSegmentIdIn(Collection<Long> execContextSegmentIds);

    /** One page of task-state-record ids of an ExecContext, by id (no unbounded read, plan 041 decision 3). */
    @Query(value="select t.id from ExecContextSegmentTaskState t where t.execContextId=:execContextId order by t.id")
    List<Long> findIdsPageByExecContextId(Pageable pageable, Long execContextId);

    /** Number of task-state records of an ExecContext (part of the change-detection version, decision 2.2.7). */
    @Query(value="select count(t.id) from ExecContextSegmentTaskState t where t.execContextId=:execContextId")
    long countByExecContextId(Long execContextId);

    /** Sum of the task-state records' {@code VERSION}s, null without records (decision 2.2.7). */
    @Nullable
    @Query(value="select sum(t.version) from ExecContextSegmentTaskState t where t.execContextId=:execContextId")
    Long sumVersionByExecContextId(Long execContextId);

    @Modifying
    @Query(value="delete from ExecContextSegmentTaskState t where t.id in (:ids)")
    void deleteByIds(List<Long> ids);

    /** Deletes the task-state records of the given segments (a segment is deleted with its part records, decision 2.2.2). */
    @Modifying
    @Query(value="delete from ExecContextSegmentTaskState t where t.execContextSegmentId in (:execContextSegmentIds)")
    void deleteByExecContextSegmentIds(Collection<Long> execContextSegmentIds);
}
