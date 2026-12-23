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
import ai.metaheuristic.ai.dispatcher.beans.SourceCodeImpl;
import ai.metaheuristic.ai.dispatcher.data.ScheduleData;
import ai.metaheuristic.ai.dispatcher.data.SourceCodeData;
import ai.metaheuristic.ai.dispatcher.dispatcher_params.DispatcherParamsTopLevelService;
import ai.metaheuristic.ai.dispatcher.event.events.LaunchScheduleRunEvent;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRunRepository;
import ai.metaheuristic.ai.dispatcher.repositories.SourceCodeRepository;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeSelectorService;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import ai.metaheuristic.ai.yaml.schedule.ScheduleRunParams;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.OperationStatusRest;
import ai.metaheuristic.api.data.SourceCodeGraph;
import ai.metaheuristic.api.data.source_code.SourceCodeStoredParamsYaml;
import ai.metaheuristic.api.dispatcher.SourceCode;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.account.UserContext;
import ai.metaheuristic.commons.graph.source_code_graph.SourceCodeGraphFactory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Schedules as people and agents see them: saved, enabled, disabled, run by hand, deleted and read. It checks and decides;
 * what is decided is written by {@link ScheduleTxService} under the schedule's lock.
 *
 * <p>Error code prefix: {@code 01.874.} (unique to this class).
 *
 * <p>Date: 12/22/2026
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ScheduleService {

    private static final String ON_HOLD_META = "mh.schedules-on-hold";
    private static final int MAX_NAME_BYTES = 100;
    private static final int NEXT_TIMES = 5;

    private static final List<Integer> ACTIVE_STATES =
            List.of(EnumsApi.ExecContextState.STARTED.code, EnumsApi.ExecContextState.STOPPED.code);

    private final ScheduleRepository scheduleRepository;
    private final ScheduleRunRepository scheduleRunRepository;
    private final ScheduleTxService scheduleTxService;
    private final SourceCodeSelectorService sourceCodeSelectorService;
    private final SourceCodeRepository sourceCodeRepository;
    private final ExecContextRepository execContextRepository;
    private final DispatcherParamsTopLevelService dispatcherParamsTopLevelService;
    private final ApplicationEventPublisher eventPublisher;

    // --- writes

    /**
     * Saves a schedule: the one with the id, or the one of the company with the name, or a new one. The next time is
     * computed again by every save.
     */
    public ScheduleData.ScheduleResult save(ScheduleData.SaveRequest request, UserContext context) {
        final long now = System.currentTimeMillis();
        final List<String> errors = checkFields(request);
        errors.addAll(checkSourceCode(request, context.getCompanyId(), now));

        final CadenceAndEnd cadence = toCadence(request.cadence());
        errors.addAll(ScheduleCadenceUtils.check(cadence.cadence, cadence.endOn, now));
        if (!errors.isEmpty()) {
            return new ScheduleData.ScheduleResult(errors);
        }

        final Schedule existing = request.id() == null
                ? scheduleRepository.findByCompanyIdAndName(context.getCompanyId(), request.name().strip())
                : find(request.id(), context);
        if (existing == null && request.id() != null) {
            return new ScheduleData.ScheduleResult(List.of(notFound(request.id())));
        }

        final ScheduleParams params = toParams(request, cadence);
        try {
            final ScheduleData.ScheduleResult result = existing == null
                    ? create(request, params, context, now)
                    : ScheduleSyncService.getWithSync(existing.id, () -> update(existing.id, request, params, context, now));
            log.info("01.874.020 schedule '{}' of company #{} was saved by account #{}, errors: {}",
                    request.name(), context.getCompanyId(), context.getAccountId(), result.getErrorMessagesAsStr());
            return result;
        }
        catch (DataIntegrityViolationException e) {
            return new ScheduleData.ScheduleResult(List.of("01.874.040 the company has another schedule with the name '" + request.name().strip() + "'"));
        }
    }

    private ScheduleData.ScheduleResult create(ScheduleData.SaveRequest request, ScheduleParams params, UserContext context, long now) {
        final boolean production = ScheduleUtils.isProduction(params.inputs);
        final ScheduleEnums.State state = ScheduleUtils.stateAfterSave(null, false, production, request.enabled());
        final Long nextFireOn = ScheduleCadenceUtils.next(params.cadence, now, params.endOn, now);

        final Long id = scheduleTxService.create(new ScheduleTxService.Definition(
                context.getCompanyId(), context.getAccountId(), request.name().strip(), state, nextFireOn, params), now);

        final ScheduleData.ScheduleResult result = getSchedule(id, context);
        result.addInfoMessage("01.874.060 a new schedule was created, its state is " + state + explain(state, production, request.enabled()));
        return result;
    }

    private ScheduleData.ScheduleResult update(
            Long scheduleId, ScheduleData.SaveRequest request, ScheduleParams params, UserContext context, long now) {

        // read again: this time under the schedule's lock
        final Schedule s = find(scheduleId, context);
        if (s == null) {
            return new ScheduleData.ScheduleResult(List.of(notFound(scheduleId)));
        }
        final ScheduleParams old = s.getScheduleParams();
        final boolean wasProduction = ScheduleUtils.isProduction(old.inputs);
        final boolean production = ScheduleUtils.isProduction(params.inputs);
        final ScheduleEnums.State current = ScheduleEnums.State.valueOf(s.state);
        final ScheduleEnums.State state = ScheduleUtils.stateAfterSave(current, wasProduction, production, request.enabled());

        // written by MH, so a save keeps them; a COMPLETED schedule which goes on starts anew
        if (current != ScheduleEnums.State.COMPLETED) {
            params.failuresInRow = old.failuresInRow;
            params.disabledReason = old.disabledReason;
        }
        // a run which was CLAIMED before the save would be launched with the new definition
        final boolean cancelClaimed = (state == ScheduleEnums.State.DISABLED && current != ScheduleEnums.State.DISABLED) || (production && !wasProduction);

        scheduleTxService.update(scheduleId, new ScheduleTxService.Definition(
                s.companyId, context.getAccountId(), request.name().strip(), state,
                nextFireOn(scheduleId, params, s.createdOn, now), params), cancelClaimed, now);

        final ScheduleData.ScheduleResult result = getSchedule(scheduleId, context);
        result.addInfoMessage("01.874.080 the existing schedule #" + scheduleId + " was changed, its state is " + state +
                explain(state, production, request.enabled()));
        return result;
    }

    private static String explain(ScheduleEnums.State state, boolean production, boolean enabled) {
        if (state != ScheduleEnums.State.DISABLED || !enabled) {
            return "";
        }
        return production
                ? ": its runs are production runs, so it has to be enabled by an act of its own"
                : ": a save doesn't enable an existing schedule";
    }

    /** @param state ENABLED or DISABLED */
    public OperationStatusRest targetState(Long scheduleId, ScheduleEnums.State state, UserContext context) {
        if (state == ScheduleEnums.State.COMPLETED) {
            return error("01.874.100 a schedule becomes COMPLETED by itself, the target state can be only ENABLED or DISABLED");
        }
        return ScheduleSyncService.getWithSync(scheduleId, () -> {
            final Schedule s = find(scheduleId, context);
            if (s == null) {
                return error(notFound(scheduleId));
            }
            final long now = System.currentTimeMillis();
            if (state == ScheduleEnums.State.DISABLED) {
                scheduleTxService.disable(scheduleId, now);
                log.info("01.874.120 schedule #{} '{}' was disabled by account #{}", scheduleId, s.name, context.getAccountId());
                return OperationStatusRest.OPERATION_STATUS_OK;
            }
            if (ScheduleEnums.State.ENABLED.name().equals(s.state)) {
                return OperationStatusRest.OPERATION_STATUS_OK;
            }
            final ScheduleParams params = s.getScheduleParams();
            final List<String> errors = ScheduleCadenceUtils.check(params.cadence, params.endOn, now);
            if (!errors.isEmpty()) {
                return new OperationStatusRest(EnumsApi.OperationStatus.ERROR, errors);
            }
            scheduleTxService.enable(scheduleId, nextFireOn(scheduleId, params, s.createdOn, now), now);
            log.info("01.874.140 schedule #{} '{}' was enabled by account #{}", scheduleId, s.name, context.getAccountId());
            return OperationStatusRest.OPERATION_STATUS_OK;
        });
    }

    /** One run, whatever the state of the schedule. Neither the state nor the next time changes. It doesn't wait for a tick. */
    public ScheduleData.RunResult runNow(Long scheduleId, UserContext context) {
        final ScheduleData.RunResult result = createManualRun(scheduleId, context);
        if (result.runId != null) {
            eventPublisher.publishEvent(new LaunchScheduleRunEvent(scheduleId, result.runId));
        }
        return result;
    }

    private ScheduleData.RunResult createManualRun(Long scheduleId, UserContext context) {
        return ScheduleSyncService.getWithSync(scheduleId, () -> {
            final Schedule s = find(scheduleId, context);
            if (s == null) {
                return new ScheduleData.RunResult(notFound(scheduleId));
            }
            if (isOnHold()) {
                return new ScheduleData.RunResult("01.874.160 the schedules of this installation are on hold, nothing is launched");
            }
            final ScheduleParams params = s.getScheduleParams();
            final List<Long> active = findActive(params.sourceCodeUid, params.uidMatch);
            final int claimed = scheduleRunRepository.countClaimed(scheduleId);
            if (active.size() + claimed >= params.instances) {
                return new ScheduleData.RunResult("01.874.180 the limit of parallel ExecContexts of '" + params.sourceCodeUid + "' is reached: " +
                        params.instances + ", active ExecContexts: " + active + ", runs of this schedule waiting for the launch: " + claimed);
            }
            final Long runId = scheduleTxService.createManualRun(scheduleId, System.currentTimeMillis());
            log.info("01.874.200 run #{} of schedule #{} '{}' was asked for by account #{}", runId, scheduleId, s.name, context.getAccountId());
            return new ScheduleData.RunResult(runId);
        });
    }

    public OperationStatusRest delete(Long scheduleId, UserContext context) {
        return ScheduleSyncService.getWithSync(scheduleId, () -> {
            final Schedule s = find(scheduleId, context);
            if (s == null) {
                return error(notFound(scheduleId));
            }
            scheduleTxService.delete(scheduleId);
            log.info("01.874.220 schedule #{} '{}' was deleted by account #{}", scheduleId, s.name, context.getAccountId());
            return OperationStatusRest.OPERATION_STATUS_OK;
        });
    }

    /**
     * An open run is over: its record, and what follows from its end for the schedule, are written together.
     *
     * @param run as it was read, CLAIMED or LAUNCHED
     * @param end when it ended; an AFTER_END schedule counts its next time from it
     * @return false - somebody else moved the run on, or deleted the schedule; nothing was written
     */
    public boolean closeRun(ScheduleRun run, ScheduleEnums.RunState outcome, ScheduleRunParams runParams, long end) {
        return ScheduleSyncService.getWithSync(run.scheduleId, () -> {
            final Schedule s = scheduleRepository.findByIdNullable(run.scheduleId);
            if (s == null) {
                return false;
            }
            final ScheduleEnums.State state = ScheduleEnums.State.valueOf(s.state);
            final ScheduleEnums.RunKind kind = ScheduleEnums.RunKind.valueOf(run.kind);
            // the run itself is open and is counted
            final int others = scheduleRunRepository.countOpenTimed(run.scheduleId) - (kind == ScheduleEnums.RunKind.TIMER ? 1 : 0);

            final ScheduleUtils.Closing closing = ScheduleUtils.closing(state, s.nextFireOn, s.getScheduleParams(), run.id, kind, outcome, end, others > 0);
            final boolean closed = scheduleTxService.closeRun(run, outcome, end, runParams, closing, System.currentTimeMillis());
            if (closed) {
                log.info("01.874.400 run #{} of schedule #{} '{}' is over: {}, ExecContext #{}, errors: {}",
                        run.id, s.id, s.name, outcome, run.execContextId, runParams.errors);
                if (state != closing.state()) {
                    log.warn("01.874.420 schedule #{} '{}' is {} now, {}", s.id, s.name, closing.state(), closing.disabledReason());
                }
            }
            return closed;
        });
    }

    // --- the hold of the installation

    public boolean isOnHold() {
        return "true".equals(dispatcherParamsTopLevelService.getMeta(ON_HOLD_META));
    }

    /** While the hold is on nothing is launched; what comes due waits for its release. */
    public void setOnHold(boolean hold) {
        dispatcherParamsTopLevelService.putMeta(ON_HOLD_META, Boolean.toString(hold));
        log.info("01.874.240 the hold of the schedules is {}", hold ? "on" : "off");
    }

    // --- reads

    /** @param lastTickOn when the clock of the scheduler ticked last */
    public ScheduleData.SchedulesResult getSchedules(@Nullable Long lastTickOn, UserContext context) {
        final List<Schedule> schedules = scheduleRepository.findAllByCompanyId(context.getCompanyId());
        final Map<Long, ScheduleRun> runs = schedules.isEmpty() ? Map.of()
                : scheduleRunRepository.findNewest(schedules.stream().map(s -> s.id).toList()).stream()
                        .collect(Collectors.toMap(r -> r.scheduleId, Function.identity()));
        final Map<Long, Long> existing = existingExecContexts(runs.values());
        return new ScheduleData.SchedulesResult(
                schedules.stream().map(s -> toItem(s, runs.get(s.id), existing)).toList(), isOnHold(), lastTickOn);
    }

    public ScheduleData.ScheduleResult getSchedule(Long scheduleId, UserContext context) {
        final Schedule s = find(scheduleId, context);
        if (s == null) {
            return new ScheduleData.ScheduleResult(List.of(notFound(scheduleId)));
        }
        final List<ScheduleRun> newest = scheduleRunRepository.findNewest(List.of(scheduleId));
        final ScheduleRun lastRun = newest.isEmpty() ? null : newest.getFirst();
        return new ScheduleData.ScheduleResult(
                toItem(s, lastRun, existingExecContexts(newest)), s.getScheduleParams(), nextTimes(s, System.currentTimeMillis()));
    }

    /** Newest first. */
    public ScheduleData.RunsResult getRuns(Long scheduleId, Pageable pageable, UserContext context) {
        if (find(scheduleId, context) == null) {
            return new ScheduleData.RunsResult(notFound(scheduleId));
        }
        final Slice<ScheduleRun> runs = scheduleRunRepository.findByScheduleId(pageable, scheduleId);
        final Map<Long, Long> existing = existingExecContexts(runs.getContent());
        return new ScheduleData.RunsResult(runs.map(r -> toItem(r, existing)));
    }

    /** The next times of a cadence, or why it can't be saved. */
    public ScheduleData.PreviewResult preview(ScheduleData.CadenceRequest request) {
        final long now = System.currentTimeMillis();
        final CadenceAndEnd cadence = toCadence(request);
        final List<String> errors = ScheduleCadenceUtils.check(cadence.cadence, cadence.endOn, now);
        return errors.isEmpty()
                ? new ScheduleData.PreviewResult(cadence.cadence.kind, ScheduleCadenceUtils.preview(cadence.cadence, now, cadence.endOn, now, NEXT_TIMES))
                : new ScheduleData.PreviewResult(errors);
    }

    /** The SourceCodes of the company which a schedule can start, neither archived nor invalid, by uid. */
    public ScheduleData.SourceCodesResult getSourceCodes(UserContext context) {
        return new ScheduleData.SourceCodesResult(sourceCodeSelectorService.getAvailableSourceCodesForCompany(context.getCompanyId()).items.stream()
                .map(sc -> new ScheduleData.SourceCodeItem(sc.getId(), sc.getUid()))
                .sorted(Comparator.comparing(ScheduleData.SourceCodeItem::uid))
                .toList());
    }

    /** What a schedule of the SourceCode has to give values for. */
    public ScheduleData.InputsResult getInputs(Long sourceCodeId, UserContext context) {
        final SourceCode sourceCode = sourceCodeSelectorService.getAvailableSourceCodesForCompany(context.getCompanyId()).items.stream()
                .filter(sc -> sc.getId().equals(sourceCodeId)).findFirst().orElse(null);
        if (sourceCode == null) {
            return new ScheduleData.InputsResult("01.874.440 SourceCode #" + sourceCodeId + " wasn't found, or it's archived or invalid");
        }
        final SourceCodeGraph scg = parse(sourceCode);
        return new ScheduleData.InputsResult(
                sourceCode.getUid(), scg.variables.inputs.stream().map(v -> new ScheduleData.InputItem(v.name, v.getNullable())).toList(), scg.instances);
    }

    /** The ExecContexts which hold the places of a SourceCode, newest first: STARTED and STOPPED top ones, whoever started them. */
    public List<Long> findActive(String sourceCodeUid, ScheduleEnums.UidMatch match) {
        return ScheduleUtils.activeExecContextIds(
                execContextRepository.findAllListItemsWithSourceCodeIdByExecStates(ACTIVE_STATES),
                sourceCodeRepository.findAllAsListItems(), sourceCodeUid, match);
    }

    /** The SourceCode a launch would take now, see {@link ScheduleUtils#resolve}. */
    public ScheduleUtils.Resolved resolve(String sourceCodeUid, ScheduleEnums.UidMatch match, Long companyId) {
        return resolve(sourceCodeSelectorService.getAvailableSourceCodesForCompany(companyId).items, sourceCodeUid, match);
    }

    // --- helpers

    private static ScheduleUtils.Resolved resolve(List<SourceCode> available, String sourceCodeUid, ScheduleEnums.UidMatch match) {
        return ScheduleUtils.resolve(
                available.stream().map(sc -> new SourceCodeData.SourceCodeUid(sc.getId(), sc.getUid())).toList(), sourceCodeUid, match);
    }

    private static SourceCodeGraph parse(SourceCode sourceCode) {
        final SourceCodeStoredParamsYaml scspy = ((SourceCodeImpl) sourceCode).getSourceCodeStoredParamsYaml();
        return SourceCodeGraphFactory.parse(scspy.lang, scspy.source);
    }

    private static List<String> checkFields(ScheduleData.SaveRequest request) {
        final List<String> errors = new ArrayList<>();
        if (S.b(request.name())) {
            errors.add("01.874.260 a schedule needs a name");
        }
        else if (request.name().strip().getBytes(StandardCharsets.UTF_8).length > MAX_NAME_BYTES) {
            errors.add("01.874.280 the name of a schedule is longer than " + MAX_NAME_BYTES + " bytes in UTF-8");
        }
        if (request.instances() < 1) {
            errors.add("01.874.300 the number of parallel ExecContexts must be 1 or more, actual: " + request.instances());
        }
        if (request.missedGraceSeconds() < 0 || request.disableAfterFailures() < 0 || request.keepRuns() < 0) {
            errors.add("01.874.320 the grace, the number of failures and the number of runs to keep can't be negative, actual: " +
                    request.missedGraceSeconds() + ", " + request.disableAfterFailures() + ", " + request.keepRuns());
        }
        return errors;
    }

    /** Whether the SourceCode can be launched with the values of the request. */
    private List<String> checkSourceCode(ScheduleData.SaveRequest request, Long companyId, long now) {
        if (S.b(request.sourceCodeUid())) {
            return List.of("01.874.340 a schedule needs a SourceCode");
        }
        final List<SourceCode> available = sourceCodeSelectorService.getAvailableSourceCodesForCompany(companyId).items;
        final ScheduleUtils.Resolved resolved = resolve(available, request.sourceCodeUid(), request.uidMatch());
        if (resolved.error() != null) {
            return List.of(resolved.error());
        }
        final SourceCodeGraph scg = parse(available.stream().filter(sc -> sc.getId().equals(resolved.sourceCodeId())).findFirst().orElseThrow());

        final List<String> errors = new ArrayList<>();
        if (scg.instances > 0 && request.instances() > scg.instances) {
            errors.add("01.874.360 SourceCode '" + resolved.uid() + "' allows " + scg.instances + " parallel ExecContext(s), the schedule asks for " +
                    request.instances());
        }
        errors.addAll(ExecContextCreatorService.checkInputVariables(
                scg.variables.inputs, ScheduleUtils.inputs(request.inputs(), now, now, 0L)));
        return errors;
    }

    private record CadenceAndEnd(ScheduleParams.Cadence cadence, @Nullable Long endOn) {}

    private static CadenceAndEnd toCadence(ScheduleData.CadenceRequest request) {
        ZoneId zone;
        try {
            zone = ZoneId.of(S.b(request.timeZone()) ? "UTC" : request.timeZone());
        }
        catch (DateTimeException e) {
            // the zone itself is refused by ScheduleCadenceUtils.check()
            zone = ZoneId.of("UTC");
        }
        final ScheduleParams.Cadence cadence = new ScheduleParams.Cadence();
        //noinspection DataFlowIssue
        cadence.kind = request.kind();
        cadence.timeZone = request.timeZone();
        cadence.cron = S.b(request.cron()) ? null : request.cron().strip();
        cadence.everyMinutes = request.everyMinutes();
        cadence.startOn = at(request.startAt(), zone);
        return new CadenceAndEnd(cadence, at(request.endAt(), zone));
    }

    private static @Nullable Long at(@Nullable LocalDateTime local, ZoneId zone) {
        return local == null ? null : ScheduleCadenceUtils.at(local, zone);
    }

    private static ScheduleParams toParams(ScheduleData.SaveRequest request, CadenceAndEnd cadence) {
        final ScheduleParams params = new ScheduleParams();
        params.sourceCodeUid = request.sourceCodeUid();
        params.uidMatch = request.uidMatch();
        params.cadence = cadence.cadence;
        params.endOn = cadence.endOn;
        params.inputs.putAll(request.inputs());
        params.instances = request.instances();
        params.missed = request.missed();
        params.missedGraceSeconds = request.missedGraceSeconds();
        params.disableAfterFailures = request.disableAfterFailures();
        params.keepRuns = request.keepRuns();
        params.desc = S.b(request.desc()) ? null : request.desc();
        return params;
    }

    /** The next time counted from now. An AFTER_END schedule has none while a timed run of it is going. */
    private @Nullable Long nextFireOn(Long scheduleId, ScheduleParams params, long createdOn, long now) {
        if (params.cadence.kind == ScheduleEnums.CadenceKind.AFTER_END && scheduleRunRepository.countOpenTimed(scheduleId) > 0) {
            return null;
        }
        return ScheduleCadenceUtils.next(params.cadence, createdOn, params.endOn, now);
    }

    private static List<Long> nextTimes(Schedule s, long now) {
        final ScheduleEnums.State state = ScheduleEnums.State.valueOf(s.state);
        final ScheduleParams params = s.getScheduleParams();
        if (state == ScheduleEnums.State.COMPLETED) {
            return List.of();
        }
        if (state == ScheduleEnums.State.ENABLED && params.cadence.kind == ScheduleEnums.CadenceKind.AFTER_END) {
            return s.nextFireOn == null ? List.of() : List.of(s.nextFireOn);
        }
        return ScheduleCadenceUtils.preview(params.cadence, s.createdOn, params.endOn, now, NEXT_TIMES);
    }

    /** The schedule of another company doesn't exist for the caller. */
    private @Nullable Schedule find(Long scheduleId, UserContext context) {
        final Schedule s = scheduleRepository.findByIdNullable(scheduleId);
        return s == null || !s.companyId.equals(context.getCompanyId()) ? null : s;
    }

    private static String notFound(Long scheduleId) {
        return "01.874.380 schedule #" + scheduleId + " wasn't found";
    }

    private static OperationStatusRest error(String es) {
        return new OperationStatusRest(EnumsApi.OperationStatus.ERROR, es);
    }

    /** The ExecContexts which the runs name and which still exist: id - id of the SourceCode. */
    private Map<Long, Long> existingExecContexts(Collection<ScheduleRun> runs) {
        final Set<Long> ids = runs.stream().flatMap(ScheduleService::execContextIds).collect(Collectors.toSet());
        return ids.isEmpty() ? Map.of() : execContextRepository.findIdAndSourceCodeId(ids).stream()
                .collect(Collectors.toMap(row -> ((Number) row[0]).longValue(), row -> ((Number) row[1]).longValue()));
    }

    private static Stream<Long> execContextIds(ScheduleRun r) {
        return Stream.concat(Stream.ofNullable(r.execContextId), r.getScheduleRunParams().activeExecContextIds.stream());
    }

    private static ScheduleData.ScheduleItem toItem(Schedule s, @Nullable ScheduleRun lastRun, Map<Long, Long> existingExecContexts) {
        final ScheduleParams params = s.getScheduleParams();
        return new ScheduleData.ScheduleItem(
                s.id, s.name, params.sourceCodeUid, ScheduleEnums.State.valueOf(s.state), params.disabledReason,
                ScheduleUtils.isProduction(params.inputs), params.cadence.kind, ScheduleCadenceUtils.inWords(params.cadence),
                params.cadence.timeZone, s.nextFireOn, lastRun == null ? null : toItem(lastRun, existingExecContexts));
    }

    private static ScheduleData.RunItem toItem(ScheduleRun r, Map<Long, Long> existingExecContexts) {
        final ScheduleRunParams params = r.getScheduleRunParams();
        return new ScheduleData.RunItem(
                r.id, ScheduleEnums.RunKind.valueOf(r.kind), ScheduleEnums.RunState.valueOf(r.state), r.scheduledOn, params.count,
                params.lastScheduledOn, params.firedOn, r.finishedOn,
                r.execContextId, r.execContextId != null && !existingExecContexts.containsKey(r.execContextId),
                params.attempts, params.errors, params.errorTasks, params.activeExecContextIds,
                execContextIds(r).distinct().filter(existingExecContexts::containsKey).collect(Collectors.toMap(Function.identity(), existingExecContexts::get)));
    }
}
