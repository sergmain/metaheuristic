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

package ai.metaheuristic.ai.dispatcher.schedule;

import ai.metaheuristic.ai.dispatcher.beans.Schedule;
import ai.metaheuristic.ai.dispatcher.beans.ScheduleRun;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRunRepository;
import ai.metaheuristic.ai.utils.TxUtils;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import ai.metaheuristic.ai.yaml.schedule.ScheduleRunParams;
import ai.metaheuristic.ai.yaml.schedule.ScheduleRunParamsUtils;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.exceptions.CommonRollbackException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every write of the scheduler. What is written was decided by the caller, outside the transaction.
 *
 * <p>Error code prefix: {@code 01.875.} (unique to this class).
 *
 * <p>Date: 12/22/2026
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ScheduleTxService {

    private final ScheduleRepository scheduleRepository;
    private final ScheduleRunRepository scheduleRunRepository;

    /** The columns of a schedule which a save writes. */
    public record Definition(Long companyId, Long accountId, String name, ScheduleEnums.State state, @Nullable Long nextFireOn, ScheduleParams params) {}

    @Transactional
    public Long create(Definition definition, long now) {
        final Schedule s = new Schedule();
        s.createdOn = now;
        return write(s, definition, now);
    }

    @Transactional
    public void update(Long scheduleId, Definition definition, boolean cancelClaimed, long now) {
        ScheduleSyncService.checkWriteLockPresent(scheduleId);
        write(get(scheduleId), definition, now);
        if (cancelClaimed) {
            scheduleRunRepository.cancelClaimed(scheduleId, now);
        }
    }

    @Transactional
    public void enable(Long scheduleId, @Nullable Long nextFireOn, long now) {
        ScheduleSyncService.checkWriteLockPresent(scheduleId);
        final Schedule s = get(scheduleId);
        final ScheduleParams params = s.getScheduleParams();
        params.failuresInRow = 0;
        params.disabledReason = null;
        s.updateParams(params);
        s.state = ScheduleEnums.State.ENABLED.name();
        s.nextFireOn = nextFireOn;
        s.updatedOn = now;
        scheduleRepository.save(s);
    }

    /** What is CLAIMED isn't launched any more. A COMPLETED schedule stays COMPLETED. */
    @Transactional
    public void disable(Long scheduleId, long now) {
        ScheduleSyncService.checkWriteLockPresent(scheduleId);
        final Schedule s = get(scheduleId);
        if (ScheduleEnums.State.ENABLED.name().equals(s.state)) {
            s.state = ScheduleEnums.State.DISABLED.name();
            s.updatedOn = now;
            scheduleRepository.save(s);
        }
        scheduleRunRepository.cancelClaimed(scheduleId, now);
    }

    /** ExecContexts stay. A launch in flight finds no record of its run and is rolled back. */
    @Transactional
    public void delete(Long scheduleId) {
        ScheduleSyncService.checkWriteLockPresent(scheduleId);
        scheduleRunRepository.deleteByScheduleId(scheduleId);
        scheduleRepository.deleteById(scheduleId);
    }

    @Transactional
    public Long createManualRun(Long scheduleId, long now) {
        ScheduleSyncService.checkWriteLockPresent(scheduleId);
        return createRun(scheduleId, ScheduleEnums.RunKind.MANUAL, now, ScheduleEnums.RunState.CLAIMED, new ScheduleRunParams(), now).id;
    }

    /**
     * CLAIMED -> LAUNCHED, inside the transaction which creates the ExecContext. When the run isn't CLAIMED any more - it was
     * cancelled, or its schedule deleted - the exception rolls the ExecContext back.
     */
    public void bindExecContext(Long runId, Long execContextId, ScheduleRunParams params) {
        TxUtils.checkTxExists();
        final int updated = scheduleRunRepository.toLaunched(runId, execContextId, ScheduleRunParamsUtils.BASE_UTILS.toString(params));
        if (updated != 1) {
            throw new CommonRollbackException("01.875.020 the run #" + runId + " of a schedule isn't CLAIMED any more, it won't be launched",
                    EnumsApi.OperationStatus.ERROR);
        }
    }

    /**
     * An occurrence is dealt with: its run and the next time of the schedule, together. So an occurrence is never lost and
     * never comes twice, whenever the Dispatcher dies.
     *
     * @param decision CLAIMED, SKIPPED or MISSED
     * @param mergeInto the run right before this one, when it has become the same - it stands for both of them; null - a new run
     * @return id of the run
     */
    @Transactional
    public Long fire(
            Long scheduleId, ScheduleEnums.RunState decision, long scheduledOn, ScheduleRunParams params, @Nullable Long mergeInto,
            ScheduleUtils.Fired fired, long now) {
        ScheduleSyncService.checkWriteLockPresent(scheduleId);
        final Schedule s = get(scheduleId);
        if (!fired.state().name().equals(s.state)) {
            s.state = fired.state().name();
            s.updatedOn = now;
        }
        s.nextFireOn = fired.nextFireOn();
        scheduleRepository.save(s);

        final ScheduleRun previous = mergeInto == null ? null : scheduleRunRepository.findByIdNullable(mergeInto);
        if (previous == null) {
            return createRun(scheduleId, ScheduleEnums.RunKind.TIMER, scheduledOn, decision, params, now).id;
        }
        previous.finishedOn = now;
        previous.updateParams(params);
        return scheduleRunRepository.save(previous).id;
    }

    /** @return false - the run isn't CLAIMED any more */
    @Transactional
    public boolean postponeLaunch(Long runId, long nextAttemptOn, ScheduleRunParams params) {
        return scheduleRunRepository.toNextAttempt(runId, nextAttemptOn, ScheduleRunParamsUtils.BASE_UTILS.toString(params)) == 1;
    }

    /**
     * The end of a run and what follows from it for its schedule, together.
     *
     * @param run as it was read, in the state it leaves
     * @return false - somebody else moved the run out of that state, nothing was written
     */
    @Transactional
    public boolean closeRun(
            ScheduleRun run, ScheduleEnums.RunState outcome, long finishedOn, ScheduleRunParams params, ScheduleUtils.Closing closing, long now) {
        ScheduleSyncService.checkWriteLockPresent(run.scheduleId);
        if (scheduleRunRepository.close(run.id, run.state, outcome.name(), finishedOn, ScheduleRunParamsUtils.BASE_UTILS.toString(params)) != 1) {
            return false;
        }
        final Schedule s = get(run.scheduleId);
        final boolean stateChanged = !closing.state().name().equals(s.state);

        final ScheduleParams sp = s.getScheduleParams();
        sp.failuresInRow = closing.failuresInRow();
        sp.disabledReason = closing.disabledReason();
        s.updateParams(sp);
        s.state = closing.state().name();
        s.nextFireOn = closing.nextFireOn();
        if (stateChanged) {
            s.updatedOn = now;
        }
        scheduleRepository.save(s);

        // as when a person disables it: what is CLAIMED isn't launched any more
        if (stateChanged && closing.state() == ScheduleEnums.State.DISABLED) {
            scheduleRunRepository.cancelClaimed(run.scheduleId, now);
        }
        return true;
    }

    /** Without the schedule's lock: a closed run isn't changed by anybody, except the newest one, and that one is kept. */
    @Transactional
    public int deleteOldRuns(Long scheduleId, Long beforeRunId, long finishedBefore) {
        return scheduleRunRepository.deleteOld(scheduleId, beforeRunId, finishedBefore);
    }

    private ScheduleRun createRun(
            Long scheduleId, ScheduleEnums.RunKind kind, long scheduledOn, ScheduleEnums.RunState state, ScheduleRunParams params, long now) {
        TxUtils.checkTxExists();
        final ScheduleRun r = new ScheduleRun();
        r.scheduleId = scheduleId;
        r.kind = kind.name();
        r.scheduledOn = scheduledOn;
        r.state = state.name();
        r.createdOn = now;
        r.finishedOn = state.isOpen() ? null : now;
        r.updateParams(params);
        return scheduleRunRepository.save(r);
    }

    private Long write(Schedule s, Definition definition, long now) {
        TxUtils.checkTxExists();
        s.companyId = definition.companyId;
        s.accountId = definition.accountId;
        s.name = definition.name;
        s.state = definition.state.name();
        s.nextFireOn = definition.nextFireOn;
        s.updatedOn = now;
        s.updateParams(definition.params);
        return scheduleRepository.save(s).id;
    }

    private Schedule get(Long scheduleId) {
        final Schedule s = scheduleRepository.findByIdNullable(scheduleId);
        if (s == null) {
            throw new IllegalStateException("01.875.040 schedule #" + scheduleId + " wasn't found");
        }
        return s;
    }
}
