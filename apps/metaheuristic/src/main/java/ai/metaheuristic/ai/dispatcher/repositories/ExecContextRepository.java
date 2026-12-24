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

import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.api.data.exec_context.ExecContextsListItem;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Repository
@Profile("dispatcher")
public interface ExecContextRepository extends CrudRepository<ExecContextImpl, Long> {

    @Nullable
    @Transactional(readOnly = true)
    @Query(value="select e from ExecContextImpl e where e.id=:execContextId")
    ExecContextImpl findByIdNullable(Long execContextId);

    @Nullable
    @Query(value="select e.id from ExecContextImpl e where e.id=:execContextId")
    Long findIdById(Long execContextId);

    @Transactional(readOnly = true)
    @Query(value="select e.id, e.params from ExecContextImpl e where e.id in :ids")
    List<Object[]> findIdAndParamsByIdIn(List<Long> ids);

    @Override
    @Modifying
    @Query(value="delete from ExecContextImpl t where t.id=:id")
    void deleteById(Long id);

    @Query(value="select w.id, w.state from ExecContextImpl w ")
    @Transactional(readOnly = true)
    List<Object[]> findAllExecStates();

    @Query(value="select w.state from ExecContextImpl w where w.id=:execContextId")
    @Transactional(readOnly = true)
    Optional<Integer> findState(Long execContextId);

    @Query(value="select w.id from ExecContextImpl w")
    @Transactional(readOnly = true)
    List<Long> findAllIds();

    /** Id and SourceCode's id of those of the ExecContexts which exist. */
    @Query(value="select w.id, w.sourceCodeId from ExecContextImpl w where w.id in :ids")
    @Transactional(readOnly = true)
    List<Object[]> findIdAndSourceCodeId(Collection<Long> ids);

    @Query(value="select e from ExecContextImpl e where e.latch is not null and e.latch <> ''")
    @Transactional(readOnly = true)
    List<ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl> findAllWithNonEmptyLatch();

    @Query(value="select w.id from ExecContextImpl w where w.rootExecContextId=:rootExecContextId")
    @Transactional(readOnly = true)
    List<Long> findAllRelatedExecContextIds(Long rootExecContextId);

    // ai.metaheuristic.api.EnumsApi.ExecContextState
    // STARTED(3),         // started
    @Query(value="select w.id from ExecContextImpl w where w.state=3")
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    List<Long> findAllStartedIds();

    @Query(value="select sc.id from ExecContextImpl e, SourceCodeImpl sc where e.sourceCodeId=sc.id and e.state=:execState")
    List<Long> findAllSourceCodeIdsByExecState(int execState);

    @Query(value="select distinct e.sourceCodeId from ExecContextImpl e where e.state in :execStates")
    @Transactional(readOnly = true)
    List<Long> findAllSourceCodeIdsByExecStates(Collection<Integer> execStates);

    @Query(value="select e.id from ExecContextImpl e where e.state=:execState")
    List<Long> findIdsByExecState(int execState);

    /**
     * One row per ExecContext in one of execStates: its sourceCodeId followed by the columns of
     * ExecContextsListItem - sourceCodeId, id, createdOn, valid, completedOn, state - and its rootExecContextId, null for
     * a root. Newest first.
     * Rows are turned into ExecContextsListItem by SourceCodeUtils.groupListItemsBySourceCodeId(), the parents of the
     * ExecContexts which have one are found by SourceCodeUtils.rootIdsOf() and parentsOf(). Which of them hold a place of
     * a SourceCode is decided by ScheduleUtils.activeExecContextIds()
     */
    @Query(value="select e.sourceCodeId, e.id, e.createdOn, e.valid, e.completedOn, e.state, e.rootExecContextId from ExecContextImpl e " +
            "where e.state in :execStates order by e.createdOn desc")
    @Transactional(readOnly = true)
    List<Object[]> findAllListItemsWithSourceCodeIdByExecStates(Collection<Integer> execStates);

/*
    ERROR(-2),          // some error in configuration
    UNKNOWN(-1),        // unknown state
    NONE(0),            // just created execContext
    PRODUCING(1),       // producing was just started
    NOT_USED_ANYMORE(2),        // former 'PRODUCED' status
    STARTED(3),         // started
    STOPPED(4),         // stopped

*/
    // plan 083: only top ExecContexts are counted, a child one doesn't hold a place
    @Query(value="select count(e) from SourceCodeImpl sc, ExecContextImpl e where e.state in (1, 3, 4) and e.rootExecContextId is null " +
            "and sc.uid=:sourceCodeUid and sc.id=e.sourceCodeId")
    int countInProgress(String sourceCodeUid);

    @Query(value="select e.id from ExecContextImpl e where e.sourceCodeId=:sourceCodeId")
//    @Transactional(readOnly = true)
    List<Long> findIdsBySourceCodeId(Long sourceCodeId);

    @Query(value="select e from ExecContextImpl e where e.sourceCodeId=:sourceCodeId")
    List<ExecContextImpl> findBySourceCodeId(Long sourceCodeId);

//    @Transactional(readOnly = true)
    @Query(value="select new ai.metaheuristic.api.data.exec_context.ExecContextsListItem(" +
            "b.id, b.createdOn, b.valid, b.completedOn, b.state ) " +
            "from ExecContextImpl b " +
            "where b.sourceCodeId=:sourceCodeId " +
            "order by b.createdOn desc ")
    Slice<ExecContextsListItem> findBySourceCodeIdOrderByCreatedOnDesc(Pageable pageable, Long sourceCodeId);

    // 041 Phase 21: findExecContextTaskStateIds / findExecContextVariableStateIds / findExecContextGraphIds are gone
    // with the whole-ExecContext records (their only reader was the orphan-record cleaner)

}
