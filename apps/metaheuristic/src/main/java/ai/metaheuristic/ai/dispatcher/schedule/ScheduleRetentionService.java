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

import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.dispatcher.beans.Schedule;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTopLevelService;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRunRepository;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.OperationStatusRest;
import ai.metaheuristic.commons.account.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Deletes what the runs of schedules leave behind: the ExecContexts of older runs, for a schedule which asks for that, and
 * old records of runs.
 *
 * <p>An ExecContext is deleted only when it has ended and has no active latch. Its Tasks and Variables follow by the ordinary
 * cleaning.
 *
 * <p>Error code prefix: {@code 01.878.} (unique to this class).
 *
 * <p>Date: 12/22/2026
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ScheduleRetentionService {

    /** The newest records of a schedule which are kept however old they are. */
    static final int MIN_RUNS = 50;

    private static final List<Integer> END_STATES =
            List.of(EnumsApi.ExecContextState.FINISHED.code, EnumsApi.ExecContextState.ERROR.code);

    private final Globals globals;
    private final ScheduleTxService scheduleTxService;
    private final ScheduleRepository scheduleRepository;
    private final ScheduleRunRepository scheduleRunRepository;
    private final ExecContextTopLevelService execContextTopLevelService;

    /** Every schedule of the installation. An error in one of them doesn't stop the other ones. */
    public void clean(long now, BooleanSupplier isStopped) {
        for (Schedule s : scheduleRepository.findAll()) {
            if (isStopped.getAsBoolean()) {
                return;
            }
            try {
                clean(s, now, isStopped);
            }
            catch (Throwable th) {
                log.error("01.878.020 Error while cleaning the runs of schedule #" + s.id, th);
            }
        }
    }

    void clean(Schedule s, long now, BooleanSupplier isStopped) {
        final int keepRuns = s.getScheduleParams().keepRuns;
        if (keepRuns > 0) {
            deleteExecContexts(s, keepRuns, isStopped);
        }
        deleteRuns(s, now - Duration.ofDays(globals.dispatcher.getKeepEventsInDb().getDays()).toMillis());
    }

    /** The newest {@code keepRuns} finished runs keep their ExecContexts. The records of the other ones stay. */
    private void deleteExecContexts(Schedule s, int keepRuns, BooleanSupplier isStopped) {
        final List<Long> kept = scheduleRunRepository.findFinishedIds(PageRequest.of(0, keepRuns), s.id);
        if (kept.size() < keepRuns) {
            return;
        }
        for (Long execContextId : scheduleRunRepository.findExecContextIdsOfFinished(s.id, kept.getLast(), END_STATES)) {
            if (isStopped.getAsBoolean()) {
                return;
            }
            final OperationStatusRest status = execContextTopLevelService.deleteExecContextById(execContextId, contextOf(s));
            if (status.isErrorMessages()) {
                log.warn("01.878.040 ExecContext #{} of schedule #{} '{}' wasn't deleted: {}", execContextId, s.id, s.name, status.getErrorMessagesAsStr());
            }
            else {
                log.info("01.878.060 ExecContext #{} of schedule #{} '{}' was deleted, {} newest runs keep theirs", execContextId, s.id, s.name, keepRuns);
            }
        }
    }

    private void deleteRuns(Schedule s, long finishedBefore) {
        final List<Long> kept = scheduleRunRepository.findIds(PageRequest.of(0, MIN_RUNS), s.id);
        if (kept.size() < MIN_RUNS) {
            return;
        }
        final int deleted = scheduleTxService.deleteOldRuns(s.id, kept.getLast(), finishedBefore);
        if (deleted > 0) {
            log.info("01.878.080 {} old run(s) of schedule #{} '{}' were deleted", deleted, s.id, s.name);
        }
    }

    private static UserContext contextOf(Schedule s) {
        return new UserContext() {
            public Long getAccountId() { return s.accountId; }
            public Long getCompanyId() { return s.companyId; }
            public String getUsername() { return "schedule #" + s.id; }
        };
    }
}
