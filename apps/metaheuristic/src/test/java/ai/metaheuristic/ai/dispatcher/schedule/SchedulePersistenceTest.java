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

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.MhSharedItTest;
import ai.metaheuristic.ai.SharedItEnv;
import ai.metaheuristic.ai.dispatcher.beans.Schedule;
import ai.metaheuristic.ai.dispatcher.beans.ScheduleRun;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRunRepository;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import ai.metaheuristic.ai.yaml.schedule.ScheduleRunParams;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MH_SCHEDULE and MH_SCHEDULE_RUN round-trip, and their unique indexes exist: a schedule's name is unique in its company,
 * and an occurrence of a schedule has one record whatever the code does.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
public class SchedulePersistenceTest extends MhSharedItTest {

    private static final Long COMPANY_ID = 42L;
    private static final Long OTHER_COMPANY_ID = 43L;
    // a whole minute, 2026-12-22T17:00:00Z
    private static final long NINE_LOCAL = 1_797_958_800_000L;

    @Autowired private ScheduleRepository scheduleRepository;
    @Autowired private ScheduleRunRepository scheduleRunRepository;

    private final List<Long> schedules = new ArrayList<>();
    private final List<Long> runs = new ArrayList<>();

    @AfterEach
    public void deleteCreatedRecords() {
        // the DB is shared for the whole run, so anything this class writes has to leave with it
        runs.forEach(scheduleRunRepository::deleteById);
        schedules.forEach(scheduleRepository::deleteById);
    }

    @Test
    public void test_scheduleRoundTrips() {
        final String name = SharedItEnv.uniqueCode("schedule-round-trip");
        final Schedule saved = saveSchedule(COMPANY_ID, name, NINE_LOCAL);

        final Schedule byId = scheduleRepository.findByIdNullable(saved.id);
        assertNotNull(byId);
        assertNotNull(byId.version);
        assertEquals(COMPANY_ID, byId.companyId);
        assertEquals(17L, byId.accountId);
        assertEquals(name, byId.name);
        assertEquals(ScheduleEnums.State.ENABLED.name(), byId.state);
        assertEquals(NINE_LOCAL, byId.nextFireOn);
        assertEquals(1_000L, byId.createdOn);
        assertEquals(2_000L, byId.updatedOn);
        assertEquals("some-source-code-1.0", byId.getScheduleParams().sourceCodeUid);
        assertEquals(ScheduleEnums.CadenceKind.CRON, byId.getScheduleParams().cadence.kind);
        assertEquals("0 9 * * *", byId.getScheduleParams().cadence.cron);

        final Schedule byName = scheduleRepository.findByCompanyIdAndName(COMPANY_ID, name);
        assertNotNull(byName);
        assertEquals(saved.id, byName.id);
        assertNull(scheduleRepository.findByCompanyIdAndName(OTHER_COMPANY_ID, name));
    }

    @Test
    public void test_scheduleWithoutNextFireTime() {
        final Schedule saved = saveSchedule(COMPANY_ID, SharedItEnv.uniqueCode("schedule-no-next"), null);

        final Schedule reRead = scheduleRepository.findByIdNullable(saved.id);
        assertNotNull(reRead);
        assertNull(reRead.nextFireOn);
    }

    @Test
    public void test_nameIsUniqueInTheCompany() {
        final String name = SharedItEnv.uniqueCode("schedule-name");
        final Schedule first = saveSchedule(COMPANY_ID, name, null);
        final Schedule ofOtherCompany = saveSchedule(OTHER_COMPANY_ID, name, null);
        assertNotEquals(first.id, ofOtherCompany.id);

        assertThrows(DataIntegrityViolationException.class, () -> saveSchedule(COMPANY_ID, name, null),
                "a second schedule of the company with the same name must be refused by the unique index");
    }

