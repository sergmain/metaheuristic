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

import ai.metaheuristic.ai.dispatcher.beans.ExecContextSegmentVariableState;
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
 * Variable-state records of ExecContext segments (076-EXEC-CONTEXT-SEGMENT-SPLIT-PLAN): one per segment.
 */
@Repository
@Profile("dispatcher")
public interface ExecContextSegmentVariableStateRepository extends CrudRepository<ExecContextSegmentVariableState, Long> {

    @Nullable
    @Query(value="select v from ExecContextSegmentVariableState v where v.execContextSegmentId=:execContextSegmentId")
    ExecContextSegmentVariableState findByExecContextSegmentId(Long execContextSegmentId);

    @Query(value="select v from ExecContextSegmentVariableState v where v.execContextSegmentId in (:execContextSegmentIds)")
    List<ExecContextSegmentVariableState> findAllByExecContextSegmentIdIn(Collection<Long> execContextSegmentIds);

    /** 076 Phase 7: (segment id, variable-state-record id) of the given segments - what a lock set is resolved from. */
    @Query(value="select v.execContextSegmentId, v.id from ExecContextSegmentVariableState v where v.execContextSegmentId in (:execContextSegmentIds)")
    List<Object[]> findIdsByExecContextSegmentIdIn(Collection<Long> execContextSegmentIds);

    /** One page of variable-state-record ids of an ExecContext, by id (no unbounded read, plan 041 decision 3). */
    @Query(value="select v.id from ExecContextSegmentVariableState v where v.execContextId=:execContextId order by v.id")
    List<Long> findIdsPageByExecContextId(Pageable pageable, Long execContextId);

    /** Number of variable-state records of an ExecContext (part of the change-detection version, decision 2.2.7). */
    @Query(value="select count(v.id) from ExecContextSegmentVariableState v where v.execContextId=:execContextId")
    long countByExecContextId(Long execContextId);

    /** Sum of the variable-state records' {@code VERSION}s, null without records (decision 2.2.7). */
    @Nullable
    @Query(value="select sum(v.version) from ExecContextSegmentVariableState v where v.execContextId=:execContextId")
    Long sumVersionByExecContextId(Long execContextId);

    @Modifying
    @Query(value="delete from ExecContextSegmentVariableState v where v.id in (:ids)")
    void deleteByIds(List<Long> ids);

    /** Deletes the variable-state records of the given segments (a segment is deleted with its part records, decision 2.2.2). */
    @Modifying
    @Query(value="delete from ExecContextSegmentVariableState v where v.execContextSegmentId in (:execContextSegmentIds)")
    void deleteByExecContextSegmentIds(Collection<Long> execContextSegmentIds);
}
