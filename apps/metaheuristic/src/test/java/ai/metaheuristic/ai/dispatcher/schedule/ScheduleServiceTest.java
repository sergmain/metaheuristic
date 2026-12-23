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
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.Schedule;
import ai.metaheuristic.ai.dispatcher.beans.SourceCodeImpl;
import ai.metaheuristic.ai.dispatcher.data.ScheduleData;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams.InputValue;
import ai.metaheuristic.ai.yaml.schedule.ScheduleRunParams;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.account.UserContext;
import ai.metaheuristic.commons.exceptions.CommonRollbackException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.CadenceKind.*;
import static ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums.State.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Schedules saved, enabled, disabled, run by hand and deleted. No launch happens here: a run which was asked for stays
 * CLAIMED.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ScheduleServiceTest extends ScheduleTestBase {

    @Autowired private PlatformTransactionManager transactionManager;

    // --- save: what is refused

    private void assertSaveRefused(String code, Consumer<Request> change) {
        final Request request = new Request();
        change.accept(request);
        final ScheduleData.ScheduleResult r = scheduleService.save(request.toRequest(), context());
        assertError(code, r.getErrorMessagesAsList());
        assertNull(r.schedule);
        assertNull(scheduleRepository.findByCompanyIdAndName(getCompany().getUniqueId(), request.name), "a refused save writes nothing");
    }

    @Test
    public void test_save_refusals() {
        assertSaveRefused("01.874.260", r -> r.name = " ");
        // 51 Cyrillic letters are 102 bytes
        assertSaveRefused("01.874.280", r -> r.name = "ы".repeat(51));
        assertSaveRefused("01.874.300", r -> r.instances = 0);
        assertSaveRefused("01.874.320", r -> r.missedGraceSeconds = -1);
        assertSaveRefused("01.874.320", r -> r.disableAfterFailures = -1);
        assertSaveRefused("01.874.320", r -> r.keepRuns = -1);
        assertSaveRefused("01.874.340", r -> r.sourceCodeUid = "");
        assertSaveRefused("01.873.020", r -> r.sourceCodeUid = uid + "-absent");
        assertSaveRefused("01.562.120", r -> r.inputs.remove("alpha"));
        assertSaveRefused("01.562.122", r -> r.inputs.put("beta", new InputValue("b", null)));
        assertSaveRefused("01.562.124", r -> r.inputs.put("alpha", new InputValue(null, null)));
        assertSaveRefused("01.872.020", r -> r.cadence = new ScheduleData.CadenceRequest(null, LA, null, 5, null, null));
        assertSaveRefused("01.872.040", r -> r.cadence = new ScheduleData.CadenceRequest(INTERVAL, "America/Nowhere", null, 5, null, null));
        assertSaveRefused("01.872.200", r -> r.cadence = once(localNow().minusMinutes(5)));
    }

    @Test
    public void test_save_instancesAboveTheOnesOfTheSourceCode() {
        deploy(uid + "-two", 2);
        assertSaveRefused("01.874.360", r -> {
            r.sourceCodeUid = uid + "-two";
            r.instances = 3;
        });
        final Request request = new Request();
        request.sourceCodeUid = uid + "-two";
        request.instances = 2;
        assertEquals(2, save(request).params.instances);
    }

    @Test
    public void test_save_everyErrorIsReturnedAtOnce() {
        final Request request = new Request();
        request.name = "";
        request.sourceCodeUid = "";
        request.cadence = every(INTERVAL, 0, null);
        assertEquals(List.of("01.874.260", "01.874.340", "01.872.120"),
                scheduleService.save(request.toRequest(), context()).getErrorMessagesAsList().stream().map(e -> e.substring(0, 10)).toList());
    }

    // --- save: a new schedule

    @Test
    public void test_save_newSchedule() {
        final Request request = new Request();
        request.desc = "some description";
        final long before = System.currentTimeMillis();

        final ScheduleData.ScheduleResult r = save(request);

        assertEquals(ENABLED, r.schedule.state());
        assertFalse(r.schedule.production());
        assertEquals(INTERVAL, r.schedule.kind());
        assertEquals("every 5 min", r.schedule.cadence());
        assertEquals(LA, r.schedule.timeZone());
        assertNull(r.schedule.lastRun());
        assertEquals("some description", r.params.desc);
        assertEquals(5, r.nextTimes.size(), "it repeats, so there are several times");
        assertEquals(r.schedule.nextFireOn(), r.nextTimes.getFirst());
        assertEquals(5 * MINUTE, r.nextTimes.get(1) - r.nextTimes.get(0));

        final Schedule s = schedule(r.schedule.id());
        assertEquals(getCompany().getUniqueId(), s.companyId);
        assertEquals(getAccount().id, s.accountId);
        assertNotNull(s.nextFireOn);
        assertTrue(s.nextFireOn > before);
        assertEquals(0, s.nextFireOn % MINUTE);
        assertEquals(ScheduleEnums.FireValue.RUN_ID, s.getScheduleParams().inputs.get("runId").fireValue);
    }

    @Test
    public void test_save_newProductionSchedule_isDisabledAlthoughTheRequestSaysEnabled() {
        final ScheduleData.ScheduleResult r = save(new Request().production());

        assertEquals(DISABLED, r.schedule.state());
        assertTrue(r.schedule.production());
        assertTrue(r.getInfoMessagesAsStr().contains("has to be enabled by an act of its own"), r.getInfoMessagesAsStr());

        assertFalse(scheduleService.targetState(r.schedule.id(), ENABLED, context()).isErrorMessages());
        assertEquals(ENABLED, stateOf(r.schedule.id()));
    }

    @Test
    public void test_save_newSchedule_disabledOnRequest() {
        final Request request = new Request();
        request.enabled = false;
        assertEquals(DISABLED, save(request).schedule.state());
    }

    @Test
    public void test_save_once_timeIsLocalToTheZone() {
        // in 2099 the clock jumps from 02:00 to 03:00 on March 8th
        final Request request = new Request();
        request.cadence = once(LocalDateTime.parse("2099-03-08T02:30"));

        final ScheduleData.ScheduleResult r = save(request);

        final long time = Instant.parse("2099-03-08T10:30:00Z").toEpochMilli();
        assertEquals(ONCE, r.schedule.kind());
        assertEquals(List.of(time), r.nextTimes, "it fires once");
        assertEquals(time, r.params.cadence.startOn);
        assertEquals(time, r.schedule.nextFireOn());
        assertEquals("once at 2099-03-08 03:30", r.schedule.cadence());
    }

    // --- save: an existing schedule

    @Test
    public void test_save_byNameChangesTheScheduleOfTheCompany() {
        final Request request = new Request();
        final Long id = saveAndGetId(request);

        request.instances = 3;
        final ScheduleData.ScheduleResult r = save(request);

        assertEquals(id, r.schedule.id());
        assertEquals(3, schedule(id).getScheduleParams().instances);
        assertTrue(r.getInfoMessagesAsStr().contains("the existing schedule #" + id + " was changed"), r.getInfoMessagesAsStr());
    }

    @Test
    public void test_save_byIdRenames_aTakenNameIsRefused() {
        final Request first = new Request();
        final Long id = saveAndGetId(first);
        final Request second = new Request();
        save(second);

        first.id = id;
        first.name = first.name + "-renamed";
        assertEquals(id, save(first).schedule.id());
        assertEquals(first.name, schedule(id).name);

        final String renamed = first.name;
        first.name = second.name;
        assertError("01.874.040", scheduleService.save(first.toRequest(), context()).getErrorMessagesAsList());
        assertEquals(renamed, schedule(id).name);

        first.id = -1L;
        assertError("01.874.380", scheduleService.save(first.toRequest(), context()).getErrorMessagesAsList());
    }

    @Test
    public void test_save_changedCadenceReplacesTheNextTime() {
        final Request request = new Request();
        request.cadence = every(INTERVAL, 5, localNow().plusDays(1));
        final Long id = saveAndGetId(request);
        final Long old = schedule(id).nextFireOn;

        final LocalDateTime start = localNow().plusDays(2);
        request.cadence = every(INTERVAL, 60, start);
        save(request);

        assertNotEquals(old, schedule(id).nextFireOn);
        assertEquals(ScheduleCadenceUtils.at(start, LA_ZONE), schedule(id).nextFireOn);
    }

    @Test
    public void test_save_turningProductionOnDisablesAndCancels() {
        final Request request = new Request();
        final Long id = saveAndGetId(request);
        final Long runId = runNow(id);

        assertEquals(DISABLED, save(request.production()).schedule.state());
        assertEquals(ScheduleEnums.RunState.CANCELLED, runStateOf(runId), "it would be launched as a production run");

        // enabled as a production schedule, it stays enabled when it's saved again
        scheduleService.targetState(id, ENABLED, context());
        request.instances = 2;
        assertEquals(ENABLED, save(request).schedule.state());
    }

    @Test
    public void test_save_doesNotEnableButDisables() {
        final Request request = new Request();
        final Long id = saveAndGetId(request);

        request.enabled = false;
        assertEquals(DISABLED, save(request).schedule.state());

        request.enabled = true;
        final ScheduleData.ScheduleResult r = save(request);
        assertEquals(DISABLED, r.schedule.state());
        assertTrue(r.getInfoMessagesAsStr().contains("a save doesn't enable an existing schedule"), r.getInfoMessagesAsStr());
        assertEquals(DISABLED, stateOf(id));
    }

    @Test
    public void test_save_newTimeBringsACompletedScheduleBack() {
        final Request request = new Request();
        request.cadence = once(localNow().plusDays(1));
        final Long id = saveAndGetId(request);
        change(id, s -> {
            s.state = COMPLETED.name();
            s.nextFireOn = null;
        });

        request.cadence = once(localNow().plusDays(2));
        assertEquals(ENABLED, save(request).schedule.state());
        assertNotNull(schedule(id).nextFireOn);

        final Request production = new Request().production();
        production.cadence = once(localNow().plusDays(1));
        final Long productionId = saveAndGetId(production);
        change(productionId, s -> s.state = COMPLETED.name());

        production.cadence = once(localNow().plusDays(2));
        assertEquals(DISABLED, save(production).schedule.state());
    }

    // --- enable and disable

    @Test
    public void test_enable_computesTheNextTimeFromNow() {
        final Request request = new Request();
        request.enabled = false;
        final Long id = saveAndGetId(request);
        final long longAgo = System.currentTimeMillis() - 24 * 60 * MINUTE;
        change(id, s -> {
            s.nextFireOn = longAgo;
            final ScheduleParams params = s.getScheduleParams();
            params.failuresInRow = 5;
            params.disabledReason = "5 failures in a row";
            s.updateParams(params);
        });

        final long before = System.currentTimeMillis();
        assertFalse(scheduleService.targetState(id, ENABLED, context()).isErrorMessages());

        final Schedule s = schedule(id);
        assertEquals(ENABLED.name(), s.state);
        assertNotNull(s.nextFireOn);
        assertTrue(s.nextFireOn > before, "what came due while it was disabled is not missed");
        assertEquals(0, s.getScheduleParams().failuresInRow);
        assertNull(s.getScheduleParams().disabledReason);
    }

    @Test
    public void test_enable_onceWhoseTimeHasPassed_isRefused() {
        final Request request = new Request();
        request.cadence = once(localNow().plusDays(1));
        request.enabled = false;
        final Long id = saveAndGetId(request);
        change(id, s -> {
            final ScheduleParams params = s.getScheduleParams();
            params.cadence.startOn = System.currentTimeMillis() / MINUTE * MINUTE - 60 * MINUTE;
            s.updateParams(params);
        });

        assertError("01.872.200", scheduleService.targetState(id, ENABLED, context()).getErrorMessagesAsList());
        assertEquals(DISABLED, stateOf(id));
    }

    @Test
    public void test_targetState_completed_isRefused() {
        final Long id = saveAndGetId(new Request());
        assertError("01.874.100", scheduleService.targetState(id, COMPLETED, context()).getErrorMessagesAsList());
    }

    @Test
    public void test_disable_cancelsWhatIsClaimed_andItCanNotBeLaunchedAnyMore() {
        final Long id = saveAndGetId(new Request());
        final Long runId = runNow(id);
        assertEquals(ScheduleEnums.RunState.CLAIMED, runStateOf(runId));

        assertFalse(scheduleService.targetState(id, DISABLED, context()).isErrorMessages());

        assertEquals(DISABLED, stateOf(id));
        assertEquals(ScheduleEnums.RunState.CANCELLED, runStateOf(runId));
        assertNotNull(run(runId).finishedOn);
        assertBindRefused(runId);
    }

    @Test
    public void test_disable_completedScheduleKeepsItsState() {
        final Request request = new Request();
        request.cadence = once(localNow().plusDays(1));
        final Long id = saveAndGetId(request);
        final Long runId = runNow(id);
        change(id, s -> s.state = COMPLETED.name());

        assertFalse(scheduleService.targetState(id, DISABLED, context()).isErrorMessages());

        assertEquals(COMPLETED, stateOf(id));
        assertEquals(ScheduleEnums.RunState.CANCELLED, runStateOf(runId), "the repeated attempts of a ONCE can be stopped");
    }

    // --- run now

    @Test
    public void test_runNow_ofADisabledSchedule() {
        final Request request = new Request();
        request.enabled = false;
        final Long id = saveAndGetId(request);
        final Long nextFireOn = schedule(id).nextFireOn;

        final Long runId = runNow(id);

        assertEquals(ScheduleEnums.RunState.CLAIMED, runStateOf(runId));
        assertEquals(ScheduleEnums.RunKind.MANUAL.name(), run(runId).kind);
        assertEquals(DISABLED, stateOf(id));
        assertEquals(nextFireOn, schedule(id).nextFireOn);

        assertError("01.874.180", scheduleService.runNow(id, context()).getErrorMessagesAsList());
        assertEquals(1, runs(id).size(), "the run which waits for its launch holds the only place");
    }

    @Test
    public void test_runNow_limitIsReached_theMessageNamesTheExecContexts() {
        final Long id = saveAndGetId(new Request());
        final ExecContextImpl ec = startByHand(getSourceCode(), null);

        final List<String> errors = scheduleService.runNow(id, context()).getErrorMessagesAsList();
        assertError("01.874.180", errors);
        assertTrue(errors.getFirst().contains("[" + ec.id + "]"), errors.getFirst());

        toFinished(ec.id);
        runNow(id);
    }

    @Test
    public void test_runNow_underTheHold_isRefused() {
        final Long id = saveAndGetId(new Request());
        assertFalse(scheduleService.isOnHold());

        scheduleService.setOnHold(true);
        assertTrue(scheduleService.isOnHold());
        assertTrue(scheduleService.getSchedules(null, context()).onHold);
        assertError("01.874.160", scheduleService.runNow(id, context()).getErrorMessagesAsList());
        assertEquals(List.of(), runs(id));

        scheduleService.setOnHold(false);
        runNow(id);
    }

    // --- delete

    @Test
    public void test_delete_runsGoWithTheSchedule() {
        final Long id = saveAndGetId(new Request());
        final Long runId = runNow(id);

        assertFalse(scheduleService.delete(id, context()).isErrorMessages());

        assertNull(scheduleRepository.findByIdNullable(id));
        assertNull(scheduleRunRepository.findByIdNullable(runId));
        assertBindRefused(runId);
        assertError("01.874.380", scheduleService.delete(id, context()).getErrorMessagesAsList());
    }

    // --- what holds the places

    @Test
    public void test_findActive() {
        final SourceCodeImpl older = deploy(uid + "-a", 0);
        final SourceCodeImpl newer = deploy(uid + "-b", 0);
        final ExecContextImpl ofOlder = startByHand(older, null);
        final ExecContextImpl started = startByHand(newer, null);
        final ExecContextImpl stopped = startByHand(newer, null);
        toState(stopped.id, EnumsApi.ExecContextState.STOPPED);
        toFinished(startByHand(newer, null).id);
        startByHand(newer, ofOlder.id);

        final List<Long> active = scheduleService.findActive(newer.uid, ScheduleEnums.UidMatch.EXACT);
        assertEquals(List.of(stopped.id, started.id), active, "newest first, without the FINISHED one and without the child");
        assertEquals(execContextRepositoryLocal.countInProgress(newer.uid), active.size(), "as many as the limit of the SourceCode counts");

        assertEquals(List.of(stopped.id, started.id, ofOlder.id), scheduleService.findActive(uid + "-", ScheduleEnums.UidMatch.PREFIX),
                "the older version holds a place too");
    }

    // --- reads

    @Test
    public void test_getSchedules_andRuns() {
        final Request request = new Request();
        final Long id = saveAndGetId(request);
        final Long runId = runNow(id);

        final ScheduleData.SchedulesResult r = scheduleService.getSchedules(17L, context());
        assertEquals(17L, r.lastTickOn);
        final ScheduleData.ScheduleItem item = r.items.stream().filter(i -> i.id().equals(id)).findFirst().orElseThrow();
        assertEquals(request.name, item.name());
        assertNotNull(item.lastRun());
        assertEquals(runId, item.lastRun().id());
        assertEquals(ScheduleEnums.RunState.CLAIMED, item.lastRun().state());

        final List<ScheduleData.RunItem> runs = scheduleService.getRuns(id, PageRequest.of(0, 10), context()).runs.getContent();
        assertEquals(List.of(runId), runs.stream().map(ScheduleData.RunItem::id).toList());
    }

    @Test
    public void test_preview() {
        final ScheduleData.PreviewResult repeating = scheduleService.preview(every(INTERVAL, 5, null));
        assertEquals(INTERVAL, repeating.kind);
        assertEquals(5, repeating.nextTimes.size());

        final ScheduleData.PreviewResult once = scheduleService.preview(once(LocalDateTime.parse("2099-01-01T09:00")));
        assertEquals(ONCE, once.kind);
        assertEquals(List.of(Instant.parse("2099-01-01T17:00:00Z").toEpochMilli()), once.nextTimes);

        assertError("01.872.120", scheduleService.preview(every(INTERVAL, 0, null)).getErrorMessagesAsList());
    }

    @Test
    public void test_scheduleOfAnotherCompany_isNotFound() {
        final Request request = new Request();
        final Long id = saveAndGetId(request);
        final UserContext other = contextOf(getCompany().getUniqueId() + 1000);

        assertError("01.874.380", scheduleService.getSchedule(id, other).getErrorMessagesAsList());
        assertError("01.874.380", scheduleService.getRuns(id, PageRequest.of(0, 10), other).getErrorMessagesAsList());
        assertError("01.874.380", scheduleService.targetState(id, DISABLED, other).getErrorMessagesAsList());
        assertError("01.874.380", scheduleService.runNow(id, other).getErrorMessagesAsList());
        assertError("01.874.380", scheduleService.delete(id, other).getErrorMessagesAsList());
        assertTrue(scheduleService.getSchedules(null, other).items.stream().noneMatch(i -> i.id().equals(id)));

        assertEquals(ENABLED, stateOf(id));
        assertEquals(List.of(), runs(id));
    }

    // --- helpers

    /** A launch in flight asks for this inside the transaction which creates the ExecContext. */
    private void assertBindRefused(Long runId) {
        final CommonRollbackException e = assertThrows(CommonRollbackException.class, () -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(s -> scheduleTxService.bindExecContext(runId, 1L, new ScheduleRunParams())));
        assertTrue(e.messages.getFirst().startsWith("01.875.020"), e.messages.toString());
    }

    /** What only the clock does, or time itself. */
    private void change(Long scheduleId, Consumer<Schedule> change) {
        final Schedule s = Objects.requireNonNull(scheduleRepository.findByIdNullable(scheduleId));
        change.accept(s);
        scheduleRepository.save(s);
    }
}
