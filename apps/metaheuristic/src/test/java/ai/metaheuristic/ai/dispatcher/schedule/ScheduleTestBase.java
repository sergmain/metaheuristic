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

import ai.metaheuristic.ai.SharedItEnv;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.Schedule;
import ai.metaheuristic.ai.dispatcher.beans.ScheduleRun;
import ai.metaheuristic.ai.dispatcher.beans.SourceCodeImpl;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.data.ScheduleData;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorTopLevelService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextFSM;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTopLevelService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ScheduleRunRepository;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeCache;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeService;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeTxService;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams.InputValue;
import ai.metaheuristic.ai.yaml.schedule.ScheduleRunParams;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.data.source_code.SourceCodeApiData;
import ai.metaheuristic.commons.account.UserContext;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * What the tests of the scheduler share: a SourceCode of the {@code @Test}'s own, schedules which are deleted after it, and
 * ExecContexts started and ended by hand.
 *
 * <p>The launch queue is suspended: a run which was handed over waits there, and a {@code @Test} launches it by hand.
 *
 * <p>The uid of the SourceCode has a timestamp: the harness leaves ExecContexts STOPPED, and those hold places. The only
 * process calls the external function-01:1.1 of the harness, which nothing executes, so an ExecContext stays STARTED until
 * the {@code @Test} ends it.
 */
public abstract class ScheduleTestBase extends PreparingSourceCode {

    protected static final String LA = "America/Los_Angeles";
    protected static final ZoneId LA_ZONE = ZoneId.of(LA);
    protected static final long MINUTE = 60_000L;

    @Autowired protected ScheduleService scheduleService;
    @Autowired protected ScheduleTxService scheduleTxService;
    @Autowired protected ScheduleLaunchService scheduleLaunchService;
    @Autowired protected ScheduleRepository scheduleRepository;
    @Autowired protected ScheduleRunRepository scheduleRunRepository;
    @Autowired protected ExecContextRepository execContextRepositoryLocal;
    @Autowired protected ExecContextCache execContextCacheLocal;
    @Autowired protected SourceCodeTxService sourceCodeTxServiceLocal;
    @Autowired private ExecContextCreatorTopLevelService execContextCreatorTopLevelServiceLocal;
    @Autowired private ExecContextTopLevelService execContextTopLevelServiceLocal;
    @Autowired private ExecContextFSM execContextFSMLocal;
    @Autowired private SourceCodeService sourceCodeServiceLocal;
    @Autowired private SourceCodeCache sourceCodeCacheLocal;

    // a field: the harness asks for the source more than once, and the uid has to be the same
    protected final String uid = "test-schedule-1.0-" + System.currentTimeMillis();

