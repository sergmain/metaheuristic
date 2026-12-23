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

package ai.metaheuristic.ai.dispatcher.rest.v1;

import ai.metaheuristic.ai.dispatcher.context.UserContextService;
import ai.metaheuristic.ai.dispatcher.data.ScheduleData;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleService;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleTickService;
import ai.metaheuristic.api.data.OperationStatusRest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Schedules of the caller's company. Who may create an ExecContext may make a schedule, MANAGER reads; the hold is about the
 * whole installation and is ADMIN's.
 *
 * <p>Times come in as local ones of the schedule's zone and go out as epoch millis.
 *
 * <p>Error code prefix: {@code 01.879.} (unique to this class).
 *
 * <p>Date: 12/22/2026
 */
@RestController
@RequestMapping("/rest/v1/dispatcher/schedule")
@Slf4j
@Profile("dispatcher")
@CrossOrigin
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ScheduleRestController {

    private final ScheduleService scheduleService;
    private final ScheduleTickService scheduleTickService;
    private final UserContextService userContextService;

    @GetMapping("/schedules")
    @PreAuthorize("hasAnyRole('ADMIN', 'DATA', 'MANAGER')")
    public ScheduleData.SchedulesResult schedules(Authentication authentication) {
        return scheduleService.getSchedules(scheduleTickService.lastTickOn(), userContextService.getContext(authentication));
    }

    @GetMapping("/schedule/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'DATA', 'MANAGER')")
    public ScheduleData.ScheduleResult schedule(@PathVariable Long id, Authentication authentication) {
        return scheduleService.getSchedule(id, userContextService.getContext(authentication));
    }

    /** Newest first. */
    @GetMapping("/schedule/{id}/runs")
    @PreAuthorize("hasAnyRole('ADMIN', 'DATA', 'MANAGER')")
    public ScheduleData.RunsResult runs(@PathVariable Long id, @PageableDefault(size = 20) Pageable pageable, Authentication authentication) {
        return scheduleService.getRuns(id, pageable, userContextService.getContext(authentication));
    }

    /** Every SourceCode which a schedule can start, for the form of a schedule. */
    @GetMapping("/source-codes")
    @PreAuthorize("hasAnyRole('ADMIN', 'DATA')")
    public ScheduleData.SourceCodesResult sourceCodes(Authentication authentication) {
        return scheduleService.getSourceCodes(userContextService.getContext(authentication));
    }

    /** The input Variables which a SourceCode declares, for the form of a schedule. */
    @GetMapping("/source-code-inputs/{sourceCodeId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'DATA')")
    public ScheduleData.InputsResult sourceCodeInputs(@PathVariable Long sourceCodeId, Authentication authentication) {
        return scheduleService.getInputs(sourceCodeId, userContextService.getContext(authentication));
    }

    /** The next times of a cadence, or why it can't be saved. */
    @PostMapping(value = "/schedule-preview", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN', 'DATA')")
    public ScheduleData.PreviewResult preview(@RequestBody ScheduleData.CadenceRequest request) {
        return scheduleService.preview(request);
    }

    @PostMapping(value = "/schedule-save-commit", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN', 'DATA')")
    public ScheduleData.ScheduleResult save(@RequestBody ScheduleData.SaveRequest request, Authentication authentication) {
        return scheduleService.save(request, userContextService.getContext(authentication));
    }

    /** @param state ENABLED or DISABLED */
    @PostMapping("/schedule-target-state-commit/{id}/{state}")
    @PreAuthorize("hasAnyRole('ADMIN', 'DATA')")
    public OperationStatusRest targetState(@PathVariable Long id, @PathVariable ScheduleEnums.State state, Authentication authentication) {
        return scheduleService.targetState(id, state, userContextService.getContext(authentication));
    }

    @PostMapping("/schedule-run-now-commit/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'DATA')")
    public ScheduleData.RunResult runNow(@PathVariable Long id, Authentication authentication) {
        return scheduleService.runNow(id, userContextService.getContext(authentication));
    }

    @PostMapping("/schedule-delete-commit/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'DATA')")
    public OperationStatusRest delete(@PathVariable Long id, Authentication authentication) {
        return scheduleService.delete(id, userContextService.getContext(authentication));
    }

    /** Holds or releases every schedule of the installation, whatever its company. */
    @PostMapping("/schedules-hold-commit/{hold}")
    @PreAuthorize("hasAnyRole('ADMIN')")
    public OperationStatusRest hold(@PathVariable boolean hold, Authentication authentication) {
        scheduleService.setOnHold(hold);
        log.info("01.879.020 the hold of the schedules was turned {} by account #{}",
                hold ? "on" : "off", userContextService.getContext(authentication).getAccountId());
        return OperationStatusRest.OPERATION_STATUS_OK;
    }
}
