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

package ai.metaheuristic.ai.dispatcher.execution_gate;

import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.S;
import ai.metaheuristic.ai.dispatcher.beans.ExecutionGate;
import ai.metaheuristic.ai.dispatcher.data.GateData;
import ai.metaheuristic.ai.Enums;
import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.data.ProcessorData;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.event.events.ExecutionGateChangedEvent;
import ai.metaheuristic.ai.dispatcher.function.FunctionService;
import ai.metaheuristic.ai.dispatcher.repositories.ExecutionGateRepository;
import ai.metaheuristic.ai.dispatcher.task.TaskQueue;
import ai.metaheuristic.ai.yaml.execution_gate.ExecutionGateParams;
import ai.metaheuristic.commons.yaml.function.FunctionConfigYaml;
import ai.metaheuristic.commons.yaml.task.TaskParamsYaml;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.stream.Stream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Owns the question "may work be handed out for this key right now?".
 *
 * <p>The shape is a component that is QUERIED constantly and WRITTEN rarely, so the two paths are
 * built differently:
 *
 * <ul>
 * <li><b>Reads are memory only.</b> {@link #blockedUntil} never touches the database. It is called
 *     for every candidate on every poll, and a query there would put the database on the hot path of
 *     task assignment.</li>
 * <li><b>Writes are database first.</b> {@link #quarantine} commits the row and lets the post-commit
 *     event update memory. Memory is a cache of committed truth, never the origin of it — writing
 *     memory first would mean a rolled-back transaction leaves a block that no row justifies, and
 *     nothing would ever clear it.</li>
 * </ul>
 *
 * <p>The map here holds DURABLE decisions only, loaded from one table. Facts a Processor reports
 * about itself belong in a separate structure with its own lifetime: those are rebuilt from the
 * Processors on reconnect and backed by no table, so mixing them into a map loaded from the database
 * at startup would confuse a decision with an observation.
 *
 * <p>Error code prefix: {@code 01.320.} (unique to this class).
 *
 * @author Sergio Lissner
 * Date: 8/14/2026
 */
@Service
@Profile("dispatcher")
@Slf4j
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ExecutionGateService {

    private final ExecutionGateRepository executionGateRepository;
    private final ExecutionGateTxService executionGateTxService;
    private final FunctionService functionService;
    private final ExecContextCache execContextCache;
    private final Globals globals;

    /** Durable decisions, keyed by what they cover. Mutated only by the post-commit listener below. */
    private final Map<GateData.GateKey, GateData.GateRecord> records = new ConcurrentHashMap<>();

    /**
     * Reported facts: which Processors have said they are ready to run which Function.
     *
     * <p>❗ A SEPARATE structure from {@link #records}, and not by accident. Those are decisions this
     * dispatcher made and committed; these are claims the Processors made about themselves. Mixing
     * them would put something rebuilt on every reconnect into a map loaded from the database at
     * startup, where a stale copy could only ever be wrong — the Processor is the authority and
     * re-reports.
     *
     * <p>Entries expire two hours after they were last consulted, which is why this is a
     * {@code LinkedHashMap} with an eviction rule rather than a plain map: a fleet that churns
     * Processors would otherwise grow this without bound.
     */
    private final LinkedHashMap<String, GateData.FunctionReadiness> functionReadiness = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, GateData.FunctionReadiness> eldest) {
            return ExecutionGateUtils.readinessEntryExpired(eldest.getValue().mills, System.currentTimeMillis());
        }
    };

    private final ReentrantReadWriteLock readinessLock = new ReentrantReadWriteLock();

    /**
     * A Function's declared analyzer rules, by Function code.
     *
     * <p>Never invalidated, and it does not need to be: a Function's code carries its version, so one
     * code always names the same content. Correcting a rule means publishing a new version, which is a
     * new code and therefore a new entry.
     *
     * <p>❗ The value is a private deep copy, NOT the list inside the parsed descriptor — see
     * {@link ExecutionGateUtils#copyAnalyzers}. This is read on the recovery path, once per failed Task
     * per pass, which is why it is cached at all.
     */
    private final Map<String, List<FunctionConfigYaml.Analyzer>> analyzersByFunctionCode = new ConcurrentHashMap<>();

    /**
     * The analyzer rules MH ships for every Function, from mh-api-analyzers.yaml - read once, here, when
     * the Dispatcher starts, and joined into every Function's rules by {@link #loadAnalyzers}.
     *
     * <p>❗ A missing or broken file fails the start, see {@link ExecutionGateUtils#readApiAnalyzers}. Being
     * fixed for the life of the process is also why {@link #analyzersByFunctionCode} still needs no
     * invalidation: a changed file arrives only with a new MH build, i.e. a restart.
     */
    private final List<FunctionConfigYaml.Analyzer> mhApiAnalyzers =
            ExecutionGateUtils.readApiAnalyzers(ExecutionGateUtils.MH_API_ANALYZERS_YAML);

    /**
     * The company an ExecContext belongs to. Cached for the same reason as the analyzers above: this is
     * consulted for every candidate Task on every poll, and an ExecContext's company never changes.
     */
    private final Map<Long, Long> companyIdByExecContextId = new ConcurrentHashMap<>();

    /** Starts per minute of the API keys a provider pushed back on. In memory: a restart finds the rate again. */
    private final ApiThrottle apiThrottle = new ApiThrottle();

    /** One writer per key at a time - see {@link #quarantine}. */
    private final Map<GateData.GateKey, Object> quarantineLocks = new ConcurrentHashMap<>();

    @PostConstruct
    public void loadCommittedRecords() {
        log.info("01.320.180 {} analyzer rule(s) from {} apply to every Function",
                mhApiAnalyzers.size(), ExecutionGateUtils.MH_API_ANALYZERS_YAML);
        try {
            final long now = System.currentTimeMillis();
            final List<ExecutionGate> live = executionGateRepository.findAllLive(now);
            for (ExecutionGate gate : live) {
                final EnumsApi.GateScope scope = toScope(gate.scope);
                if (scope == null) {
                    continue;
                }
                records.put(new GateData.GateKey(scope, gate.refKey),
                        new GateData.GateRecord(scope, gate.refKey, gate.blockedUntil, gate.reasonCode));
            }
            log.info("01.320.020 loaded {} live execution gate record(s)", records.size());
        }
        catch (Throwable th) {
            // a dispatcher that cannot read this table must still start: an empty map means nothing
            // is blocked, which is the permissive failure and the correct one - the alternative is a
            // dispatcher that refuses to boot because of a table nothing has written to yet
            log.error("01.320.040 can't load execution gate records, continuing with none", th);
        }
    }

    /**
     * Is this Task covered by a live block on its Function or on the API key it would spend?
     *
     * <p>This is where a block opened from a Function's own console analysis actually withholds work.
     * The recovery pass opens the block and resets the Task normally; the Task then sits in the queue
     * and is passed over here until the block clears.
     *
     * <p>❗ Both keys are built by {@link ExecutionGateUtils#refKeyFor}, the same function the recovery
     * pass uses to open the block. A second, hand-rolled key here would be the worst kind of bug —
     * blocks would be opened under one key and looked up under another, so nothing would ever be
     * withheld and no test of either side alone would notice.
     */
    public GateData.Admission admitQuarantine(Long execContextId, TaskParamsYaml tpy) {
        final String functionKey = ExecutionGateUtils.refKeyFor(EnumsApi.GateScope.function, null, null, tpy);
        if (functionKey != null && blockedUntil(EnumsApi.GateScope.function, functionKey) != null) {
            return GateData.Admission.rejected(Enums.TaskRejectingStatus.function_is_quarantined);
        }
        if (tpy.task.function.api != null) {
            final String apiKey = ExecutionGateUtils.refKeyFor(EnumsApi.GateScope.api, companyIdOf(execContextId), null, tpy);
            if (apiKey != null && blockedUntil(EnumsApi.GateScope.api, apiKey) != null) {
                return GateData.Admission.rejected(Enums.TaskRejectingStatus.api_is_quarantined);
            }
        }
        return GateData.Admission.ADMITTED;
    }

    /**
     * Admits a Task using an API key while its key started fewer Tasks in the last minute than the
     * provider last held - see {@link ApiThrottle}. A Task with no API key, and a key the provider never
     * pushed back on, are always admitted.
     */
    public GateData.Admission admitApiRate(Long execContextId, TaskParamsYaml tpy) {
        final String apiKey = apiKeyOf(execContextId, tpy);
        if (apiKey != null && !apiThrottle.admit(apiKey, System.currentTimeMillis())) {
            return GateData.Admission.rejected(Enums.TaskRejectingStatus.api_rate_limited);
        }
        return GateData.Admission.ADMITTED;
    }

    /** A Task using an API key was given to a Processor. */
    public void apiTaskStarted(Long execContextId, TaskParamsYaml tpy) {
        final String apiKey = apiKeyOf(execContextId, tpy);
        if (apiKey != null) {
            apiThrottle.started(apiKey, System.currentTimeMillis());
        }
    }

    /** A Task using an API key finished OK. */
    public void apiTaskSucceeded(Long execContextId, TaskParamsYaml tpy) {
        final String apiKey = apiKeyOf(execContextId, tpy);
        if (apiKey != null) {
            apiThrottle.succeeded(apiKey, System.currentTimeMillis());
        }
    }

    /** The provider refused a call made with this key; {@code apiKey} is the refKey an api-scope block has. */
    public void apiPushback(String apiKey) {
        apiThrottle.pushback(apiKey, System.currentTimeMillis());
    }

    /** Starts per minute allowed for this API key, or null while it isn't limited. */
    @Nullable
    public Integer apiStartsPerMinuteLimit(String apiKey) {
        return apiThrottle.limit(apiKey);
    }

    @Nullable
    private String apiKeyOf(Long execContextId, TaskParamsYaml tpy) {
        if (tpy.task.function.api == null) {
            return null;
        }
        return ExecutionGateUtils.refKeyFor(EnumsApi.GateScope.api, companyIdOf(execContextId), null, tpy);
    }

    @Nullable
    private Long companyIdOf(Long execContextId) {
        // a null result is not cached - ConcurrentHashMap.computeIfAbsent doesn't store one - which is
        // the behaviour wanted: a missing ExecContext is abnormal and shouldn't be remembered
        return companyIdByExecContextId.computeIfAbsent(execContextId, id -> {
            final ExecContextImpl ec = execContextCache.findById(id, true);
            return ec == null ? null : ec.companyId;
        });
    }

    /**
     * The five checks comparing what a Task DECLARES against what a Processor REPORTS.
     *
     * <p>❗ Deliberately NOT composed with {@link #admitParamsVersion} into one call. The assignment
     * loop evaluates readiness and quotas BETWEEN the two, so a Task failing this and one of those must
     * keep reporting whichever it reported before — and moving the params-version check earlier would
     * also surface its ClassCastException for Tasks that readiness previously filtered out first.
     */
    public GateData.Admission admitStatelessFacts(ProcessorData.ProcessorAndCoreParams pacp, TaskQueue.QueuedTask queuedTask, boolean isAcceptOnlySigned) {
        return ExecutionGateUtils.admitStatelessFacts(pacp, queuedTask, isAcceptOnlySigned,
                fc -> functionService.trusted(fc.sourcing, fc.git));
    }

    /** Whether the Task's params can be expressed at the version this Processor understands. */
    public GateData.Admission admitParamsVersion(ProcessorData.ProcessorAndCoreParams pacp, TaskQueue.QueuedTask queuedTask) {
        return ExecutionGateUtils.admitParamsVersion(pacp, queuedTask);
    }

    /**
     * Has this Processor reported every Function this Task needs — main, pre and post — as ready?
     *
     * <p>A REPORTED FACT, deliberately not part of {@link #admit}: a Processor lacking a Function is
     * grounds to skip this Task for this Processor, never to withhold work from it more broadly.
     */
    public boolean allFunctionsReady(Long processorId, TaskParamsYaml tpy) {
        return isProcessorReadyLogged(readinessKey(tpy.task.function), processorId);
    }

    /**
     * What a readiness report is keyed by.
     *
     * <p>A Function code is enough for dispatcher sourcing: the code identifies the bytes, so a Processor
     * holding that code holds the only version there is.
     *
     * <p>❗ It is NOT enough for git sourcing. The same code is pinned to a revision per ExecContext, so
     * two ExecContexts can legitimately need the same Function at two different shas, and a report that
     * said only "I have mh-verify.hello-git_1.1" would admit a Task whose revision the Processor has
     * never fetched. The revision is therefore part of the identity of what was reported.
     */
    public static String readinessKey(TaskParamsYaml.FunctionConfig fc) {
        return fc.sourcing==EnumsApi.FunctionSourcing.git && fc.git!=null
                ? readinessKey(fc.code, fc.git.commit)
                : fc.code;
    }

    /** The same key, for the two sides that hold a code and a sha rather than a whole FunctionConfig. */
    public static String readinessKey(String functionCode, @Nullable String commit) {
        return S.b(commit) ? functionCode : functionCode + KEY_SEPARATOR + commit;
    }

    /**
     * The Function code inside a readiness key.
     *
     * <p>❗ Needed because a report arrives as keys, and anything asking "is this Function still active"
     * is asking about the code. A git key carries a revision the code itself never contains, so the two
     * must not be compared directly - that mismatch silently drops every git readiness report.
     */
    public static String functionCodeOfReadinessKey(String key) {
        final int idx = key.lastIndexOf(KEY_SEPARATOR);
        return idx<0 ? key : key.substring(0, idx);
    }

    private static final char KEY_SEPARATOR = '@';

    private boolean isProcessorReadyLogged(String functionCode, Long processorId) {
        final boolean ready = isProcessorReady(functionCode, processorId);
        if (!ready) {
            log.debug("01.320.100 function {} at processor #{} isn't ready.", functionCode, processorId);
        }
        return ready;
    }

    /**
     * The deadline covering a key, or null when nothing does. In-memory, no database access.
     */
    @Nullable
    public Long blockedUntil(EnumsApi.GateScope scope, String refKey) {
        return ExecutionGateUtils.blockedUntil(records, scope, refKey, System.currentTimeMillis());
    }

    /**
     * The live record covering a key, or null. Where {@link #blockedUntil} answers "for how long",
     * this answers "and why" — which is what a human looking at a stalled Processor actually needs.
     */
    public GateData.@Nullable GateRecord liveRecord(EnumsApi.GateScope scope, String refKey) {
        final GateData.GateRecord record = records.get(new GateData.GateKey(scope, refKey));
        return (record != null && ExecutionGateUtils.isLive(record.blockedUntil(), System.currentTimeMillis())) ? record : null;
    }

    /**
     * Blocks a key until a deadline, extending an existing block rather than stacking a second.
     *
     * <p>The decision of whether there is anything to do happens here, before a transaction is
     * opened: re-blocking a key that is already blocked for longer is common — every failing sibling
     * Task of a quarantined Function asks for it — and it must not cost a write each time.
     */
    public void quarantine(EnumsApi.GateScope scope, String refKey, long blockedUntil, String reasonCode, ExecutionGateParams params) {
        final long now = System.currentTimeMillis();
        if (!ExecutionGateUtils.isLive(blockedUntil, now)) {
            log.warn("01.320.060 refusing to open an already-expired execution gate, scope: {}, refKey: {}, blockedUntil: {}",
                    scope, refKey, blockedUntil);
            return;
        }
        final GateData.GateKey key = new GateData.GateKey(scope, refKey);
        // ❗ one writer per key. The failures of one burst are analyzed concurrently (ExecContextTaskResettingTopLevelService.
        // analyzeFailure) and each blocks the same key: two callers finding no row both inserted it, and the unique index on
        // (SCOPE, REF_KEY) refused the second - 11 of 21 analyses on 2026-12-25. Serialized, the second finds the row the
        // first committed and extends it. Every caller is outside a transaction, so the first one's write is committed here.
        synchronized (quarantineLocks.computeIfAbsent(key, k -> new Object())) {
            final GateData.GateRecord existing = records.get(key);
            if (existing != null && ExecutionGateUtils.isLive(existing.blockedUntil(), now) && existing.blockedUntil() >= blockedUntil) {
                // already covered for at least as long; nothing to commit
                return;
            }
            executionGateTxService.createOrExtend(scope, refKey, ExecutionGateUtils.resolveDeadline(existing, blockedUntil, now), reasonCode, params);
        }
    }

    /**
     * Clears a block ahead of its deadline. A key that is not blocked costs nothing.
     */
    public void release(EnumsApi.GateScope scope, String refKey) {
        if (!records.containsKey(new GateData.GateKey(scope, refKey))) {
            return;
        }
        executionGateTxService.delete(scope, refKey);
    }

    /**
     * The ONLY writer of the in-memory map. It runs after the transaction committed, so anything it
     * applies is already durable.
     */
    @Async
    @EventListener
    public void handleExecutionGateChangedEvent(ExecutionGateChangedEvent event) {
        if (event.removed) {
            records.remove(new GateData.GateKey(event.scope, event.refKey));
            return;
        }
        records.put(new GateData.GateKey(event.scope, event.refKey),
                new GateData.GateRecord(event.scope, event.refKey, event.blockedUntil, event.reasonCode));
    }

    /**
     * Records that a Processor has this Function ready.
     *
     * @return true when the pair was NOT registered before. ❗ The caller uses this to decide whether
     *         to re-notify Processors, so a {@code void} signature here would silently drop the wake-up
     *         that lets Tasks waiting on a newly-ready Function get picked up.
     */
    public boolean recordFunctionReadiness(String functionCode, Long processorId) {
        readinessLock.writeLock().lock();
        try {
            return functionReadiness.computeIfAbsent(functionCode, o -> new GateData.FunctionReadiness()).ids.add(processorId);
        } finally {
            readinessLock.writeLock().unlock();
        }
    }

    /**
     * The analyzer rules declared by a Function, or an empty list when it declares none.
     * (Now: every rule that applies to the Function - the operator's, the Function's own, then the rules MH
     * ships in mh-api-analyzers.yaml - joined by {@link ExecutionGateUtils#joinAnalyzers}. It is empty only
     * when all three are.)
     *
     * <p>⚠️ A Function that cannot be found is treated as declaring none rather than as an error. This
     * runs while handling a failure that has already happened, and a Function deleted since the Task
     * was created must not turn one failed Task into a failed recovery pass for the whole ExecContext.
     */
    public List<FunctionConfigYaml.Analyzer> analyzersOf(String functionCode) {
        return analyzersByFunctionCode.computeIfAbsent(functionCode, this::loadAnalyzers);
    }

    private List<FunctionConfigYaml.Analyzer> loadAnalyzers(String functionCode) {
        // ⚠️ CONCATENATED, not merged. Every rule from both sites applies and none is discarded: two
        // rules opening a block on the same key resolve on the BLOCK, where resolveDeadline already
        // keeps the longer deadline. An earlier version deduplicated by analyzer name, which threw away
        // a rule whenever two happened to share a label — and a label is not an identity.
        final List<FunctionConfigYaml.Analyzer> dispatcherLevel =
                ExecutionGateUtils.copyAnalyzers(globals.dispatcher.executionGate.analyzers);

        final ai.metaheuristic.ai.dispatcher.beans.Function function = functionService.findByCode(functionCode);
        if (function == null) {
            log.warn("01.320.120 function {} wasn't found while reading its analyzers", functionCode);
            // the rules MH ships still apply: they don't depend on the Function's descriptor
            return ExecutionGateUtils.joinAnalyzers(dispatcherLevel, List.of(), mhApiAnalyzers);
        }
        final List<FunctionConfigYaml.Analyzer> functionLevel =
                ExecutionGateUtils.copyAnalyzers(function.getFunctionConfigYaml().function.analyzers);

        // a Function may not redefine a rule MH ships: its rule of the same name is skipped, and said so once -
        // this runs once per Function code, the result is cached in analyzersByFunctionCode
        for (FunctionConfigYaml.Analyzer skipped : ExecutionGateUtils.shadowedByMhRules(functionLevel, mhApiAnalyzers)) {
            log.warn("01.320.200 function {} declares analyzer '{}', a name reserved by {}; the Function's rule is skipped and the shipped one applies",
                    functionCode, skipped.name, ExecutionGateUtils.MH_API_ANALYZERS_YAML);
        }

        // dispatcher rules first, so an operator's rule is consulted before a Function author's when
        // both match the same console — first hit wins downstream
        // (and MH's own rules from mh-api-analyzers.yaml last, the most general - see joinAnalyzers)
        return ExecutionGateUtils.joinAnalyzers(dispatcherLevel, functionLevel, mhApiAnalyzers);
    }

    /** Has this Processor reported this Function ready? Consulting an entry also renews its lifetime. */
    public boolean isProcessorReady(String functionCode, Long processorId) {
        readinessLock.readLock().lock();
        try {
            final GateData.FunctionReadiness readiness = functionReadiness.get(functionCode);
            if (readiness == null) {
                return false;
            }
            readiness.mills = System.currentTimeMillis();
            return readiness.contains(processorId);
        } finally {
            readinessLock.readLock().unlock();
        }
    }

    /** Creates an empty entry for a Function so its lifetime starts now. No Processor is marked ready. */
    public void seedFunctionReadiness(String functionCode) {
        readinessLock.writeLock().lock();
        try {
            functionReadiness.computeIfAbsent(functionCode, o -> new GateData.FunctionReadiness());
        } finally {
            readinessLock.writeLock().unlock();
        }
    }

    /** Drops everything reported about a Function, for when it stops being active. */
    public void forgetFunctionReadiness(String functionCode) {
        readinessLock.writeLock().lock();
        try {
            functionReadiness.remove(functionCode);
        } finally {
            readinessLock.writeLock().unlock();
        }
    }

    /** How many Functions have a readiness entry right now. For diagnostics and tests only. */
    public int functionReadinessCount() {
        readinessLock.readLock().lock();
        try {
            return functionReadiness.size();
        } finally {
            readinessLock.readLock().unlock();
        }
    }

    /**
     * Every block in force right now, newest deadline last.
     *
     * <p>Reads the in-memory copy, not the table: this answers an admin screen, and the memory is a
     * cache of committed truth anyway, so a database round trip would buy nothing but latency.
     * Expired entries are filtered rather than removed — a read must not mutate.
     */
    public List<GateData.GateRecord> liveRecords() {
        final long now = System.currentTimeMillis();
        return records.values().stream()
                .filter(r -> ExecutionGateUtils.isLive(r.blockedUntil(), now))
                .sorted(Comparator.comparingLong(GateData.GateRecord::blockedUntil))
                .toList();
    }

    /**
     * Drops what has expired, from memory and from the table.
     *
     * <p>Correctness does not depend on this running — every read already treats an expired record as
     * absent — so it is housekeeping, and a failure is logged rather than propagated. What it prevents
     * is unbounded growth of a table that is read in full at every startup.
     */
    public void sweepExpired() {
        final long now = System.currentTimeMillis();
        final int droppedFromMemory = ExecutionGateUtils.dropExpired(records, now);
        try {
            final int deleted = executionGateTxService.deleteExpired(now);
            if (droppedFromMemory > 0 || deleted > 0) {
                log.info("01.320.140 execution gate sweep: {} dropped from memory, {} rows deleted", droppedFromMemory, deleted);
            }
        }
        catch (Throwable th) {
            log.error("01.320.160 execution gate sweep failed, will retry on the next pass", th);
        }
    }

    /** How many durable records are held right now, expired ones included. For diagnostics only. */
    public int recordCount() {
        return records.size();
    }

    private static EnumsApi.@Nullable GateScope toScope(String scope) {
        try {
            return EnumsApi.GateScope.valueOf(scope);
        }
        catch (IllegalArgumentException e) {
            log.error("01.320.080 unknown execution gate scope in db: {}", scope);
            return null;
        }
    }
}