    protected final Set<Long> scheduleIds = new LinkedHashSet<>();

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://" + uid, EnumsApi.SourceCodeLang.mhsc, mhsc(uid, 0));
    }

    /** alpha is required, the other inputs are nullable. */
    protected static String mhsc(String uid, int instances) {
        return """
                source "%s" %s {
                    variables {
                        <- alpha, nothing?, scheduledOn?, firedOn?, runId?, production?
                    }
                    def f = "function-01:1.1"
                    step := ${f} {
                        <- alpha
                    }
                }
                """.formatted(uid, instances == 0 ? "" : "(instances = " + instances + ")");
    }

    @BeforeEach
    public void suspendLaunchQueue() {
        scheduleLaunchService.getLaunchQueue().registerProcessSuspender(() -> true);
    }

    @AfterEach
    public void deleteSchedules() {
        scheduleService.setOnHold(false);
        for (Long id : scheduleIds) {
            scheduleService.delete(id, context());
        }
        // an event which arrives after that finds no run
        scheduleLaunchService.getLaunchQueue().clearQueue();
        scheduleLaunchService.getLaunchQueue().deRegisterProcessSuspender();
    }

    protected UserContext context() {
        return contextOf(getCompany().getUniqueId());
    }

    protected UserContext contextOf(Long companyId) {
        final Long accountId = getAccount().id;
        return new UserContext() {
            public Long getAccountId() { return accountId; }
            public Long getCompanyId() { return companyId; }
            public String getUsername() { return "schedule-test"; }
        };
    }

    // --- schedules

    protected static ScheduleData.CadenceRequest every(ScheduleEnums.CadenceKind kind, @Nullable Integer minutes, @Nullable LocalDateTime startAt) {
        return new ScheduleData.CadenceRequest(kind, LA, null, minutes, startAt, null);
    }

    protected static ScheduleData.CadenceRequest once(LocalDateTime startAt) {
        return new ScheduleData.CadenceRequest(ScheduleEnums.CadenceKind.ONCE, LA, null, null, startAt, null);
    }

    protected static LocalDateTime localNow() {
        return LocalDateTime.now(LA_ZONE).truncatedTo(ChronoUnit.MINUTES);
    }

    /** A request which can be saved; a {@code @Test} changes what it is about. */
    protected class Request {
        public @Nullable Long id = null;
        public String name = SharedItEnv.uniqueCode("schedule");
        public String sourceCodeUid = uid;
        public ScheduleEnums.UidMatch uidMatch = ScheduleEnums.UidMatch.EXACT;
        public ScheduleData.CadenceRequest cadence = every(ScheduleEnums.CadenceKind.INTERVAL, 5, null);
        public final Map<String, InputValue> inputs = new LinkedHashMap<>();
        public int instances = 1;
        public ScheduleEnums.Missed missed = ScheduleEnums.Missed.FIRE_ONCE;
        public int missedGraceSeconds = 120;
        public int disableAfterFailures = 5;
        public int keepRuns = 0;
        public @Nullable String desc = null;
        public boolean enabled = true;

        public Request() {
            inputs.put("alpha", new InputValue("alpha-value", null));
            inputs.put("nothing", new InputValue(null, null));
            inputs.put("scheduledOn", new InputValue(null, ScheduleEnums.FireValue.SCHEDULED_ON));
            inputs.put("firedOn", new InputValue(null, ScheduleEnums.FireValue.FIRED_ON));
            inputs.put("runId", new InputValue(null, ScheduleEnums.FireValue.RUN_ID));
            inputs.put("production", new InputValue(null, null));
        }

        public Request production() {
            inputs.put("production", new InputValue("true", null));
            return this;
        }

        public ScheduleData.SaveRequest toRequest() {
            return new ScheduleData.SaveRequest(id, name, sourceCodeUid, uidMatch, cadence, Map.copyOf(inputs), instances,
                    missed, missedGraceSeconds, disableAfterFailures, keepRuns, desc, enabled);
        }
    }

    protected ScheduleData.ScheduleResult save(Request request) {
        final ScheduleData.ScheduleResult r = scheduleService.save(request.toRequest(), context());
        assertFalse(r.isErrorMessages(), r.getErrorMessagesAsStr());
        scheduleIds.add(r.schedule.id());
        return r;
    }

    protected Long saveAndGetId(Request request) {
        return save(request).schedule.id();
    }

    protected Schedule schedule(Long scheduleId) {
        return Objects.requireNonNull(scheduleRepository.findByIdNullable(scheduleId));
    }

    protected ScheduleEnums.State stateOf(Long scheduleId) {
        return ScheduleEnums.State.valueOf(schedule(scheduleId).state);
    }

    protected ScheduleRun run(Long runId) {
        return Objects.requireNonNull(scheduleRunRepository.findByIdNullable(runId));
    }

    protected ScheduleEnums.RunState runStateOf(Long runId) {
        return ScheduleEnums.RunState.valueOf(run(runId).state);
    }

    /** Newest first. */
    protected List<ScheduleRun> runs(Long scheduleId) {
        return scheduleRunRepository.findByScheduleId(PageRequest.of(0, 100), scheduleId).getContent();
    }

    protected Long runNow(Long scheduleId) {
        final ScheduleData.RunResult r = scheduleService.runNow(scheduleId, context());
        assertFalse(r.isErrorMessages(), r.getErrorMessagesAsStr());
        return Objects.requireNonNull(r.runId);
    }

    /** A run as the clock makes it. */
    protected Long timerRun(Long scheduleId, long scheduledOn) {
        final ScheduleRun r = new ScheduleRun();
        r.scheduleId = scheduleId;
        r.kind = ScheduleEnums.RunKind.TIMER.name();
        r.scheduledOn = scheduledOn;
        r.state = ScheduleEnums.RunState.CLAIMED.name();
        r.createdOn = scheduledOn;
        r.updateParams(new ScheduleRunParams());
        return scheduleRunRepository.save(r).id;
    }

    /** What only the clock does, or time itself. */
    protected void change(Long scheduleId, Consumer<Schedule> change) {
        final Schedule s = schedule(scheduleId);
        change.accept(s);
        scheduleRepository.save(s);
    }

    protected static void assertError(String code, List<String> errors) {
        assertEquals(1, errors.size(), "one error is expected, actual: " + errors);
        assertTrue(errors.getFirst().startsWith(code), "expected " + code + ", actual: " + errors);
    }

    // --- SourceCodes and ExecContexts

    protected SourceCodeImpl deploy(String sourceCodeUid, int instances) {
        final SourceCodeApiData.SourceCodeResult r = sourceCodeServiceLocal.createSourceCode(
                mhsc(sourceCodeUid, instances), EnumsApi.SourceCodeLang.mhsc, getCompany().getUniqueId());
        assertFalse(r.isErrorMessages(), r.getErrorMessagesAsStr());
        return Objects.requireNonNull(sourceCodeCacheLocal.findById(r.id));
    }

    /** An ExecContext started by a person; {@code root} - a child of that ExecContext. */
    protected ExecContextImpl startByHand(SourceCodeImpl sourceCode, @Nullable Long root) {
        final ExecContextCreatorService.ExecContextCreationResult r = execContextCreatorTopLevelServiceLocal.createExecContextAndStart(
                sourceCode.id, new ExecContextApiData.UserExecContext(getAccount().id, getCompany().getUniqueId()), true,
                root == null ? null : new ExecContextData.RootAndParent(root, root),
                new ExecContextData.ExecContextCreationInfo("by hand"),
                ScheduleUtils.inputs(new Request().inputs, 0, 0, 0));
        assertFalse(r.isErrorMessages(), r.getErrorMessagesAsStr());
        return r.execContext;
    }

    protected void toState(Long execContextId, EnumsApi.ExecContextState state) {
        execContextTopLevelServiceLocal.execContextTargetState(execContextId, state, getCompany().getUniqueId());
        assertEquals(state.code, execContextState(execContextId), "FIXTURE: the state of the ExecContext");
    }

    protected void toFinished(Long execContextId) {
        ExecContextSyncService.getWithSyncVoid(execContextId, () -> execContextFSMLocal.toFinished(execContextId));
        assertEquals(EnumsApi.ExecContextState.FINISHED.code, execContextState(execContextId), "FIXTURE: the state of the ExecContext");
    }

    protected int execContextState(Long execContextId) {
        return Objects.requireNonNull(execContextCacheLocal.findById(execContextId, true)).state;
    }

    /** Every ExecContext of the SourceCode, whatever its state. */
    protected List<Long> execContextIds(SourceCodeImpl sourceCode) {
        return execContextRepositoryLocal.findIdsBySourceCodeId(sourceCode.id).stream().sorted().toList();
    }
}
