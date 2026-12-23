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

import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.Schedule;
import ai.metaheuristic.ai.dispatcher.beans.ScheduleRun;
import ai.metaheuristic.ai.dispatcher.event.events.LaunchScheduleRunEvent;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRunRepository;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.shutdown.ShutdownInterface;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import ai.metaheuristic.ai.yaml.schedule.ScheduleRunParams;
import ai.metaheuristic.api.EnumsApi;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What happens when the clock ticks, once a minute: the runs whose ExecContext has ended are closed, the schedules which are
 * due are fired, and what waits for its launch is handed over to {@link ScheduleLaunchService}.
 *
 * <p>The time is always a parameter. Nothing here waits for a launch.
 *
 * <p>Error code prefix: {@code 01.877.} (unique to this class).
 *
 * <p>Date: 12/22/2026
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ScheduleTickService implements ShutdownInterface {

    private static final List<Integer> END_STATES =
            List.of(EnumsApi.ExecContextState.FINISHED.code, EnumsApi.ExecContextState.ERROR.code);

    private final ScheduleService scheduleService;
    private final ScheduleTxService scheduleTxService;
    private final ScheduleLaunchService scheduleLaunchService;
    private final ScheduleRepository scheduleRepository;
    private final ScheduleRunRepository scheduleRunRepository;
    private final ExecContextRepository execContextRepository;
    private final TaskRepository taskRepository;

    @Nullable
    private volatile Long lastTickOn = null;

    private volatile boolean shutdown = false;

    @Override
    public void shutdown() {
        shutdown = true;
    }

    @Override
    public boolean isShutdown() {
        return shutdown;
    }

    /** When the last tick was started; null - there was none since the start of the Dispatcher. */
    public @Nullable Long lastTickOn() {
        return lastTickOn;
    }

    /**
     * One tick. While the hold is on, runs are only closed. An error in one schedule doesn't stop the other ones.
     */
    public void tick(long now) {
        forEach("closing run", scheduleRunRepository.findIdsOfEnded(END_STATES), runId -> closeRun(runId, now));
        if (!scheduleService.isOnHold()) {
            forEach("firing schedule", scheduleRepository.findIdsOfDue(now), scheduleId -> fireSchedule(scheduleId, now));
            // also after a start of the Dispatcher, and for an event which was left in the queue
            for (LaunchScheduleRunEvent event : scheduleRunRepository.findWaitingForLaunch(now)) {
                scheduleLaunchService.putToQueue(event);
            }
        }
        lastTickOn = now;
    }

    private void forEach(String what, List<Long> ids, Consumer<Long> action) {
        for (Long id : ids) {
            if (isShutdown()) {
                return;
            }
            try {
                action.accept(id);
            }
            catch (Throwable th) {
                log.error("01.877.020 Error while " + what + " #" + id, th);
            }
        }
    }

    /** Closes a LAUNCHED run whose ExecContext has ended or was deleted; any other run is left alone. */
    public void closeRun(Long runId, long now) {
        final ScheduleRun run = scheduleRunRepository.findByIdNullable(runId);
        if (run == null || run.execContextId == null || !ScheduleEnums.RunState.LAUNCHED.name().equals(run.state)) {
            return;
        }
        final ExecContextImpl ec = execContextRepository.findByIdNullable(run.execContextId);
        final Map<Integer, Integer> taskCountByState = ec == null ? Map.of() : taskCountByState(ec.id);
        final ScheduleEnums.RunState outcome = ScheduleUtils.outcome(ec == null ? null : ec.state, taskCountByState);
        if (outcome == null) {
            return;
        }
        final ScheduleRunParams runParams = run.getScheduleRunParams();
        runParams.errorTasks = ScheduleUtils.errorTasks(taskCountByState);
        scheduleService.closeRun(run, outcome, runParams, ec == null || ec.completedOn == null ? now : ec.completedOn);
    }

    /** By the state of the Tasks of the ExecContext and of its child ExecContexts. */
    private Map<Integer, Integer> taskCountByState(Long execContextId) {
        return taskRepository.getTaskExecStates(execContextId).stream()
                .collect(Collectors.toMap(row -> ((Number) row[0]).intValue(), row -> ((Number) row[1]).intValue()));
    }

    /** Deals with what is due in a schedule: every occurrence since its next time becomes one run, launched or not. */
    public void fireSchedule(Long scheduleId, long now) {
        ScheduleSyncService.getWithSyncVoid(scheduleId, () -> {
            final Schedule s = scheduleRepository.findByIdNullable(scheduleId);
            if (s == null || !ScheduleEnums.State.ENABLED.name().equals(s.state) || s.nextFireOn == null || s.nextFireOn > now) {
                return;
            }
            final ScheduleParams params = s.getScheduleParams();
            final ScheduleCadenceUtils.Due due = ScheduleCadenceUtils.due(
                    params.cadence, s.createdOn, s.nextFireOn, params.endOn == null ? now : Math.min(now, params.endOn));

            final List<Long> active = scheduleService.findActive(params.sourceCodeUid, params.uidMatch);
            final ScheduleEnums.RunState decision =
                    ScheduleUtils.decide(params, due.scheduledOn(), now, active.size() + scheduleRunRepository.countClaimed(scheduleId));
            final ScheduleRun previous = decision == ScheduleEnums.RunState.CLAIMED ? null : findPrevious(scheduleId, decision);

            final Long runId = scheduleTxService.fire(scheduleId, decision, due.scheduledOn(),
                    toRunParams(previous, due, decision == ScheduleEnums.RunState.SKIPPED ? active : List.of()),
                    previous == null ? null : previous.id, ScheduleUtils.fired(params, s.createdOn, decision, now), now);

            log.info("01.877.040 schedule #{} '{}' has fired, scheduled on {}, occurrences: {}, run #{} is {}, active ExecContexts: {}",
                    scheduleId, s.name, ScheduleUtils.asInstant(due.scheduledOn()), due.count(), runId, decision, active);
        });
    }

    /** The newest run, if it is a timed one which has become the same: many skipped or missed ones in a row are one record. */
    private @Nullable ScheduleRun findPrevious(Long scheduleId, ScheduleEnums.RunState decision) {
        return scheduleRunRepository.findNewest(List.of(scheduleId)).stream()
                .filter(r -> ScheduleEnums.RunKind.TIMER.name().equals(r.kind) && decision.name().equals(r.state))
                .findFirst().orElse(null);
    }

    private static ScheduleRunParams toRunParams(@Nullable ScheduleRun previous, ScheduleCadenceUtils.Due due, List<Long> active) {
        final ScheduleRunParams params = previous == null ? new ScheduleRunParams() : previous.getScheduleRunParams();
        params.activeExecContextIds = Stream.concat(params.activeExecContextIds.stream(), active.stream())
                .distinct().limit(ScheduleUtils.MAX_ACTIVE_IDS).toList();
        if (previous == null) {
            params.count = due.count();
        }
        else {
            params.count += due.count();
            params.lastScheduledOn = due.scheduledOn();
        }
        return params;
    }
}
