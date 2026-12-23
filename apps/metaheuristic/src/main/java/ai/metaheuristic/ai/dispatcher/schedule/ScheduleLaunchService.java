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
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.event.events.LaunchScheduleRunEvent;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorTopLevelService;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRunRepository;
import ai.metaheuristic.ai.shutdown.ShutdownInterface;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import ai.metaheuristic.ai.yaml.schedule.ScheduleRunParams;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.commons.utils.threads.MultiTenantedQueue;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns a CLAIMED run of a schedule into an ExecContext, through the creation path which REST and MCP use.
 *
 * <p>The ExecContext and the link to it are committed together, so a run which is still CLAIMED has no ExecContext, and
 * launching it again is safe - after a failed attempt as well as after a crash.
 *
 * <p>❗ The creation path is called without the schedule's lock: it waits for the network.
 *
 * <p>Error code prefix: {@code 01.876.} (unique to this class).
 *
 * <p>Date: 12/22/2026
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ScheduleLaunchService implements ShutdownInterface {

    private final ScheduleService scheduleService;
    private final ScheduleTxService scheduleTxService;
    private final ScheduleRepository scheduleRepository;
    private final ScheduleRunRepository scheduleRunRepository;
    private final ExecContextCreatorTopLevelService execContextCreatorTopLevelService;

    private final MultiTenantedQueue<Long, LaunchScheduleRunEvent> launchQueue =
            new MultiTenantedQueue<>(100, Duration.ZERO, true, "ScheduleLaunch-", this::process);

    /** A method, not a public field: this bean is a proxy because of {@code @Async}, and a field read through it is null. */
    public MultiTenantedQueue<Long, LaunchScheduleRunEvent> getLaunchQueue() {
        return launchQueue;
    }

    /** What waits in the queue is still CLAIMED, the first tick after the next start hands it over again. */
    @Override
    public void shutdown() {
        launchQueue.shutdown();
    }

    @Override
    public boolean isShutdown() {
        return launchQueue.isShutdown();
    }

    @Async
    @EventListener
    public void handleLaunchScheduleRunEvent(LaunchScheduleRunEvent event) {
        putToQueue(event);
    }

    /** An event which waits in the queue already isn't added twice. */
    public void putToQueue(LaunchScheduleRunEvent event) {
        launchQueue.putToQueue(event);
    }

    private void process(LaunchScheduleRunEvent event) {
        if (isShutdown()) {
            return;
        }
        try {
            launch(event.runId(), System.currentTimeMillis());
        }
        catch (Throwable th) {
            // the run is still CLAIMED, the next tick hands it over again
            log.error("01.876.020 Error while launching run #" + event.runId() + " of schedule #" + event.scheduleId(), th);
        }
    }

    /**
     * One attempt to launch a run. It does nothing for a run which isn't CLAIMED any more, whose next attempt isn't due, or
     * while the hold is on - so an event which comes twice launches once.
     */
    public void launch(Long runId, long now) {
        final ScheduleRun run = scheduleRunRepository.findByIdNullable(runId);
        if (run == null || !ScheduleEnums.RunState.CLAIMED.name().equals(run.state) ||
                (run.nextAttemptOn != null && run.nextAttemptOn > now) || scheduleService.isOnHold()) {
            return;
        }
        final Schedule s = scheduleRepository.findByIdNullable(run.scheduleId);
        if (s == null) {
            return;
        }
        final ScheduleParams params = s.getScheduleParams();
        final ScheduleRunParams runParams = run.getScheduleRunParams();
        runParams.attempts++;
        runParams.errors = List.of();

        final List<String> errors = new ArrayList<>();
        try {
            final ScheduleUtils.Resolved resolved = scheduleService.resolve(params.sourceCodeUid, params.uidMatch, s.companyId);
            if (resolved.sourceCodeId() == null) {
                errors.add(resolved.error());
            }
            else {
                final List<Long> active = scheduleService.findActive(params.sourceCodeUid, params.uidMatch);
                if (active.size() >= params.instances) {
                    skip(run, runParams, active, now);
                    return;
                }
                runParams.sourceCodeId = resolved.sourceCodeId();
                runParams.sourceCodeUid = resolved.uid();
                runParams.firedOn = now;

                final ExecContextCreatorService.ExecContextCreationResult result = create(s, params, run, runParams);
                if (result.tooManyInstances) {
                    // the place was taken after the ExecContexts had been counted
                    skip(run, runParams, scheduleService.findActive(params.sourceCodeUid, params.uidMatch), now);
                    return;
                }
                if (!result.isErrorMessages()) {
                    log.info("01.876.040 run #{} of schedule #{} '{}' was launched, SourceCode '{}', ExecContext #{}",
                            run.id, s.id, s.name, runParams.sourceCodeUid, result.execContext.id);
                    return;
                }
                errors.addAll(result.getErrorMessagesAsList());
            }
        }
        catch (Throwable th) {
            log.error("01.876.060 Error while launching run #" + runId + " of schedule #" + s.id, th);
            errors.add("01.876.060 " + th.getClass().getSimpleName() + ": " + th.getMessage());
        }
        failed(s, run, runParams, errors, now);
    }

    private ExecContextCreatorService.ExecContextCreationResult create(
            Schedule s, ScheduleParams params, ScheduleRun run, ScheduleRunParams runParams) {
        //noinspection DataFlowIssue
        return execContextCreatorTopLevelService.createExecContextAndStart(
                runParams.sourceCodeId, new ExecContextApiData.UserExecContext(s.accountId, s.companyId), true, null,
                new ExecContextData.ExecContextCreationInfo(
                        "schedule '" + s.name + "' #" + s.id + ", run #" + run.id + ", scheduled " + ScheduleUtils.asInstant(run.scheduledOn)),
                ScheduleUtils.inputs(params.inputs, run.scheduledOn, runParams.firedOn, run.id),
                new ExecContextCreatorService.LaunchTerms(params.instances,
                        execContextId -> scheduleTxService.bindExecContext(run.id, execContextId, runParams)));
    }

    /** Somebody else holds the places. The occurrence is over, it isn't a failure. */
    private void skip(ScheduleRun run, ScheduleRunParams runParams, List<Long> active, long now) {
        runParams.firedOn = null;
        runParams.activeExecContextIds = active.stream().limit(ScheduleUtils.MAX_ACTIVE_IDS).toList();
        scheduleService.closeRun(run, ScheduleEnums.RunState.SKIPPED, runParams, now);
    }

    private void failed(Schedule s, ScheduleRun run, ScheduleRunParams runParams, List<String> errors, long now) {
        runParams.firedOn = null;
        runParams.errors = errors;
        final Long nextAttemptOn = ScheduleUtils.nextAttemptOn(runParams.attempts, now);
        if (nextAttemptOn == null) {
            scheduleService.closeRun(run, ScheduleEnums.RunState.LAUNCH_FAILED, runParams, now);
            return;
        }
        if (scheduleTxService.postponeLaunch(run.id, nextAttemptOn, runParams)) {
            log.warn("01.876.080 attempt {} to launch run #{} of schedule #{} '{}' failed, the next one is at {}, errors: {}",
                    runParams.attempts, run.id, s.id, s.name, ScheduleUtils.asInstant(nextAttemptOn), errors);
        }
    }
}