    @Test
    public void test_runRoundTrips() {
        final Schedule schedule = saveSchedule(COMPANY_ID, SharedItEnv.uniqueCode("schedule-run"), NINE_LOCAL);
        final ScheduleRunParams params = new ScheduleRunParams();
        params.attempts = 2;
        params.errors.add("some error");
        params.activeExecContextIds.addAll(List.of(11L, 12L));
        final ScheduleRun saved = saveRun(schedule.id, ScheduleEnums.RunKind.TIMER, NINE_LOCAL, params);

        final ScheduleRun reRead = scheduleRunRepository.findByIdNullable(saved.id);
        assertNotNull(reRead);
        assertNotNull(reRead.version);
        assertEquals(schedule.id, reRead.scheduleId);
        assertEquals(ScheduleEnums.RunKind.TIMER.name(), reRead.kind);
        assertEquals(NINE_LOCAL, reRead.scheduledOn);
        assertEquals(ScheduleEnums.RunState.CLAIMED.name(), reRead.state);
        assertEquals(NINE_LOCAL + 60_000, reRead.nextAttemptOn);
        assertEquals(333L, reRead.execContextId);
        assertEquals(3_000L, reRead.createdOn);
        assertEquals(4_000L, reRead.finishedOn);
        assertEquals(2, reRead.getScheduleRunParams().attempts);
        assertEquals(List.of("some error"), reRead.getScheduleRunParams().errors);
        assertEquals(List.of(11L, 12L), reRead.getScheduleRunParams().activeExecContextIds);
    }

    @Test
    public void test_anOccurrenceHasOneRecord() {
        final Schedule schedule = saveSchedule(COMPANY_ID, SharedItEnv.uniqueCode("schedule-occurrence"), NINE_LOCAL);
        final Schedule other = saveSchedule(COMPANY_ID, SharedItEnv.uniqueCode("schedule-occurrence"), NINE_LOCAL);

        final ScheduleRun first = saveRun(schedule.id, ScheduleEnums.RunKind.TIMER, NINE_LOCAL, new ScheduleRunParams());

        assertThrows(DataIntegrityViolationException.class,
                () -> saveRun(schedule.id, ScheduleEnums.RunKind.TIMER, NINE_LOCAL, new ScheduleRunParams()),
                "a second record of the same schedule, kind and scheduled time must be refused by the unique index");

        // the index is on the three together
        final ScheduleRun nextMinute = saveRun(schedule.id, ScheduleEnums.RunKind.TIMER, NINE_LOCAL + 60_000, new ScheduleRunParams());
        final ScheduleRun manual = saveRun(schedule.id, ScheduleEnums.RunKind.MANUAL, NINE_LOCAL, new ScheduleRunParams());
        saveRun(other.id, ScheduleEnums.RunKind.TIMER, NINE_LOCAL, new ScheduleRunParams());

        assertEquals(List.of(manual.id, nextMinute.id, first.id),
                scheduleRunRepository.findByScheduleId(PageRequest.of(0, 10), schedule.id).getContent().stream().map(r -> r.id).toList(),
                "the runs of one schedule, newest first");
    }

    private Schedule saveSchedule(Long companyId, String name, Long nextFireOn) {
        final ScheduleParams params = new ScheduleParams();
        params.sourceCodeUid = "some-source-code-1.0";
        params.cadence = new ScheduleParams.Cadence(ScheduleEnums.CadenceKind.CRON, "America/Los_Angeles", "0 9 * * *", null, null);

        final Schedule s = new Schedule();
        s.companyId = companyId;
        s.accountId = 17L;
        s.name = name;
        s.state = ScheduleEnums.State.ENABLED.name();
        s.nextFireOn = nextFireOn;
        s.createdOn = 1_000L;
        s.updatedOn = 2_000L;
        s.updateParams(params);
        final Schedule saved = scheduleRepository.save(s);
        schedules.add(saved.id);
        return saved;
    }

    private ScheduleRun saveRun(Long scheduleId, ScheduleEnums.RunKind kind, long scheduledOn, ScheduleRunParams params) {
        final ScheduleRun r = new ScheduleRun();
        r.scheduleId = scheduleId;
        r.kind = kind.name();
        r.scheduledOn = scheduledOn;
        r.state = ScheduleEnums.RunState.CLAIMED.name();
        r.nextAttemptOn = scheduledOn + 60_000;
        r.execContextId = 333L;
        r.createdOn = 3_000L;
        r.finishedOn = 4_000L;
        r.updateParams(params);
        final ScheduleRun saved = scheduleRunRepository.save(r);
        runs.add(saved.id);
        return saved;
    }
}
