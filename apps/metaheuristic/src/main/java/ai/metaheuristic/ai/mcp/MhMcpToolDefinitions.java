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

package ai.metaheuristic.ai.mcp;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.dispatcher.bundle.BundleService;
import ai.metaheuristic.ai.dispatcher.beans.SourceCodeImpl;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.beans.MetaStorage;
import ai.metaheuristic.ai.dispatcher.beans.MetaStorageSynthetic;
import ai.metaheuristic.ai.dispatcher.beans.TaskImpl;
import ai.metaheuristic.ai.dispatcher.beans.Variable;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.event.DispatcherEventQueryService;
import ai.metaheuristic.ai.dispatcher.event.DispatcherEventQueryUtils;
import ai.metaheuristic.ai.dispatcher.data.SourceCodeData;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCache;
import ai.metaheuristic.ai.dispatcher.context.UserContextService;
import ai.metaheuristic.ai.dispatcher.data.ExecutionGateViewData;
import ai.metaheuristic.ai.dispatcher.execution_gate.ExecutionGateService;
import ai.metaheuristic.ai.dispatcher.monitoring.GateMonitoring;
import ai.metaheuristic.ai.dispatcher.data.ProcessorData;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorTopLevelService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTopLevelService;
import ai.metaheuristic.ai.dispatcher.data.ScheduleData;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleEnums;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleService;
import ai.metaheuristic.ai.dispatcher.schedule.ScheduleTickService;
import ai.metaheuristic.ai.yaml.schedule.ScheduleParams;
import ai.metaheuristic.ai.dispatcher.meta_storage.MetaStorageData;
import ai.metaheuristic.ai.dispatcher.meta_storage.MetaStorageService;
import ai.metaheuristic.ai.dispatcher.meta_storage.MetaStorageSyntheticService;
import ai.metaheuristic.ai.dispatcher.meta_storage.MetaStorageCloneService;
import ai.metaheuristic.ai.dispatcher.meta_storage.MetaStorageCloneUtils;
import ai.metaheuristic.ai.dispatcher.repositories.MetaStorageRepository;
import ai.metaheuristic.ai.dispatcher.repositories.MetaStorageSyntheticRepository;
import ai.metaheuristic.ai.dispatcher.repositories.SourceCodeRepository;
import ai.metaheuristic.ai.dispatcher.repositories.ExecContextRepository;
import ai.metaheuristic.ai.dispatcher.repositories.MetaStorageRegistryRepository;
import ai.metaheuristic.ai.dispatcher.meta_storage.MetaStorageRegistryTxService;
import ai.metaheuristic.ai.dispatcher.beans.MetaStorageRegistry;
import ai.metaheuristic.api.data.meta_storage.MetaStorageRegistryParams;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeTxService;
import ai.metaheuristic.ai.dispatcher.repositories.TaskRepository;
import ai.metaheuristic.ai.dispatcher.processor.ProcessorTopLevelService;
import ai.metaheuristic.ai.dispatcher.task.TaskResetService;
import ai.metaheuristic.ai.dispatcher.task.TaskResetStepwiseService;
import ai.metaheuristic.ai.dispatcher.variable.VariableTxService;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.BundleData;
import ai.metaheuristic.api.data.OperationStatusRest;
import ai.metaheuristic.ai.yaml.processor_status.ProcessorStatusYaml;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.sourcing.GitInfo;
import ai.metaheuristic.commons.account.UserContext;
import ai.metaheuristic.api.data.source_code.SourceCodeApiData;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * MCP tool definitions for the Metaheuristic debug/tracing server.
 *
 * Tools are built explicitly via the low-level MCP Java SDK
 * (io.modelcontextprotocol.sdk:mcp 0.17.2), no Spring AI annotation magic.
 *
 * Activated only when both 'dispatcher' AND 'mcp' Spring profiles are active.
 *
 * 20 tools total — read-mostly access to MH internals plus a few control operations:
 *
 *   mh_get_variable_info               — metadata for an internal Variable by id
 *   mh_get_variable_content            — content of an internal Variable, truncated to N bytes
 *   mh_create_exec_context             — create an ExecContext from a SourceCode and produce its Tasks
 *   mh_exec_context_target_state       — move an ExecContext, and its related ones, to STARTED or STOPPED
 *   mh_get_task_info                   — Task info by id
 *   mh_reset_task                      — reset a Task (delegates to TaskResetService)
 *   mh_get_exec_context_info           — ExecContext info by id
 *   mh_get_exec_context_graph          — ExecContextGraph by id (raw params YAML, static Process DAG)
 *   mh_get_exec_context_task_state     — ExecContextTaskState by id (raw params YAML, dynamic Task DAG)
 *   mh_get_exec_context_variable_state — ExecContextVariableState by id (raw params YAML, dynamic Variable state)
 *   mh_list_source_codes               — list all SourceCodes with general info (id, uid, companyId, latch, valid)
 *   mh_list_processors                 — list Processors with liveness, blacklist reason and declared envs
 *   mh_execution_gate_status           — what work is being withheld from Processors, and why
 *   mh_vault_status                    — whether one company's Key Vault is UNLOCKED or LOCKED in this Dispatcher
 *   mh_get_source_code                 — full SourceCode by id, including params YAML (truncated to maxParamsBytes)
 *   mh_import_bundle_from_git          — import a bundle straight from a git repo url + path
 *   mh_get_meta_storage_record         — one meta storage record by row id, from MH_META_STORAGE or MH_META_STORAGE_SYNTHETIC
 *   mh_select_meta_storage_record      — the same record addressed by its natural key (companyId, type, recKey)
 *   mh_delete_meta_storage_record      — delete one record addressed by its natural key
 *   mh_list_meta_storage_rec_keys      — every recKey for one (companyId, type), bodies unread
 *   mh_upsert_meta_storage_record      — insert or update one record, addressed by its natural key
 *   mh_clone_meta_storage_table        — clone a whole meta table under a new name, inside its own store
 *   mh_copy_meta_storage_table_between_domains — copy a whole meta table into the other store
 *   mh_list_dispatcher_event_types     — every dispatcher event type recorded in a range of months, with counts
 *   mh_list_dispatcher_events          — dispatcher events of a range of months by type and contextId, paged by id
 *   mh_wait_exec_context               — long-poll an ExecContext until terminal, a Task in ERROR, or any change
 *   mh_list_schedules                  — schedules of the caller's company, the hold and the last tick of the clock
 *   mh_get_schedule                    — one schedule: its definition, the next times and the newest runs
 *   mh_upsert_schedule                 — create a schedule, or replace the one with this name
 *   mh_schedule_target_state           — enable or disable a schedule
 *   mh_run_schedule_now                — one run of a schedule at once
 *   mh_delete_schedule                 — delete a schedule and the records of its runs
 *   mh_hold_schedules                  — hold or release every schedule of the installation
 *
 * <p>Error code prefix: {@code 01.260.} (unique to this class).
 *
 * @author Serge
 * Date: 4/6/2026
 */
@Component
@Profile("dispatcher & mcp")
@Slf4j
@RequiredArgsConstructor(onConstructor_ = {@Autowired})
public class MhMcpToolDefinitions {

    public static final int DEFAULT_VARIABLE_CONTENT_LIMIT = 1024;
    public static final int MAX_VARIABLE_CONTENT_LIMIT = 65536;
    public static final int DEFAULT_SOURCE_CODE_PARAMS_LIMIT = 65536;
    public static final int MAX_SOURCE_CODE_PARAMS_LIMIT = 1048576;
    public static final int DEFAULT_DISPATCHER_EVENTS_LIMIT = 200;
    public static final int MAX_DISPATCHER_EVENTS_LIMIT = 2000;

    private final VariableTxService variableTxService;
    private final TaskRepository taskRepository;
    private final TaskResetService taskResetService;
    private final ExecContextCache execContextCache;
    private final ExecContextTopLevelService execContextTopLevelService;
    private final ai.metaheuristic.ai.dispatcher.exec_context_segment.ExecContextSegmentReadService segmentReadService;
    private final SourceCodeRepository sourceCodeRepository;
    private final BundleService bundleService;
    private final ExecContextCreatorTopLevelService execContextCreatorTopLevelService;
    private final ProcessorTopLevelService processorTopLevelService;
    private final UserContextService userContextService;
    private final ExecutionGateService executionGateService;
    private final GateMonitoring gateMonitoring;
    private final MetaStorageRepository metaStorageRepository;
    private final MetaStorageSyntheticRepository metaStorageSyntheticRepository;
    private final MetaStorageService metaStorageService;
    private final MetaStorageSyntheticService metaStorageSyntheticService;
    private final SourceCodeTxService sourceCodeTxService;
    private final ExecContextRepository execContextRepository;
    private final MetaStorageRegistryRepository metaStorageRegistryRepository;
    private final MetaStorageRegistryTxService metaStorageRegistryTxService;
    private final ai.metaheuristic.ai.dispatcher.vault.VaultService vaultService;
    private final DispatcherEventQueryService dispatcherEventQueryService;
    private final MetaStorageCloneService metaStorageCloneService;
    // 2026-12-12: mh_reset_task resets in steps; the last constructor argument
    private final TaskResetStepwiseService taskResetStepwiseService;
    private final ScheduleService scheduleService;
    private final ScheduleTickService scheduleTickService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    // ==================== DTOs ====================

    public record VariableInfoDto(
            Long id,
            String name,
            Long execContextId,
            String taskContextId,
            boolean inited,
            boolean nullified,
            @Nullable Long variableBlobId,
            @Nullable String filename,
            @Nullable String uploadTs,
            @Nullable String params
    ) {}

    public record VariableContentDto(
            Long id,
            String name,
            int returnedBytes,
            boolean truncated,
            @Nullable String content,
            @Nullable String error
    ) {}

    public record TaskInfoDto(
            Long id,
            Long execContextId,
            @Nullable Long coreId,
            int execState,
            String execStateName,
            int completed,
            int resultReceived,
            @Nullable Long assignedOn,
            @Nullable Long updatedOn,
            @Nullable Long completedOn,
            @Nullable String functionExecResultsExcerpt
    ) {}

    public record ExecContextInfoDto(
            Long id,
            @Nullable Long sourceCodeId,
            @Nullable Long companyId,
            @Nullable Long accountId,
            int state,
            String stateName,
            @Nullable Long createdOn,
            @Nullable Long completedOn,
            // 041 Phase 21: no graph / task-state / variable-state ids - those records are gone; the three state tools
            // take execContextId
            @Nullable Long rootExecContextId,
            boolean valid,
            @Nullable String errorMessages
    ) {}

    /** 041 Phase 12: the task graph derived from the ExecContext's segments, as DOT (vertex attributes {@code ctxid}, {@code tag}). */
    public record ExecContextGraphDto(
            Long execContextId,
            String dot
    ) {}

    /** 041 Phase 12: the exec state of every Task, by Task id, as stored in the ExecContext's segments. */
    public record ExecContextTaskStateDto(
            Long execContextId,
            Map<Long, String> states
    ) {}

    /** 041 Phase 12: every variable-state entry from the ExecContext's segments, input flags derived at read time. */
    public record ExecContextVariableStateDto(
            Long execContextId,
            List<ExecContextApiData.VariableState> states
    ) {}

    public record OperationResultDto(
            boolean ok,
            String message
    ) {}

    public record ImportBundleResultDto(
            boolean ok,
            String repo,
            String path,
            Long companyId,
            List<String> errorMessages,
            List<String> infoMessages
    ) {}

    public record ProcessorCoreDto(
            Long id,
            String code,
            boolean busy
    ) {}

    /**
     * Quota state, because {@code not_enough_quotas} is one of the gate's rejection reasons and nothing
     * else exposes what a Processor's limits actually are. Pairs with envCodes the same way: the gate
     * names the reason, this says which Processor can satisfy it.
     */
    public record ProcessorQuotasDto(
            int limit,
            int defaultValue,
            boolean disabled,
            List<String> tags
    ) {}

    public record ProcessorDto(
            Long id,
            @Nullable String description,
            @Nullable String ip,
            @Nullable String host,
            boolean active,
            boolean functionProblem,
            boolean blacklisted,
            @Nullable String blacklistReason,
            long blacklistedForMills,
            long lastSeen,
            int taskParamsVersion,
            @Nullable String os,
            @Nullable List<String> envCodes,
            @Nullable ProcessorQuotasDto quotas,
            @Nullable String currDir,
            @Nullable List<String> errors,
            List<ProcessorCoreDto> cores
    ) {}

    public record CreateExecContextResultDto(
            boolean ok,
            @Nullable Long execContextId,
            Long sourceCodeId,
            Long companyId,
            @Nullable String sourceCodeUid,
            @Nullable Integer state,
            @Nullable String stateName,
            List<String> errorMessages,
            List<String> infoMessages
    ) {}

    /**
     * The caller's own identity, taken from the authenticated principal.
     *
     * <p>❗ NOT a companyId argument. An earlier version let the caller name the company it was writing
     * into, which is wrong twice over: it is an authorization decision handed to the party being
     * authorized, and in practice callers passed {@code Consts.MANAGEMENT_COMPANY_ID}, so imported
     * SourceCodes landed in the management company and were invisible on the source-codes page of the
     * company that had asked for them. The company a caller may write to is a property OF the caller.
     *
     * <p>{@code MhMcpServerConfig} captures the Spring Security {@code Authentication} on the servlet
     * thread and stashes it in the transport context precisely so a handler can do this.
     */
    private UserContext userContextOf(McpSyncServerExchange exchange) {
        final Object authentication = exchange==null ? null : exchange.transportContext().get("authentication");
        if (!(authentication instanceof Authentication auth) || !auth.isAuthenticated()) {
            throw new IllegalStateException(
                    "01.260.380 this tool writes on behalf of a company and the request carries no authenticated "
                    + "principal to take one from");
        }
        return userContextService.getContext(auth);
    }

    public record SourceCodeDto(
            Long id,
            @Nullable Integer version,
            @Nullable Long companyId,
            @Nullable String uid,
            long createdOn,
            boolean valid,
            @Nullable String latch,
            int paramsBytes,
            boolean truncated,
            @Nullable String params
    ) {}

    /**
     * One meta storage row, from either table.
     *
     * <p>{@code synthetic} reports which table it was read from, so a result copied out of its call
     * still names its own source - the two tables carry identical columns and independent id
     * sequences, so the row alone cannot say where it came from.
     *
     * <p>❗ {@code body} is returned exactly as stored. MH never parsed it on the way in and does not
     * parse it here: its encoding belongs to whoever wrote the record.
     */
    public record MetaStorageRecordDto(
            boolean synthetic,
            Long id,
            @Nullable Integer version,
            @Nullable Long companyId,
            @Nullable String type,
            @Nullable String recKey,
            long gen,
            long updatedAt,
            @Nullable String body
    ) {}

    /**
     * The recKeys of one {@code (companyId, type)}, and nothing else.
     *
     * <p>❗ Carries no bodies by design. This is the selection step that feeds a batch splitter: the
     * caller decides which keys it wants and fetches those payloads afterwards, so shipping every
     * body here would defeat the point of the query.
     */
    public record MetaStorageRecKeysDto(
            boolean synthetic,
            Long companyId,
            String type,
            int count,
            List<String> recKeys
    ) {}

    /**
     * The outcome of one write, reported from the record as it now stands rather than from the request.
     *
     * <p>{@code created} says which of the two things happened - true when the natural key matched
     * nothing and a record was inserted, false when an existing one was overwritten. It is the only
     * place that information survives: MH keeps no history, so by the time this is read the previous
     * body is already gone, and a caller that asked for {@code UPSERT} has no other way to learn which
     * way it went.
     *
     * <p>{@code id}, {@code gen} and {@code updatedAt} are read back AFTER the write, so they are what
     * was stored rather than what was intended.
     *
     * <p>❗ {@code body} is deliberately not echoed - the caller supplied it and it can be large.
     * {@code bodyChars} is its length in chars, not bytes: nothing here encodes the body, so a byte
     * count would be a claim about a charset this tool never applied.
     */
    public record MetaStorageWriteResultDto(
            boolean ok,
            boolean synthetic,
            String mode,
            boolean created,
            Long id,
            Long companyId,
            String type,
            String recKey,
            long gen,
            long updatedAt,
            int bodyChars,
            String message
    ) {}

    /**
     * Transport-boundary guard - applied to EVERY tool spec in {@link #getAllToolSpecifications()}.
     *
     * <p>The MCP SDK builds the JSON-RPC error frame straight from a thrown exception's
     * {@code getMessage()} and asserts it non-null ({@code McpSchema$JSONRPCResponse$JSONRPCError}).
     * An exception whose message is null - any NPE, {@code IllegalStateException()},
     * {@code NotImplementedException()} - therefore aborts the whole response stream with
     * "message must not be null" and a 500, and the caller learns neither which tool failed
     * nor why: the real cause survives only as a {@code Suppressed:} frame in the server log.
     *
     * <p>Per MCP semantics a tool failure is a {@code CallToolResult} with {@code isError=true},
     * not a protocol error - the caller is meant to read it and correct itself. No handler may
     * throw to the transport. Decorates the spec record's handler; handler bodies are untouched.
     */
    static McpServerFeatures.SyncToolSpecification transportGuarded(McpServerFeatures.SyncToolSpecification spec) {
        final var delegate = spec.callHandler();
        final String toolName = spec.tool().name();
        return new McpServerFeatures.SyncToolSpecification(spec.tool(), (exchange, request) -> {
            try {
                return delegate.apply(exchange, request);
            }
            catch (Throwable th) {
                log.error("01.260.270 tool '{}' failed, returning it as an isError CallToolResult", toolName, th);
                final String msg = th.getMessage() == null ? th.toString() : th.getMessage();
                return CallToolResult.builder()
                        .addTextContent("01.260.280 ERROR in '" + toolName + "': " + msg)
                        .isError(true)
                        .build();
            }
        });
    }

    // ==================== Tool 13: import a bundle straight from a git repo ====================

    private static final Tool IMPORT_BUNDLE_FROM_GIT_TOOL = Tool.builder("mh_import_bundle_from_git",
                    objectSchema(
                            Map.of(
                                    "repo", Map.of("type", "string",
                                            "description", "Url of the git repository holding the bundle, e.g. https://github.com/sergmain/metaheuristic-assets.git"),
                                    "path", Map.of("type", "string",
                                            "description", "Path inside the repo to the directory containing mh-bundle.yaml. Required: one repo may hold several bundles at different paths.")),
                            List.of("repo", "path")))
            .title("Import a bundle from git")
            .description("Import a bundle - Functions, SourceCodes, api and auth - directly from a git repository, "
                    + "without packaging and uploading a zip first. The dispatcher clones the repo's DEFAULT branch "
                    + "shallowly, reads mh-bundle.yaml at the given path, and processes it through the same pipeline an "
                    + "uploaded zip goes through. No branch and no revision are accepted: delivery always takes the "
                    + "current state of the descriptors. This says nothing about a Function's sourcing - a Function whose "
                    + "artifacts sit beside its own mh-function.yaml is packaged as usual; only a Function declaring its "
                    + "own git block is git-sourced.")
            .build();

    private CallToolResult handleImportBundleFromGit(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final String repo = getRequiredString(arguments, "repo");
        final String path = getRequiredString(arguments, "path");
        final UserContext context = userContextOf(exchange);
        final Long companyId = context.getCompanyId();

        log.info("01.260.300 MCP importBundleFromGit(repo={}, path={}, companyId={})", repo, path, companyId);

        // branch and commit are left unset on purpose: delivery clones whatever remote HEAD points at,
        // which is the repo's default branch - master for some repos, main for others
        final GitInfo gitInfo = new GitInfo(repo, "", "", path);

        final BundleData.UploadingStatus status = bundleService.uploadFromGit(gitInfo, context);

        final List<String> errors = status.getErrorMessagesAsList();
        return toCallToolResult(new ImportBundleResultDto(
                errors.isEmpty(), repo, path, companyId, errors, status.getInfoMessagesAsList()));
    }

    // ==================== Build all tool specifications ====================

    public List<McpServerFeatures.SyncToolSpecification> getAllToolSpecifications() {
        return Stream.of(
                new McpServerFeatures.SyncToolSpecification(GET_VARIABLE_INFO_TOOL, this::handleGetVariableInfo),
                new McpServerFeatures.SyncToolSpecification(GET_VARIABLE_CONTENT_TOOL, this::handleGetVariableContent),
                new McpServerFeatures.SyncToolSpecification(LIST_PROCESSORS_TOOL, this::handleListProcessors),
                new McpServerFeatures.SyncToolSpecification(EXECUTION_GATE_STATUS_TOOL, this::handleExecutionGateStatus),
                new McpServerFeatures.SyncToolSpecification(VAULT_STATUS_TOOL, this::handleVaultStatus),
                new McpServerFeatures.SyncToolSpecification(CREATE_EXEC_CONTEXT_TOOL, this::handleCreateExecContext),
                new McpServerFeatures.SyncToolSpecification(CREATE_EXEC_CONTEXT_WITH_VARIABLES_TOOL, this::handleCreateExecContextWithVariables),
                new McpServerFeatures.SyncToolSpecification(ARCHIVE_SOURCE_CODE_TOOL, this::handleArchiveSourceCode),
                new McpServerFeatures.SyncToolSpecification(DROP_META_STORAGE_TABLE_TOOL, this::handleDropMetaStorageTable),
                new McpServerFeatures.SyncToolSpecification(LIST_META_STORAGE_TYPES_TOOL, this::handleListMetaStorageTypes),
                new McpServerFeatures.SyncToolSpecification(LIST_META_STORAGE_REGISTRY_TOOL, this::handleListMetaStorageRegistry),
                new McpServerFeatures.SyncToolSpecification(GET_META_STORAGE_REGISTRY_TOOL, this::handleGetMetaStorageRegistry),
                new McpServerFeatures.SyncToolSpecification(UPSERT_META_STORAGE_REGISTRY_TOOL, this::handleUpsertMetaStorageRegistry),
                new McpServerFeatures.SyncToolSpecification(CLONE_META_STORAGE_TABLE_TOOL, this::handleCloneMetaStorageTable),
                new McpServerFeatures.SyncToolSpecification(COPY_META_STORAGE_TABLE_BETWEEN_DOMAINS_TOOL, this::handleCopyMetaStorageTableBetweenDomains),
                new McpServerFeatures.SyncToolSpecification(EXEC_CONTEXT_TARGET_STATE_TOOL, this::handleExecContextTargetState),
                new McpServerFeatures.SyncToolSpecification(GET_TASK_INFO_TOOL, this::handleGetTaskInfo),
                new McpServerFeatures.SyncToolSpecification(RESET_TASK_TOOL, this::handleResetTask),
                new McpServerFeatures.SyncToolSpecification(GET_EXEC_CONTEXT_INFO_TOOL, this::handleGetExecContextInfo),
                new McpServerFeatures.SyncToolSpecification(WAIT_EXEC_CONTEXT_TOOL, this::handleWaitExecContext),
                new McpServerFeatures.SyncToolSpecification(GET_EXEC_CONTEXT_GRAPH_TOOL, this::handleGetExecContextGraph),
                new McpServerFeatures.SyncToolSpecification(GET_EXEC_CONTEXT_TASK_STATE_TOOL, this::handleGetExecContextTaskState),
                new McpServerFeatures.SyncToolSpecification(GET_EXEC_CONTEXT_VARIABLE_STATE_TOOL, this::handleGetExecContextVariableState),
                new McpServerFeatures.SyncToolSpecification(LIST_SOURCE_CODES_TOOL, this::handleListSourceCodes),
                new McpServerFeatures.SyncToolSpecification(GET_SOURCE_CODE_TOOL, this::handleGetSourceCode),
                new McpServerFeatures.SyncToolSpecification(IMPORT_BUNDLE_FROM_GIT_TOOL, this::handleImportBundleFromGit),
                new McpServerFeatures.SyncToolSpecification(GET_META_STORAGE_RECORD_TOOL, this::handleGetMetaStorageRecord),
                new McpServerFeatures.SyncToolSpecification(SELECT_META_STORAGE_RECORD_TOOL, this::handleSelectMetaStorageRecord),
                new McpServerFeatures.SyncToolSpecification(DELETE_META_STORAGE_RECORD_TOOL, this::handleDeleteMetaStorageRecord),
                new McpServerFeatures.SyncToolSpecification(LIST_META_STORAGE_REC_KEYS_TOOL, this::handleListMetaStorageRecKeys),
                new McpServerFeatures.SyncToolSpecification(UPSERT_META_STORAGE_RECORD_TOOL, this::handleUpsertMetaStorageRecord),
                new McpServerFeatures.SyncToolSpecification(LIST_DISPATCHER_EVENT_TYPES_TOOL, this::handleListDispatcherEventTypes),
                new McpServerFeatures.SyncToolSpecification(LIST_DISPATCHER_EVENTS_TOOL, this::handleListDispatcherEvents),
                new McpServerFeatures.SyncToolSpecification(LIST_SCHEDULES_TOOL, this::handleListSchedules),
                new McpServerFeatures.SyncToolSpecification(GET_SCHEDULE_TOOL, this::handleGetSchedule),
                new McpServerFeatures.SyncToolSpecification(UPSERT_SCHEDULE_TOOL, this::handleUpsertSchedule),
                new McpServerFeatures.SyncToolSpecification(SCHEDULE_TARGET_STATE_TOOL, this::handleScheduleTargetState),
                new McpServerFeatures.SyncToolSpecification(RUN_SCHEDULE_NOW_TOOL, this::handleRunScheduleNow),
                new McpServerFeatures.SyncToolSpecification(DELETE_SCHEDULE_TOOL, this::handleDeleteSchedule),
                new McpServerFeatures.SyncToolSpecification(HOLD_SCHEDULES_TOOL, this::handleHoldSchedules)
        ).map(MhMcpToolDefinitions::transportGuarded).toList();
    }

    // ==================== Tool 1: get variable info ====================

    private static final Tool GET_VARIABLE_INFO_TOOL = Tool.builder("mh_get_variable_info",
                    objectSchema(
                            Map.of("variableId", Map.of("type", "integer", "description", "Numeric id of the Variable")),
                            List.of("variableId")))
            .title("Get Variable Info")
            .description("Get metadata about an internal Variable by its numeric id. Returns name, "
                    + "execContextId, taskContextId, inited/nullified flags, blobId, filename, and params. "
                    + "Does NOT return the variable content — use mh_get_variable_content for that.")
            .build();

    private CallToolResult handleGetVariableInfo(McpSyncServerExchange exchange, CallToolRequest request) {
        Long variableId = getRequiredLong(request.arguments(), "variableId");
        log.info("260.020 MCP getVariableInfo({})", variableId);
        Variable v = variableTxService.getVariable(variableId);
        if (v == null) {
            return errorResult("Variable #" + variableId + " not found");
        }
        return toCallToolResult(new VariableInfoDto(
                v.id, v.name, v.execContextId, v.taskContextId,
                v.inited, v.nullified, v.variableBlobId, v.filename,
                v.uploadTs == null ? null : v.uploadTs.toString(),
                v.getParams()
        ));
    }

    // ==================== Tool 2: get variable content (with size limit) ====================

    private static final Tool GET_VARIABLE_CONTENT_TOOL = Tool.builder("mh_get_variable_content",
                    objectSchema(
                            Map.of("variableId", Map.of("type", "integer", "description", "Numeric id of the Variable"),
                                    "maxBytes", Map.of("type", "integer", "description",
                                            "Maximum number of bytes to return (default 1024, max 65536)")),
                            List.of("variableId")))
            .title("Get Variable Content")
            .description("Get the textual content of an internal Variable by its numeric id, "
                    + "truncated to maxBytes (default 1024, max 65536). Returns the content as a UTF-8 "
                    + "string and a 'truncated' flag indicating whether the original was longer.")
            .build();

    private CallToolResult handleGetVariableContent(McpSyncServerExchange exchange, CallToolRequest request) {
        Map<String, Object> arguments = request.arguments();
        Long variableId = getRequiredLong(arguments, "variableId");
        Integer maxBytesArg = getOptionalInt(arguments, "maxBytes");
        int limit = maxBytesArg == null
                ? DEFAULT_VARIABLE_CONTENT_LIMIT
                : Math.min(Math.max(maxBytesArg, 1), MAX_VARIABLE_CONTENT_LIMIT);
        log.info("260.040 MCP getVariableContent({}, limit={})", variableId, limit);

        Variable v = variableTxService.getVariable(variableId);
        if (v == null) {
            return errorResult("Variable #" + variableId + " not found");
        }
        if (!v.inited || v.nullified) {
            return toCallToolResult(new VariableContentDto(v.id, v.name, 0, false, null,
                    "Variable is not inited or is nullified (inited=" + v.inited + ", nullified=" + v.nullified + ")"));
        }
        try {
            String full = variableTxService.getVariableDataAsString(variableId);
            if (full == null) {
                return toCallToolResult(new VariableContentDto(v.id, v.name, 0, false, null, "Variable content is null"));
            }
            boolean truncated = full.length() > limit;
            String returned = truncated ? full.substring(0, limit) : full;
            return toCallToolResult(new VariableContentDto(v.id, v.name, returned.length(), truncated, returned, null));
        }
        catch (Throwable th) {
            log.error("260.060 Error reading variable #" + variableId + " content", th);
            return toCallToolResult(new VariableContentDto(v.id, v.name, 0, false, null,
                    "Error reading content: " + th.getMessage()));
        }
    }

    // ==================== Tool 16: execution gate status ====================

    private static final Tool EXECUTION_GATE_STATUS_TOOL = Tool.builder("mh_execution_gate_status",
                    objectSchema(Map.of(), List.of()))
            .title("Execution Gate Status")
            .description("What the Dispatcher is currently withholding from Processors and why - the same view as the "
                    + "execution-gate page in the UI. Two halves: active blocks (a quarantined Function code, API key "
                    + "or Processor, with the reason and how long is left), and the rejection reasons seen recently, "
                    + "each with exemplar Tasks. ❗ This is the tool that explains a Task sitting in NONE and never "
                    + "being assigned: 'interpreter_is_undefined' names an env no Processor declares - check "
                    + "mh_list_processors envCodes against the Function's env; 'functions_not_ready' means no "
                    + "Processor has reported holding the Function at the revision the Task is pinned to. "
                    + "bucketsPresent matters more than count: a reason firing across the whole window has stopped "
                    + "being transient whatever its volume.")
            .build();

    private CallToolResult handleExecutionGateStatus(McpSyncServerExchange exchange, CallToolRequest request) {
        log.info("01.260.400 MCP executionGateStatus()");
        final long now = System.currentTimeMillis();
        final ExecutionGateViewData.GateStatus status = new ExecutionGateViewData.GateStatus(
                executionGateService.liveRecords().stream()
                        .map(r -> new ExecutionGateViewData.GateRecordView(
                                r.scope(), r.refKey(), r.reasonCode(), r.blockedUntil(), r.blockedUntil() - now))
                        .toList(),
                gateMonitoring.actionableView(now).stream()
                        .map(level -> new ExecutionGateViewData.ReasonLevelView(
                                level.reason().name(),
                                level.rejectionClass().name(),
                                level.count(),
                                level.bucketsPresent(),
                                level.exemplars().stream()
                                        .map(e -> new ExecutionGateViewData.ExemplarView(
                                                e.atMills(), e.taskId(), e.functionCode(), e.processorId(), e.offendingValue()))
                                        .toList()))
                        .toList());
        return toCallToolResult(status);
    }

    // ==================== Tool 31: vault status ====================

    private static final Tool VAULT_STATUS_TOOL = Tool.builder("mh_vault_status",
                    objectSchema(
                            Map.of("companyId", Map.of("type", "integer", "description",
                                    "Unique id of the company (MH_COMPANY.UNIQUE_ID) whose Key Vault is checked")),
                            List.of("companyId")))
            .title("Check status of Key Vault")
            .description("Whether one company's Key Vault is UNLOCKED or LOCKED in this Dispatcher. The master "
                    + "passphrase is never persisted, so a Dispatcher restart locks every vault. While a company's "
                    + "vault is LOCKED no key of that company can be sealed for a Processor, so a Task whose Function "
                    + "declares api.keyCode cannot receive its key. A company that has no vault at all is LOCKED. "
                    + "Check this before running a Function that declares api.keyCode.")
            .build();

    private CallToolResult handleVaultStatus(McpSyncServerExchange exchange, CallToolRequest request) {
        Long companyId = getRequiredLong(request.arguments(), "companyId");
        log.info("01.260.660 MCP vaultStatus({})", companyId);
        // isOpened() is true only while the company's vault is unlocked in this Dispatcher's memory; a company that
        // has no vault can never be unlocked, so it answers LOCKED as well
        return toCallToolResult(new VaultStatusDto(companyId, vaultService.isOpened(companyId) ? "UNLOCKED" : "LOCKED"));
    }

    public record VaultStatusDto(long companyId, String status) {}

    // ==================== Tool 15: list processors ====================

    private static final Tool LIST_PROCESSORS_TOOL = Tool.builder("mh_list_processors",
                    objectSchema(Map.of(), List.of()))
            .title("List Processors")
            .description("List the Processors known to this Dispatcher, newest heartbeat first - the same view as the "
                    + "Processors page in the UI. Answers why a Task sits unassigned: whether any Processor is "
                    + "connected at all, when it was last seen, whether it is blacklisted and why, which envs it "
                    + "declares (an external Function whose 'env' is not among them can never be run there), and "
                    + "which of its cores are already busy. Carries every column of that page, with the raw status "
                    + "yaml replaced by the fields worth acting on - os, envCodes, taskParamsVersion, errors.")
            .build();

    private CallToolResult handleListProcessors(McpSyncServerExchange exchange, CallToolRequest request) {
        log.info("01.260.360 MCP listProcessors()");
        final ProcessorData.ProcessorsResult result = processorTopLevelService.getProcessors(Consts.PAGE_REQUEST_100_REC);
        final List<ProcessorDto> dtos = new ArrayList<>();
        for (ProcessorData.ProcessorStatus ps : result.items) {
            final ProcessorStatusYaml status = ps.processor.getProcessorStatusYaml();
            // envs is the field a caller actually needs here: a Function declaring env 'python' is only
            // runnable on a Processor whose env.yaml defines that code. The exec line itself is deliberately
            // NOT returned - it is a local command line, and the question this answers is which codes exist.
            final List<String> envCodes = status.env == null ? null : status.env.envs.keySet().stream().sorted().toList();
            final ProcessorQuotasDto quotas = status.env==null ? null : new ProcessorQuotasDto(
                    status.env.quotas.limit, status.env.quotas.defaultValue, status.env.quotas.disabled,
                    status.env.quotas.values.stream()
                            .map(q -> q.tag + "=" + q.amount + (q.disabled ? " (disabled)" : ""))
                            .toList());
            final List<ProcessorCoreDto> cores = ps.cores.stream()
                    .map(c -> new ProcessorCoreDto(c.id(), c.code(), c.busy()))
                    .toList();
            dtos.add(new ProcessorDto(
                    ps.processor.id, ps.processor.description, ps.ip, ps.host, ps.active, ps.functionProblem,
                    ps.blacklisted, ps.blacklistReason, ps.blacklistedForMills,
                    ps.lastSeen, status.taskParamsVersion,
                    status.os == null ? null : status.os.name(),
                    envCodes, quotas, status.currDir, status.errors, cores));
        }
        return toCallToolResult(dtos);
    }

    // ==================== Tool 14: create execContext ====================

    private static final Tool CREATE_EXEC_CONTEXT_TOOL = Tool.builder("mh_create_exec_context",
                    objectSchema(
                            Map.of(
                                    "sourceCodeId", Map.of("type", "integer",
                                            "description", "Numeric id of the SourceCode to instantiate. Use mh_list_source_codes to discover it."),
                                    "companyId", Map.of("type", "integer",
                                            "description", "Unique id of the company owning the SourceCode"),
                                    "accountId", Map.of("type", "integer",
                                            "description", "Optional account id recorded as the creator. Defaults to 0.")),
                            List.of("sourceCodeId", "companyId")))
            .title("Create ExecContext")
            .description("Create an ExecContext from a SourceCode and produce its Tasks - the same operation as the "
                    + "'create ExecContext' button in the UI (POST /exec-context-add-commit). The returned stateName "
                    + "reports the state it landed in; createExecContextAndStart already leaves it STARTED, so "
                    + "mh_exec_context_target_state is only needed for one that isn't. "
                    + "Fails when the SourceCode declares source-level input variables, because those must be "
                    + "initialized before Tasks can be produced.")
            .build();

    private CallToolResult handleCreateExecContext(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long sourceCodeId = getRequiredLong(arguments, "sourceCodeId");
        final UserContext userContext = userContextOf(exchange);
        final Long companyId = userContext.getCompanyId();

        log.info("01.260.320 MCP createExecContext(sourceCodeId={}, companyId={})", sourceCodeId, companyId);

        final ExecContextApiData.UserExecContext context =
                new ExecContextApiData.UserExecContext(userContext.getAccountId(), companyId);

        final ExecContextCreatorService.ExecContextCreationResult result =
                execContextCreatorTopLevelService.createExecContextAndStart(sourceCodeId, context, true, null,
                        new ExecContextData.ExecContextCreationInfo("by mh_create_exec_context"));

        final List<String> errors = result.getErrorMessagesAsList();
        final ExecContextImpl ec = result.execContext;
        if (ec == null) {
            return toCallToolResult(new CreateExecContextResultDto(false, null, sourceCodeId, companyId,
                    result.sourceCode == null ? null : result.sourceCode.uid, null, null,
                    errors.isEmpty() ? List.of("01.260.340 ExecContext wasn't created and no error was reported") : errors,
                    result.getInfoMessagesAsList()));
        }
        return toCallToolResult(new CreateExecContextResultDto(errors.isEmpty(), ec.id, sourceCodeId, companyId,
                result.sourceCode == null ? null : result.sourceCode.uid,
                ec.state, EnumsApi.ExecContextState.toState(ec.state).name(),
                errors, result.getInfoMessagesAsList()));
    }

    // ==================== Tool 24: create execContext with initialized input variables ====================

    private static final Tool CREATE_EXEC_CONTEXT_WITH_VARIABLES_TOOL = Tool.builder("mh_create_exec_context_with_variables",
                    objectSchema(
                            Map.of(
                                    "sourceCodeId", Map.of("type", "integer",
                                            "description", "Numeric id of the SourceCode to instantiate. Use mh_list_source_codes to discover it."),
                                    "companyId", Map.of("type", "integer",
                                            "description", "Unique id of the company owning the SourceCode"),
                                    "variables", Map.of("type", "object",
                                            "additionalProperties", Map.of("type", List.of("string", "null")),
                                            "description", "Values for the SourceCode's source-level input variables, as name -> value. "
                                                    + "Every declared input must appear and no undeclared name may: both are errors, because a "
                                                    + "mistyped name would otherwise leave the real input uninitialized and surface much later. "
                                                    + "A JSON null value initializes that variable NULLIFIED (no content) - that is how to pass "
                                                    + "'no value' - but only for a variable the SourceCode declares nullable ('?'); a null for "
                                                    + "any other is an error (01.562.124), and omitting the name is still an error."),
                                    "accountId", Map.of("type", "integer",
                                            "description", "Optional account id recorded as the creator. Defaults to 0.")),
                            List.of("sourceCodeId", "companyId", "variables")))
            .title("Create ExecContext with variables")
            .description("Create an ExecContext from a SourceCode that declares source-level input variables, "
                    + "initialize those variables, and produce its Tasks - the three steps in the one order they work in. "
                    + "Use this for any REUSABLE workflow: one that takes its subject at run time rather than having it "
                    + "written into the .mhsc, which is every well-formed deterministic workflow. mh_create_exec_context "
                    + "refuses such a SourceCode (562.120) because it has no way to supply the values. "
                    + "Values are stored as text in the top-level context, exactly as an uploaded input variable would be; "
                    + "a null value creates a nullable ('?') variable nullified instead.")
            .build();

    private CallToolResult handleCreateExecContextWithVariables(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long sourceCodeId = getRequiredLong(arguments, "sourceCodeId");
        final UserContext userContext = userContextOf(exchange);
        final Long companyId = userContext.getCompanyId();

        final Object raw = arguments.get("variables");
        if (!(raw instanceof Map<?, ?> rawMap) || rawMap.isEmpty()) {
            return errorResult("01.260.360 Parameter 'variables' must be a non-empty object of name -> value");
        }
        final Map<String, ExecContextData.VariableValue> inputVariables = new HashMap<>();
        for (Map.Entry<?, ?> e : rawMap.entrySet()) {
            // a JSON null is an explicit "no value": the variable is created nullified, not refused
            inputVariables.put(String.valueOf(e.getKey()),
                    new ExecContextData.VariableValue(e.getValue()==null ? null : String.valueOf(e.getValue())));
        }

        log.info("01.260.364 MCP createExecContextWithVariables(sourceCodeId={}, companyId={}, variables={})",
                sourceCodeId, companyId, inputVariables.keySet());

        final ExecContextApiData.UserExecContext context =
                new ExecContextApiData.UserExecContext(userContext.getAccountId(), companyId);

        final ExecContextCreatorService.ExecContextCreationResult result =
                execContextCreatorTopLevelService.createExecContextAndStart(sourceCodeId, context, true, null,
                        new ExecContextData.ExecContextCreationInfo("by mh_create_exec_context_with_variables"), inputVariables);

        final List<String> errors = result.getErrorMessagesAsList();
        final ExecContextImpl ec = result.execContext;
        if (ec == null) {
            return toCallToolResult(new CreateExecContextResultDto(false, null, sourceCodeId, companyId,
                    result.sourceCode == null ? null : result.sourceCode.uid, null, null,
                    errors.isEmpty() ? List.of("01.260.366 ExecContext wasn't created and no error was reported") : errors,
                    result.getInfoMessagesAsList()));
        }
        return toCallToolResult(new CreateExecContextResultDto(errors.isEmpty(), ec.id, sourceCodeId, companyId,
                result.sourceCode == null ? null : result.sourceCode.uid,
                ec.state, EnumsApi.ExecContextState.toState(ec.state).name(),
                errors, result.getInfoMessagesAsList()));
    }
    // ==================== Tool 25: archive a SourceCode ====================

    private static final Tool ARCHIVE_SOURCE_CODE_TOOL = Tool.builder("mh_archive_source_code",
                    objectSchema(
                            Map.of(
                                    "sourceCodeId", Map.of("type", "integer",
                                            "description", "Numeric id of the SourceCode version to retire"),
                                    "companyId", Map.of("type", "integer",
                                            "description", "Unique id of the company owning the SourceCode")),
                            List.of("sourceCodeId", "companyId")))
            .title("Archive a SourceCode")
            .description("Retire one SourceCode version: mark it archived, then stop every ExecContext still running "
                    + "against it. A SourceCode is immutable, so editing a .mhsc means registering a NEW uid - this is "
                    + "what closes the OLD one, and without it both versions stay launchable and nothing says which is "
                    + "current. The order is deliberate: archive first so nothing new starts against it, then stop what "
                    + "is already running, because the reverse leaves a window in which a run can be admitted between "
                    + "the two steps. Stopping cascades to related ExecContexts; already-terminal ones are left alone. "
                    + "Refused while the dispatcher's asset mode is 'replicated'. Reports every ExecContext it stopped.")
            .build();

    public record ArchiveSourceCodeResultDto(
            boolean ok, Long sourceCodeId, boolean archived, List<Long> stoppedExecContextIds,
            List<String> errorMessages) {}

    private CallToolResult handleArchiveSourceCode(McpSyncServerExchange exchange, CallToolRequest request) {
        final Long sourceCodeId = getRequiredLong(request.arguments(), "sourceCodeId");
        final UserContext userContext = userContextOf(exchange);
        log.info("01.260.380 MCP archiveSourceCode({})", sourceCodeId);

        // Archive BEFORE stopping. The other order leaves a window in which the SourceCode is still
        // live while its ExecContexts are being stopped one at a time, and a run admitted inside that
        // window would survive the very operation meant to end it.
        final OperationStatusRest archiveStatus = sourceCodeTxService.archiveSourceCodeById(sourceCodeId, userContext);
        if (archiveStatus.status!=EnumsApi.OperationStatus.OK) {
            return toCallToolResult(new ArchiveSourceCodeResultDto(
                    false, sourceCodeId, false, List.of(), archiveStatus.getErrorMessagesAsList()));
        }

        final List<Long> stopped = new ArrayList<>();
        final List<String> errors = new ArrayList<>();
        for (ExecContextImpl ec : execContextRepository.findBySourceCodeId(sourceCodeId)) {
            if (EnumsApi.ExecContextState.isFinishedState(ec.state)) {
                continue;
            }
            final OperationStatusRest stopStatus =
                    execContextTopLevelService.changeExecContextState("STOPPED", ec.id, userContext);
            if (stopStatus.status==EnumsApi.OperationStatus.OK) {
                stopped.add(ec.id);
            }
            else {
                errors.addAll(stopStatus.getErrorMessagesAsList());
            }
        }
        return toCallToolResult(new ArchiveSourceCodeResultDto(
                errors.isEmpty(), sourceCodeId, true, stopped, errors));
    }
    // ==================== Tool 26: drop a whole meta storage type ====================

    /**
     * The production flag as the BUSINESS EDGE states it, converted to the synthetic flag the store
     * speaks internally.
     *
     * <p>The edge and the internals name this differently on purpose. A caller reasons about intent -
     * "is this the real thing?" - and answers it once, explicitly. The store reasons about which
     * physical table a row lands in. This method is the single place one becomes the other, so nothing
     * downstream has to remember which way round it is.
     *
     * <p>Absent means development. Production is never the default of an omission: a row written to
     * MH_META_STORAGE cannot be un-written by re-running, while a row in the synthetic table costs one
     * re-run, so the expensive mistake is the one that has to be asked for.
     */
    private static boolean syntheticFromProduction(Map<String, Object> arguments) {
        final Object raw = arguments.get("production");
        if (raw==null) {
            return true;
        }
        if (raw instanceof Boolean b) {
            return !b;
        }
        return !"true".equals(String.valueOf(raw).strip());
    }

    private static final Tool DROP_META_STORAGE_TABLE_TOOL = Tool.builder("mh_drop_meta_storage_table",
                    objectSchema(
                            Map.of(
                                    "companyId", Map.of("type", "integer",
                                            "description", "Owning company id - the COMPANY_ID column"),
                                    "type", Map.of("type", "string",
                                            "description", "Entity kind - the TYPE column. EVERY record under it is removed."),
                                    "production", Map.of("type", "boolean",
                                            "description", "Optional. true drops from the PRODUCTION table MH_META_STORAGE; absent or false drops from MH_META_STORAGE_SYNTHETIC.")),
                            List.of("companyId", "type")))
            .title("Drop a meta storage type")
            .description("Remove EVERY record stored under one (companyId, type). This DESTROYS data and there is no "
                    + "undo - MH keeps no history of a meta storage row. It exists because a type is how a run "
                    + "addresses its own queue, so retiring a run means retiring a type, and deleting one natural key "
                    + "at a time stops being a serious option once a type holds hundreds of records. A type holding "
                    + "nothing is reported as deleted=0 rather than as an error, so a repeated drop is safe.")
            .build();

    public record DropMetaStorageTableDto(
            boolean ok, boolean production, Long companyId, String type, int deleted, String message) {}

    private CallToolResult handleDropMetaStorageTable(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long companyId = getRequiredLong(arguments, "companyId");
        final String type = getRequiredString(arguments, "type");
        final boolean synthetic = syntheticFromProduction(arguments);
        log.info("01.260.540 MCP dropMetaStorageTable(companyId={}, type={}, synthetic={})", companyId, type, synthetic);

        final List<String> recKeys = synthetic
                ? metaStorageSyntheticService.listKeys(companyId, type)
                : metaStorageService.listKeys(companyId, type);

        int deleted = 0;
        for (String recKey : recKeys) {
            deleted += synthetic
                    ? metaStorageSyntheticService.deleteByNaturalKey(companyId, type, recKey)
                    : metaStorageService.deleteByNaturalKey(companyId, type, recKey);
        }
        // The descriptor's lifetime is the table's lifetime. A descriptor left behind for a type that
        // no longer exists is worse than none, because it is the one artifact a reader has decided to
        // trust - so the drop takes it in the same act rather than leaving it to be noticed later.
        // Scoped to this company: another company may hold a table of the same name, and its
        // descriptor is not ours to remove.
        final boolean hadDescriptor = metaStorageRegistryTxService
                .deleteByCompanyIdAndMetaTableAndProd(companyId, type, !synthetic);

        return toCallToolResult(new DropMetaStorageTableDto(true, !synthetic, companyId, type, deleted,
                "Removed " + deleted + " record(s) of type '" + type + "' from " + tableName(synthetic)
                        + (hadDescriptor ? ", and its registry descriptor" : ", which had no registry descriptor")));
    }

    // ==================== Tool 27: list the types a meta storage table holds ====================

    private static final Tool LIST_META_STORAGE_TYPES_TOOL = Tool.builder("mh_list_meta_storage_types",
                    objectSchema(
                            Map.of(
                                    "companyId", Map.of("type", "integer",
                                            "description", "Owning company id - the COMPANY_ID column"),
                                    "production", Map.of("type", "boolean",
                                            "description", "Optional. true reads the PRODUCTION table MH_META_STORAGE; absent or false reads MH_META_STORAGE_SYNTHETIC.")),
                            List.of("companyId")))
            .title("List meta storage types")
            .description("Every distinct TYPE a company holds records under, in one table - the enumeration step "
                    + "nothing else provides. A type exists only by virtue of something having been written under it, "
                    + "so there is no registry to consult: without this, a caller can only ask about types whose names "
                    + "it already knew. Use it before mh_list_meta_storage_rec_keys, which needs a type, or before "
                    + "mh_drop_meta_storage_table, to see what is actually there.")
            .build();

    public record MetaStorageTypesDto(boolean production, Long companyId, int count, List<String> types) {}

    private CallToolResult handleListMetaStorageTypes(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long companyId = getRequiredLong(arguments, "companyId");
        final boolean synthetic = syntheticFromProduction(arguments);
        log.info("01.260.560 MCP listMetaStorageTypes(companyId={}, synthetic={})", companyId, synthetic);

        final List<String> types = synthetic
                ? metaStorageSyntheticService.listTypes(companyId)
                : metaStorageService.listTypes(companyId);

        return toCallToolResult(new MetaStorageTypesDto(!synthetic, companyId, types.size(), types));
    }
    // ==================== Tool 28: read the meta table registry ====================

    public record MetaStorageRegistryEntryDto(
            Long id, Long companyId, String metaTable, boolean production, long createdOn,
            String desc, String producer, String recKeyFormat, String bodyFormat,
            Long execContextId, String function, String consumer) {}

    private static MetaStorageRegistryEntryDto toDto(MetaStorageRegistry r) {
        final MetaStorageRegistryParams p = r.getMetaStorageRegistryParams();
        return new MetaStorageRegistryEntryDto(r.id, r.companyId, r.metaTable, r.prod, r.createdOn,
                p.desc, p.producer, p.recKeyFormat, p.bodyFormat, p.execContextId, p.function, p.consumer);
    }

    private static final Tool LIST_META_STORAGE_REGISTRY_TOOL = Tool.builder("mh_list_meta_storage_registry",
                    objectSchema(
                            Map.of(
                                    "companyId", Map.of("type", "integer",
                                            "description", "Owning company id - the COMPANY_ID column"),
                                    "production", Map.of("type", "boolean",
                                            "description", "Optional filter. true lists descriptors of tables in MH_META_STORAGE, false those in MH_META_STORAGE_SYNTHETIC. OMIT IT to list both, which is what tells you a type name exists in each store.")),
                            List.of("companyId")))
            .title("List meta table descriptors")
            .description("What every registered meta storage table is FOR: one descriptor per table, carrying the "
                    + "description, the SourceCode that wrote it, the recKey and body formats, and the ExecContext "
                    + "behind it. A meta storage type is an opaque string that exists only because something was "
                    + "written under it, so a bare type listing answers with names and nothing else - this is where "
                    + "the meaning lives. Unlike the other meta-storage tools, 'production' here is a FILTER and may "
                    + "be omitted: the same type name can be registered in both stores, and those are two tables.")
            .build();

    private CallToolResult handleListMetaStorageRegistry(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long companyId = getRequiredLong(arguments, "companyId");
        final Object raw = arguments.get("production");
        log.info("01.260.580 MCP listMetaStorageRegistry(companyId={}, production={})", companyId, raw);

        final List<MetaStorageRegistry> rows = raw==null
                ? metaStorageRegistryRepository.findAllByCompanyId(companyId)
                : metaStorageRegistryRepository.findAllByCompanyIdAndProd(companyId,
                        Boolean.TRUE.equals(raw) || "true".equals(String.valueOf(raw).strip()));

        return toCallToolResult(rows.stream().map(MhMcpToolDefinitions::toDto).toList());
    }

    // ==================== Tool 29: read one meta table descriptor ====================

    private static final Tool GET_META_STORAGE_REGISTRY_TOOL = Tool.builder("mh_get_meta_storage_registry",
                    objectSchema(
                            Map.of(
                                    "companyId", Map.of("type", "integer",
                                            "description", "Owning company id - the COMPANY_ID column. Part of the key: the same type name under two companies is two tables and gets two descriptors."),
                                    "metaTable", Map.of("type", "string",
                                            "description", "The described table's name - a TYPE value in whichever store 'production' selects"),
                                    "production", Map.of("type", "boolean",
                                            "description", "Optional. true describes a table in MH_META_STORAGE; absent or false one in MH_META_STORAGE_SYNTHETIC.")),
                            List.of("companyId", "metaTable")))
            .title("Get one meta table descriptor")
            .description("The descriptor for ONE meta storage table, addressed by (COMPANY_ID, META_TABLE, PROD) - the "
                    + "triple the unique index declares and the only one a caller actually knows. Answers what the table holds, "
                    + "how to read a record and who wrote it, before anything is read out of the table itself. "
                    + "A table with no descriptor returns ok=false rather than an error: a descriptor is a convention "
                    + "the writer follows, not something the database enforces, so its absence is a fact about that "
                    + "table rather than a failure of this call.")
            .build();

    public record MetaStorageRegistryEntryResultDto(
            boolean ok, Long companyId, String metaTable, boolean production, MetaStorageRegistryEntryDto entry, String message) {}

    private CallToolResult handleGetMetaStorageRegistry(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long companyId = getRequiredLong(arguments, "companyId");
        final String metaTable = getRequiredString(arguments, "metaTable");
        final boolean prod = !syntheticFromProduction(arguments);
        log.info("01.260.600 MCP getMetaStorageRegistry(companyId={}, metaTable={}, prod={})", companyId, metaTable, prod);

        final MetaStorageRegistry r = metaStorageRegistryRepository
                .findByCompanyIdAndMetaTableAndProd(companyId, metaTable, prod);
        if (r==null) {
            return toCallToolResult(new MetaStorageRegistryEntryResultDto(false, companyId, metaTable, prod, null,
                    "01.260.620 No descriptor registered by company " + companyId + " for '" + metaTable
                            + "' in " + tableName(!prod)));
        }
        return toCallToolResult(new MetaStorageRegistryEntryResultDto(true, companyId, metaTable, prod, toDto(r), null));
    }
    // ==================== Tool 30: register what a meta storage table is for ====================

    private static final Tool UPSERT_META_STORAGE_REGISTRY_TOOL = Tool.builder("mh_upsert_meta_storage_registry",
                    objectSchema(
                            Map.of(
                                    "companyId", Map.of("type", "integer",
                                            "description", "Owning company id - the COMPANY_ID column. Part of the key: the same type name under two companies is two tables and gets two descriptors."),
                                    "metaTable", Map.of("type", "string",
                                            "description", "The described table's name - a TYPE value in whichever store 'production' selects"),
                                    "production", Map.of("type", "boolean",
                                            "description", "Optional. true describes a table in MH_META_STORAGE; absent or false one in MH_META_STORAGE_SYNTHETIC. Part of the key: the same type name in the two stores is two tables and gets two descriptors."),
                                    "desc", Map.of("type", "string",
                                            "description", "One sentence, for a human who was not there when the run happened"),
                                    "producer", Map.of("type", "string",
                                            "description", "The SourceCode uid that wrote the table, so the graph behind it can be read back"),
                                    "recKeyFormat", Map.of("type", "string",
                                            "description", "How the recKeys are shaped, e.g. 'batch-NNNN, 1-based, zero-padded to the batch count'"),
                                    "bodyFormat", Map.of("type", "string",
                                            "description", "How one record's body is encoded. MH never parsed a body, so nothing else can answer this."),
                                    "execContextId", Map.of("type", "integer",
                                            "description", "Optional. The ExecContext that produced the table; omit when it was not written by a run."),
                                    "function", Map.of("type", "string",
                                            "description", "Optional. The Function code that did the writing."),
                                    "consumer", Map.of("type", "string",
                                            "description", "Optional. The consumer protocol in one line.")),
                            List.of("companyId", "metaTable", "desc", "producer", "recKeyFormat", "bodyFormat")))
            .title("Register a meta table descriptor")
            .description("Record what ONE meta storage table is FOR, in MH_META_STORAGE_REGISTRY - NOT as a record "
                    + "inside the described table. Two reasons it lives apart: a consumer's protocol is list the keys, "
                    + "take one, do the work, delete it, so a descriptor among the work items would be handed out as "
                    + "work; and a table can then be understood without reading anything out of it. "
                    + "Addressed by (companyId, metaTable, production), so re-registering the same table overwrites its "
                    + "descriptor rather than accumulating copies - a re-run of the same workflow is safe - while another "
                    + "company using the same type name gets a descriptor of its own rather than overwriting this one. "
                    + "createdOn is stamped on first registration and preserved by later updates.")
            .build();

    public record UpsertMetaStorageRegistryResultDto(
            boolean ok, boolean created, MetaStorageRegistryEntryDto entry) {}

    @Nullable
    private static String optionalString(Map<String, Object> arguments, String name) {
        final Object raw = arguments.get(name);
        return raw==null ? null : String.valueOf(raw);
    }

    private CallToolResult handleUpsertMetaStorageRegistry(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long companyId = getRequiredLong(arguments, "companyId");
        final String metaTable = getRequiredString(arguments, "metaTable");
        final boolean prod = !syntheticFromProduction(arguments);
        log.info("01.260.640 MCP upsertMetaStorageRegistry(companyId={}, metaTable={}, prod={})", companyId, metaTable, prod);

        final boolean created = metaStorageRegistryRepository
                .findByCompanyIdAndMetaTableAndProd(companyId, metaTable, prod)==null;

        final MetaStorageRegistryParams p = new MetaStorageRegistryParams();
        p.desc = getRequiredString(arguments, "desc");
        p.producer = getRequiredString(arguments, "producer");
        p.recKeyFormat = getRequiredString(arguments, "recKeyFormat");
        p.bodyFormat = getRequiredString(arguments, "bodyFormat");
        final Object ecId = arguments.get("execContextId");
        p.execContextId = ecId==null ? null : Long.valueOf(String.valueOf(ecId).strip());
        p.function = optionalString(arguments, "function");
        p.consumer = optionalString(arguments, "consumer");
        // through the same service the internal Function mh.meta-storage-registry uses: a descriptor
        // written from a pipeline and one written by hand must mean the same thing, and the way to
        // guarantee that is for one place to decide what writing means
        final MetaStorageRegistry saved = metaStorageRegistryTxService.upsert(companyId, metaTable, prod, p);
        return toCallToolResult(new UpsertMetaStorageRegistryResultDto(true, created, toDto(saved)));
    }
    // ==================== Tool 31: clone a meta table inside its domain ====================

    /**
     * Only an exact {@code true} - the rule {@link #syntheticFromProduction} applies to
     * {@code production}, applied to a flag of another name. Absent, false, "TRUE" and a typo all
     * answer false, and every flag read this way is one whose true side writes into MH_META_STORAGE.
     */
    private static boolean explicitlyTrue(Map<String, Object> arguments, String key) {
        final Object raw = arguments.get(key);
        if (raw instanceof Boolean b) {
            return b;
        }
        return raw!=null && "true".equals(String.valueOf(raw).strip());
    }

    /**
     * What one clone produced - for both clone tools, which differ only in how the two stores are
     * chosen.
     *
     * @param production       the source store
     * @param targetProduction the store written
     * @param copied           records written into the target
     * @param descriptorCopied whether the source's registry descriptor went with the table
     */
    public record CloneMetaStorageTableDto(
            boolean ok, Long companyId, String type, boolean production, String targetType, boolean targetProduction,
            int copied, boolean descriptorCopied, String message) {}

    private static final Tool CLONE_META_STORAGE_TABLE_TOOL = Tool.builder("mh_clone_meta_storage_table",
                    objectSchema(
                            Map.of(
                                    "companyId", Map.of("type", "integer",
                                            "description", "Owning company id - the COMPANY_ID column. Source and clone are both in this company."),
                                    "type", Map.of("type", "string",
                                            "description", "The meta table to clone - the TYPE column. It is read, never changed."),
                                    "targetType", Map.of("type", "string",
                                            "description", "The name of the clone. Must differ from 'type' and must not exist yet in the store: no record and no descriptor under it."),
                                    "production", Map.of("type", "boolean",
                                            "description", "Optional. true clones inside the PRODUCTION table MH_META_STORAGE; absent or false inside MH_META_STORAGE_SYNTHETIC. Both tables are in the same store.")),
                            List.of("companyId", "type", "targetType")))
            .title("Clone a meta table inside its domain")
            .description("Copy EVERY record of one (companyId, type) to a NEW type in the same store, recKeys and bodies "
                    + "unchanged, and copy the table's registry descriptor with it when there is one. The source is not "
                    + "touched. A clone only CREATES a table: it is refused, with nothing written, when the target already "
                    + "holds any record or a descriptor - it never merges into or overwrites an existing table. Records "
                    + "are copied in rounds of " + MetaStorageCloneUtils.CLONE_CHUNK_SIZE + ", one transaction each; if a "
                    + "round fails the result says how many records were written and the target must be dropped before "
                    + "retrying. To copy into the OTHER store use mh_copy_meta_storage_table_between_domains.")
            .build();

    private CallToolResult handleCloneMetaStorageTable(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long companyId = getRequiredLong(arguments, "companyId");
        final String type = getRequiredString(arguments, "type");
        final String targetType = getRequiredString(arguments, "targetType");
        final boolean production = !syntheticFromProduction(arguments);
        log.info("01.260.720 MCP cloneMetaStorageTable(companyId={}, type={}, targetType={}, production={})",
                companyId, type, targetType, production);

        return cloneResult(companyId, type, production, targetType, production);
    }

    // ==================== Tool 32: copy a meta table between domains ====================

    private static final Tool COPY_META_STORAGE_TABLE_BETWEEN_DOMAINS_TOOL = Tool.builder("mh_copy_meta_storage_table_between_domains",
                    objectSchema(
                            Map.of(
                                    "companyId", Map.of("type", "integer",
                                            "description", "Owning company id - the COMPANY_ID column. Source and copy are both in this company."),
                                    "type", Map.of("type", "string",
                                            "description", "The meta table to copy - the TYPE column, in the SOURCE store. It is read, never changed."),
                                    "targetType", Map.of("type", "string",
                                            "description", "Optional. The name of the copy in the target store; absent means the same name as 'type'. Must not exist yet in the target store: no record and no descriptor under it."),
                                    "targetProduction", Map.of("type", "boolean",
                                            "description", "Optional. true copies FROM MH_META_STORAGE_SYNTHETIC INTO the PRODUCTION table MH_META_STORAGE; absent or false copies from MH_META_STORAGE into MH_META_STORAGE_SYNTHETIC. Writing into production is asked for EXPLICITLY - a record written there cannot be un-written by re-running.")),
                            List.of("companyId", "type")))
            .title("Copy a meta table between domains")
            .description("Copy EVERY record of one (companyId, type) from one store into the other - production to "
                    + "synthetic, or with targetProduction=true synthetic to production - recKeys and bodies unchanged, "
                    + "and copy the table's registry descriptor with it when there is one. The source is not touched. "
                    + "The same name in the other store is a different table, so copying under the same name is the "
                    + "ordinary case. Refused, with nothing written, when the target already holds any record or a "
                    + "descriptor - it never merges into or overwrites an existing table. Records are copied in rounds "
                    + "of " + MetaStorageCloneUtils.CLONE_CHUNK_SIZE + ", one transaction each; if a round fails the "
                    + "result says how many records were written and the target must be dropped before retrying. To "
                    + "clone inside one store use mh_clone_meta_storage_table.")
            .build();

    private CallToolResult handleCopyMetaStorageTableBetweenDomains(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long companyId = getRequiredLong(arguments, "companyId");
        final String type = getRequiredString(arguments, "type");
        final String requestedTarget = blankToNull(optionalString(arguments, "targetType"));
        final String targetType = requestedTarget==null ? type : requestedTarget;
        // the TARGET is what has to be asked for, because writing into production is the irreversible side;
        // the source is then the other store by definition
        final boolean targetProduction = explicitlyTrue(arguments, "targetProduction");
        final boolean production = !targetProduction;
        log.info("01.260.740 MCP copyMetaStorageTableBetweenDomains(companyId={}, type={}, targetType={}, targetProduction={})",
                companyId, type, targetType, targetProduction);

        return cloneResult(companyId, type, production, targetType, targetProduction);
    }

    /** A refused or incomplete clone is a tool failure - isError - so a caller that does not read the body still sees it. */
    private CallToolResult cloneResult(Long companyId, String type, boolean production, String targetType, boolean targetProduction) {
        final MetaStorageCloneService.CloneResult r =
                metaStorageCloneService.clone(companyId, type, production, targetType, targetProduction);
        if (!r.ok()) {
            return errorResult(r.error()==null ? "unknown error" : r.error());
        }
        return toCallToolResult(new CloneMetaStorageTableDto(true, companyId, type, production, targetType, targetProduction,
                r.copied(), r.descriptorCopied(),
                "Cloned " + r.copied() + " record(s) of '" + type + "' in " + MetaStorageCloneUtils.storeName(production)
                        + " into '" + targetType + "' in " + MetaStorageCloneUtils.storeName(targetProduction)
                        + (r.descriptorCopied() ? ", with its registry descriptor" : ", which had no registry descriptor")));
    }
    // ==================== Tool 3: set an ExecContext's target state ====================

    private static final Tool EXEC_CONTEXT_TARGET_STATE_TOOL = Tool.builder("mh_exec_context_target_state",
                    objectSchema(
                            Map.of(
                                    "execContextId", Map.of("type", "integer",
                                            "description", "Numeric id of the ExecContext"),
                                    "state", Map.of("type", "string", "enum", List.of("STARTED", "STOPPED"),
                                            "description", "Target state. STARTED admits its Tasks to Processors; STOPPED withholds them.")),
                            List.of("execContextId", "state")))
            .title("Set ExecContext Target State")
            .description("Move an ExecContext to a target state - the same operation as the start and stop buttons in "
                    + "the UI (GET /exec-context-target-state). Only STARTED and STOPPED are settable; the terminal "
                    + "states are outcomes the Dispatcher records, not states to assign. "
                    + "❗ The change CASCADES to every related ExecContext sharing this one's root, so stopping a "
                    + "parent stops the children it spawned through mh.exec-source-code. An ExecContext that is "
                    + "neither STARTED nor STOPPED - one already FINISHED, say - is skipped rather than dragged back.")
            .build();

    private CallToolResult handleExecContextTargetState(McpSyncServerExchange exchange, CallToolRequest request) {
        final Long execContextId = getRequiredLong(request.arguments(), "execContextId");
        final String state = getRequiredString(request.arguments(), "state");
        log.info("01.260.420 MCP execContextTargetState({}, {})", execContextId, state);

        // ❗ Deliberately the String-taking overload, which is what the UI button calls. The
        // ExecContextState-taking one changes ONE ExecContext: the two tools this replaced used it, so
        // stopping a parent left its children running. This one also rejects an unsettable state by name
        // rather than silently writing it.
        final OperationStatusRest status = execContextTopLevelService.changeExecContextState(
                state, execContextId, userContextOf(exchange));

        final boolean ok = status.status == EnumsApi.OperationStatus.OK;
        return toCallToolResult(new OperationResultDto(ok, ok
                ? "ExecContext #" + execContextId + " and every related ExecContext moved to " + state.toUpperCase()
                : String.join("; ", status.getErrorMessagesAsList())));
    }

    // ==================== Tool 4: get task info ====================

    private static final Tool GET_TASK_INFO_TOOL = Tool.builder("mh_get_task_info",
                    objectSchema(
                            Map.of("taskId", Map.of("type", "integer", "description", "Numeric id of the Task")),
                            List.of("taskId")))
            .title("Get Task Info")
            .description("Get info about a Task by id: execContextId, current execState, completion flags, "
                    + "assignment timestamps, and a short excerpt of functionExecResults if present.")
            .build();

    private CallToolResult handleGetTaskInfo(McpSyncServerExchange exchange, CallToolRequest request) {
        Long taskId = getRequiredLong(request.arguments(), "taskId");
        log.info("260.120 MCP getTaskInfo({})", taskId);
        TaskImpl task = taskRepository.findByIdReadOnly(taskId);
        if (task == null) {
            return errorResult("Task #" + taskId + " not found");
        }
        String excerpt = task.functionExecResults == null
                ? null
                : (task.functionExecResults.length() > 512
                    ? task.functionExecResults.substring(0, 512) + "..."
                    : task.functionExecResults);
        return toCallToolResult(new TaskInfoDto(
                task.id, task.execContextId, task.coreId,
                task.execState, EnumsApi.TaskExecState.from(task.execState).name(),
                task.completed, task.resultReceived,
                task.assignedOn, task.updatedOn, task.completedOn,
                excerpt
        ));
    }

    // ==================== Tool 5: reset task ====================

    private static final Tool RESET_TASK_TOOL = Tool.builder("mh_reset_task",
                    objectSchema(
                            Map.of("taskId", Map.of("type", "integer", "description", "Numeric id of the Task")),
                            List.of("taskId")))
            .title("Reset Task")
            // 2026-12-12: the reset in steps. Was:
            // .description("Reset a specific Task by id. Resets the task to INIT state and, if the parent "
            //         + "ExecContext was FINISHED, transitions it back to STARTED. Delegates to "
            //         + "TaskResetService.resetTaskAndExecContext which acquires the required write locks.")
            .description("Reset a specific Task by id, and every Task downstream of it. Resets the task to INIT state and, "
                    + "if the parent ExecContext was FINISHED, transitions it back to STARTED. Resets in steps "
                    + "(TaskResetStepwiseService): the downstream Tasks first, one transaction each, the Task itself last; "
                    + "the ExecContext's lock is released between two Tasks, so a stop or another operation on the "
                    + "ExecContext is not held up for the whole reset. Not atomic: if it fails part-way, reset the Task again.")
            .build();

    private CallToolResult handleResetTask(McpSyncServerExchange exchange, CallToolRequest request) {
        Long taskId = getRequiredLong(request.arguments(), "taskId");
        log.info("260.140 MCP resetTask({})", taskId);
        TaskImpl task = taskRepository.findByIdReadOnly(taskId);
        if (task == null) {
            return toCallToolResult(new OperationResultDto(false, "Task #" + taskId + " not found"));
        }
        Long execContextId = task.execContextId;
        try {
            // 2026-12-12: in steps. Was: taskResetService.resetTaskAndExecContext(execContextId, taskId);
            taskResetStepwiseService.resetTaskAndExecContext(execContextId, taskId);
            return toCallToolResult(new OperationResultDto(true,
                    "Task #" + taskId + " reset in execContext #" + execContextId));
        }
        catch (Throwable th) {
            log.error("260.160 Error resetting task #" + taskId, th);
            return toCallToolResult(new OperationResultDto(false, "Error resetting task: " + th.getMessage()));
        }
    }

    // ==================== Tool 6: get exec context info ====================

    private static final Tool GET_EXEC_CONTEXT_INFO_TOOL = Tool.builder("mh_get_exec_context_info",
                    objectSchema(
                            Map.of("execContextId", Map.of("type", "integer", "description", "Numeric id of the ExecContext")),
                            List.of("execContextId")))
            .title("Get ExecContext Info")
            .description("Get ExecContext info by id. This is the polling endpoint for execution "
                    + "completion: call repeatedly (every 3–5 seconds) after the run is launched "
                    + "until stateName is a terminal state — FINISHED (successful completion), ERROR, "
                    + "STOPPED, or DOESNT_EXIST. Any other stateName (STARTED, NONE, ...) means the "
                    + "run is still in progress and you must keep polling. Returns: state (numeric), "
                    + "stateName, sourceCodeId, companyId, accountId, graph/task-state/variable-state ids, "
                    + "root id, createdOn/completedOn timestamps, and validity flag. "
                    + "Prefer mh_wait_exec_context for waiting: it waits inside the Dispatcher, one call per wait "
                    + "window instead of one per poll.")
            .build();

    private CallToolResult handleGetExecContextInfo(McpSyncServerExchange exchange, CallToolRequest request) {
        Long execContextId = getRequiredLong(request.arguments(), "execContextId");
        log.info("260.180 MCP getExecContextInfo({})", execContextId);
        ExecContextImpl ec = execContextCache.findById(execContextId, true);
        if (ec == null) {
            return errorResult("ExecContext #" + execContextId + " not found");
        }
        SourceCodeApiData.ExecContextResult extended = execContextTopLevelService.getExecContextExtended(execContextId);
        boolean valid = extended != null && !extended.isErrorMessages();
        String errorMessages = (extended != null && extended.isErrorMessages())
                ? String.join("; ", extended.getErrorMessagesAsList())
                : null;
        return toCallToolResult(new ExecContextInfoDto(
                ec.id, ec.sourceCodeId, ec.companyId, ec.accountId,
                ec.state, EnumsApi.ExecContextState.toState(ec.state).name(),
                ec.createdOn, ec.completedOn,
                ec.rootExecContextId,
                valid, errorMessages
        ));
    }

    // ==================== Tool 7: get exec context graph ====================

    private static final Tool GET_EXEC_CONTEXT_GRAPH_TOOL = Tool.builder("mh_get_exec_context_graph",
                    objectSchema(
                            Map.of("execContextId", Map.of("type", "integer", "description", "Numeric id of the ExecContext")),
                            List.of("execContextId")))
            .title("Get ExecContext Graph")
            .description("Get the task graph of an ExecContext by execContextId, as DOT: one vertex per Task (attribute "
                    + "ctxid = taskContextId, tag when the Task has one), edges within a line, fork -> line head, line tail "
                    + "-> join. Derived on demand from the ExecContext's segments; no graph is stored.")
            .build();

    private CallToolResult handleGetExecContextGraph(McpSyncServerExchange exchange, CallToolRequest request) {
        Long execContextId = getRequiredLong(request.arguments(), "execContextId");
        log.info("01.260.200 MCP getExecContextGraph({})", execContextId);
        if (execContextCache.findById(execContextId, true) == null) {
            return errorResult("ExecContext #" + execContextId + " not found");
        }
        return toCallToolResult(new ExecContextGraphDto(execContextId, segmentReadService.dot(execContextId)));
    }

    // ==================== Tool 8: get exec context task state ====================

    private static final Tool GET_EXEC_CONTEXT_TASK_STATE_TOOL = Tool.builder("mh_get_exec_context_task_state",
                    objectSchema(
                            Map.of("execContextId", Map.of("type", "integer", "description", "Numeric id of the ExecContext")),
                            List.of("execContextId")))
            .title("Get ExecContext Task State")
            .description("Get the exec state of every Task of an ExecContext by execContextId, as a map Task id -> state, "
                    + "read from the ExecContext's segments (the scheduler's view of Task states).")
            .build();

    private CallToolResult handleGetExecContextTaskState(McpSyncServerExchange exchange, CallToolRequest request) {
        Long execContextId = getRequiredLong(request.arguments(), "execContextId");
        log.info("01.260.220 MCP getExecContextTaskState({})", execContextId);
        if (execContextCache.findById(execContextId, true) == null) {
            return errorResult("ExecContext #" + execContextId + " not found");
        }
        final Map<Long, String> states = new java.util.TreeMap<>();
        // 076-ANALYSIS-SEGMENT-READS § 4.1: the task-state records only. Was: segmentReadService.snapshot(execContextId).states()
        segmentReadService.states(execContextId).forEach((taskId, state) -> states.put(taskId, state.name()));
        return toCallToolResult(new ExecContextTaskStateDto(execContextId, states));
    }

    // ==================== Tool 9: get exec context variable state ====================

    private static final Tool GET_EXEC_CONTEXT_VARIABLE_STATE_TOOL = Tool.builder("mh_get_exec_context_variable_state",
                    objectSchema(
                            Map.of("execContextId", Map.of("type", "integer", "description", "Numeric id of the ExecContext")),
                            List.of("execContextId")))
            .title("Get ExecContext Variable State")
            .description("Get the variable-state entries of an ExecContext by execContextId: per Task its inputs and "
                    + "outputs with inited / nullified status, read from the ExecContext's segments; an input shows the "
                    + "state of its variable's producer output.")
            .build();

    private CallToolResult handleGetExecContextVariableState(McpSyncServerExchange exchange, CallToolRequest request) {
        Long execContextId = getRequiredLong(request.arguments(), "execContextId");
        log.info("01.260.230 MCP getExecContextVariableState({})", execContextId);
        if (execContextCache.findById(execContextId, true) == null) {
            return errorResult("ExecContext #" + execContextId + " not found");
        }
        return toCallToolResult(new ExecContextVariableStateDto(execContextId, segmentReadService.variableStates(execContextId)));
    }

    // ==================== Tool 10: list source codes ====================

    private static final Tool LIST_SOURCE_CODES_TOOL = Tool.builder("mh_list_source_codes",
                    objectSchema(
                            Map.of("archived", Map.of("type", "boolean",
                                    "description", "Optional. Absent or false lists ACTIVE SourceCodes; true lists the archived ones instead."),
                                    "page", Map.of("type", "integer",
                                    "description", "Optional. 0-based page number, default 0 - the same page numbers the UI uses. "
                                            + "The page size is the dispatcher's (mh.dispatcher.rows-limit.source-code), not the caller's; "
                                            + "a page past the last one lists nothing.")),
                            List.of()))
            .title("List SourceCodes")
            .description("List SourceCodes with general info: id, uid, companyId and valid flag. "
                    + "Active by default; pass archived=true for the retired ones. The two sets are disjoint, so a "
                    + "version retired with mh_archive_source_code leaves the default listing and appears in the "
                    + "archived one - which is what makes the default listing answer 'which version is current?'. "
                    + "Scoped to the calling account's company. Use this to discover available SourceCodes and their "
                    + "uids before calling tools that require a sourceCodeUidPrefix. "
                    + "Paged exactly as the UI pages it: newest first (descending id), one page per call, the page size "
                    + "fixed by the dispatcher (mh.dispatcher.rows-limit.source-code, 25 by default). Returns "
                    + "{content: [...], page: {size, number, totalElements, totalPages}}; to see every SourceCode, call "
                    + "again with page = number + 1 while that is less than totalPages.")
            .build();

    public record SourceCodeListDto(Long id, String uid, Long companyId, boolean valid) {}

    /**
     * The paging data of one page - the four fields the UI reads from the 'page' of a REST answer (Spring's VIA_DTO
     * serialisation of a Page), so an MCP caller pages with the same numbers the UI does.
     */
    public record PageInfoDto(int size, int number, long totalElements, int totalPages) {}

    public record SourceCodeListPageDto(List<SourceCodeListDto> content, PageInfoDto page) {}

    private CallToolResult handleListSourceCodes(McpSyncServerExchange exchange, CallToolRequest request) {
        final Object raw = request.arguments().get("archived");
        final boolean archived = Boolean.TRUE.equals(raw) || "true".equals(String.valueOf(raw).strip());
        final Integer pageArg = getOptionalInt(request.arguments(), "page");
        final int page = pageArg==null ? 0 : pageArg;
        if (page < 0) {
            return errorResult("01.260.255 Parameter 'page' must be 0 or greater, was: " + page);
        }
        log.info("260.250 MCP listSourceCodes(archived={}, page={})", archived, page);

        // The same call the REST endpoints make - /source-codes for active, /source-codes-archived-only
        // for the rest - so the two surfaces cannot drift apart about what archived means. Reading the
        // flag here instead would be a second implementation of the same predicate.
        // The same paging too: the service pins the page size to mh.dispatcher.rows-limit.source-code whatever
        // size is asked for, so the size passed here is never what comes back - the answer's own 'page' says
        // what was used, and that is what the caller pages by, exactly as the UI does.
        final SourceCodeApiData.SourceCodesResult result = sourceCodeTxService.getSourceCodes(
                PageRequest.of(page, 1000), archived, userContextOf(exchange));

        // 'items' is declared a Slice, but the service builds a PageImpl - and that is where the UI's totals come
        // from, since Jackson writes the runtime type. Without a Page there are no totals to page by, so the
        // tool says so rather than invent them.
        if (!(result.items instanceof Page<?> p)) {
            return errorResult("01.260.256 the SourceCode listing came back without totals ("
                    + result.items.getClass().getSimpleName() + "), so it can't be paged");
        }
        final List<SourceCodeListDto> items = result.items.getContent().stream()
                .map(sc -> new SourceCodeListDto(sc.getId(), sc.getUid(), sc.getCompanyId(), sc.isValid()))
                .toList();
        return toCallToolResult(new SourceCodeListPageDto(items, new PageInfoDto(
                p.getSize(), p.getNumber(), p.getTotalElements(), p.getTotalPages())));
    }

    // ==================== Tool 11: get source code (full entity, including params YAML) ====================

    private static final Tool GET_SOURCE_CODE_TOOL = Tool.builder("mh_get_source_code",
                    objectSchema(
                            Map.of("sourceCodeId", Map.of("type", "integer", "description", "Numeric id of the SourceCode (MH_SOURCE_CODE.ID)"),
                                    "maxParamsBytes", Map.of("type", "integer", "description",
                                            "Maximum number of bytes of the params YAML to return (default 65536, max 1048576). "
                                            + "Use mh_list_source_codes first to discover available ids.")),
                            List.of("sourceCodeId")))
            .title("Get SourceCode")
            .description("Get a SourceCode by id, including the full params YAML body "
                    + "(the .mhsc/.mhscp source). Returns id, version, companyId, uid, createdOn, "
                    + "valid flag, latch, params (truncated to maxParamsBytes), and a 'truncated' flag. "
                    + "Use this to inspect what's actually deployed on the dispatcher when the on-disk "
                    + "source and the deployed bundle have drifted apart.")
            .build();

    private CallToolResult handleGetSourceCode(McpSyncServerExchange exchange, CallToolRequest request) {
        Map<String, Object> arguments = request.arguments();
        Long sourceCodeId = getRequiredLong(arguments, "sourceCodeId");
        Integer maxBytesArg = getOptionalInt(arguments, "maxParamsBytes");
        int limit = maxBytesArg == null
                ? DEFAULT_SOURCE_CODE_PARAMS_LIMIT
                : Math.min(Math.max(maxBytesArg, 1), MAX_SOURCE_CODE_PARAMS_LIMIT);
        log.info("260.260 MCP getSourceCode({}, limit={})", sourceCodeId, limit);

        SourceCodeImpl sc = sourceCodeRepository.findByIdNullable(sourceCodeId);
        if (sc == null) {
            return errorResult("SourceCode #" + sourceCodeId + " not found");
        }
        String fullParams = sc.getParams();
        String returnedParams;
        boolean truncated;
        int returnedBytes;
        if (fullParams == null) {
            returnedParams = null;
            truncated = false;
            returnedBytes = 0;
        }
        else if (fullParams.length() > limit) {
            returnedParams = fullParams.substring(0, limit);
            truncated = true;
            returnedBytes = returnedParams.length();
        }
        else {
            returnedParams = fullParams;
            truncated = false;
            returnedBytes = fullParams.length();
        }
        return toCallToolResult(new SourceCodeDto(
                sc.id, sc.version, sc.companyId, sc.uid, sc.createdOn, sc.valid, sc.latch,
                returnedBytes, truncated, returnedParams
        ));
    }

    // ==================== Tool 17: get one meta storage record by row id ====================

    private static final Tool GET_META_STORAGE_RECORD_TOOL = Tool.builder("mh_get_meta_storage_record",
                    objectSchema(
                            Map.of("id", Map.of("type", "integer",
                                            "description", "Numeric row id of the record - the ID column of whichever table 'synthetic' selects"),
                                    "production", Map.of("type", "boolean",
                                            "description", "Optional. true addresses the PRODUCTION table MH_META_STORAGE; absent or false addresses MH_META_STORAGE_SYNTHETIC. Production is asked for EXPLICITLY - a caller that says nothing gets the synthetic table, because a row written to production cannot be un-written by re-running.")),
                            List.of("id")))
            .title("Get Meta Storage Record")
            .description("Get one meta storage record by its row id. 'synthetic' chooses the table and has no default: "
                    + "true reads MH_META_STORAGE_SYNTHETIC, false reads MH_META_STORAGE. The two tables carry identical "
                    + "columns and allocate ids from independent sequences, so the same id addresses a DIFFERENT row in "
                    + "each - a wrong flag returns another record rather than an error, which is why the returned object "
                    + "repeats the flag back. Returns the whole row: companyId, type, recKey, body, gen, version and "
                    + "updatedAt. \u2757 'body' is opaque - it is returned exactly as stored and was never parsed by MH, "
                    + "so its encoding is whatever the writer chose. The natural key of a record is (companyId, type, "
                    + "recKey); this tool addresses by row id, which is what a log line or a foreign reference carries.")
            .build();

    private CallToolResult handleGetMetaStorageRecord(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long id = getRequiredLong(arguments, "id");
        final boolean synthetic = syntheticFromProduction(arguments);
        log.info("01.260.440 MCP getMetaStorageRecord(id={}, synthetic={})", id, synthetic);

        // MetaStorage and MetaStorageSynthetic share every column but no supertype, so the branch maps
        // each on its own side and nothing after this line has to know which table was read.
        final Optional<MetaStorageRecordDto> dto = synthetic
                ? metaStorageSyntheticRepository.findById(id).map(MhMcpToolDefinitions::toDto)
                : metaStorageRepository.findById(id).map(MhMcpToolDefinitions::toDto);

        return dto.map(this::toCallToolResult)
                .orElseGet(() -> errorResult("Record #" + id + " not found in " + tableName(synthetic)));
    }

    private static String tableName(boolean synthetic) {
        return synthetic ? "MH_META_STORAGE_SYNTHETIC" : "MH_META_STORAGE";
    }

    private static MetaStorageRecordDto toDto(MetaStorage m) {
        return new MetaStorageRecordDto(false, m.id, m.version, m.companyId, m.type, m.recKey, m.gen, m.updatedAt, m.body);
    }

    private static MetaStorageRecordDto toDto(MetaStorageSynthetic m) {
        return new MetaStorageRecordDto(true, m.id, m.version, m.companyId, m.type, m.recKey, m.gen, m.updatedAt, m.body);
    }

    /**
     * The same mapping, lifted to a nullable lookup result so the table branch can be taken ONCE and
     * the rest of a handler written against a single {@code Supplier}. Two overloads rather than one
     * generic method because {@link MetaStorage} and {@link MetaStorageSynthetic} share no supertype.
     */
    @Nullable
    private static MetaStorageRecordDto toDtoNullable(@Nullable MetaStorage m) {
        return m==null ? null : toDto(m);
    }

    @Nullable
    private static MetaStorageRecordDto toDtoNullable(@Nullable MetaStorageSynthetic m) {
        return m==null ? null : toDto(m);
    }

    // ==================== Tool 18: select one record by its natural key ====================

    private static final Tool SELECT_META_STORAGE_RECORD_TOOL = Tool.builder("mh_select_meta_storage_record",
                    objectSchema(
                            Map.of("companyId", Map.of("type", "integer",
                                            "description", "Owning company id - the COMPANY_ID column, and the first segment of the natural key"),
                                    "type", Map.of("type", "string",
                                            "description", "Entity kind - the TYPE column. A column value, never an enum; opaque to MH."),
                                    "recKey", Map.of("type", "string",
                                            "description", "Natural key within (companyId, type) - the REC_KEY column. Opaque to MH."),
                                    "production", Map.of("type", "boolean",
                                            "description", "Optional. true addresses the PRODUCTION table MH_META_STORAGE; absent or false addresses MH_META_STORAGE_SYNTHETIC. Production is asked for EXPLICITLY - a caller that says nothing gets the synthetic table, because a row written to production cannot be un-written by re-running.")),
                            List.of("companyId", "type", "recKey")))
            .title("Select Meta Storage Record")
            .description("Get one meta storage record addressed by its natural key (companyId, type, recKey) - the "
                    + "same row mh_get_meta_storage_record returns, reached the way a caller normally knows it. "
                    + "\u2757 Prefer this over the id form: (COMPANY_ID, TYPE, REC_KEY) is what the schema declares "
                    + "UNIQUE and what an upsert lands on, so it is stable, while a row id is an internal allocation "
                    + "from mh_gen_ids that nothing outside the table refers to. 'synthetic' chooses the table and has "
                    + "no default. Returns the whole row including the row id, which is what makes this the way to "
                    + "discover an id for the other tools. \u2757 'body' is opaque - returned exactly as stored, never "
                    + "parsed by MH.")
            .build();

    private CallToolResult handleSelectMetaStorageRecord(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long companyId = getRequiredLong(arguments, "companyId");
        final String type = getRequiredString(arguments, "type");
        final String recKey = getRequiredString(arguments, "recKey");
        final boolean synthetic = syntheticFromProduction(arguments);
        log.info("01.260.460 MCP selectMetaStorageRecord(companyId={}, type={}, recKey={}, synthetic={})",
                companyId, type, recKey, synthetic);

        final MetaStorageRecordDto dto;
        if (synthetic) {
            final MetaStorageSynthetic row = metaStorageSyntheticRepository.findByNaturalKey(companyId, type, recKey);
            dto = row==null ? null : toDto(row);
        }
        else {
            final MetaStorage row = metaStorageRepository.findByNaturalKey(companyId, type, recKey);
            dto = row==null ? null : toDto(row);
        }
        if (dto==null) {
            return errorResult("No record for (companyId=" + companyId + ", type=" + type + ", recKey=" + recKey
                    + ") in " + tableName(synthetic));
        }
        return toCallToolResult(dto);
    }

    // ==================== Tool 19: delete one record by its natural key ====================

    private static final Tool DELETE_META_STORAGE_RECORD_TOOL = Tool.builder("mh_delete_meta_storage_record",
                    objectSchema(
                            Map.of("companyId", Map.of("type", "integer",
                                            "description", "Owning company id - the COMPANY_ID column, and the first segment of the natural key"),
                                    "type", Map.of("type", "string",
                                            "description", "Entity kind - the TYPE column. A column value, never an enum; opaque to MH."),
                                    "recKey", Map.of("type", "string",
                                            "description", "Natural key within (companyId, type) - the REC_KEY column. Opaque to MH."),
                                    "production", Map.of("type", "boolean",
                                            "description", "Optional. true addresses the PRODUCTION table MH_META_STORAGE; absent or false addresses MH_META_STORAGE_SYNTHETIC. Production is asked for EXPLICITLY - a caller that says nothing gets the synthetic table, because a row written to production cannot be un-written by re-running.")),
                            List.of("companyId", "type", "recKey")))
            .title("Delete Meta Storage Record")
            .description("Delete the one meta storage record addressed by its natural key (companyId, type, recKey). "
                    + "\u2757 This DESTROYS data and there is no undo - MH keeps no history of a meta storage row, so a "
                    + "deleted body is gone. Deleting by natural key rather than by row id is deliberate: the key is "
                    + "what the caller reasoned about, whereas a stale row id could address a different record. "
                    + "'synthetic' chooses the table and has no default. A key matching nothing is reported as "
                    + "ok=false and changes nothing, so a repeated delete is safe. Goes through the same transactional "
                    + "path a pipeline write uses.")
            .build();

    private CallToolResult handleDeleteMetaStorageRecord(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long companyId = getRequiredLong(arguments, "companyId");
        final String type = getRequiredString(arguments, "type");
        final String recKey = getRequiredString(arguments, "recKey");
        final boolean synthetic = syntheticFromProduction(arguments);
        log.info("01.260.480 MCP deleteMetaStorageRecord(companyId={}, type={}, recKey={}, synthetic={})",
                companyId, type, recKey, synthetic);

        // \u2757 Through the orchestrator, never the repository: it resolves the key to a row id OUTSIDE the
        // transaction and hands only the id to the tx service, which is the rule every other write here follows.
        final int deleted = synthetic
                ? metaStorageSyntheticService.deleteByNaturalKey(companyId, type, recKey)
                : metaStorageService.deleteByNaturalKey(companyId, type, recKey);

        final String key = "(companyId=" + companyId + ", type=" + type + ", recKey=" + recKey + ") in " + tableName(synthetic);
        return toCallToolResult(new OperationResultDto(deleted > 0, deleted > 0
                ? "Deleted the record " + key
                : "No record for " + key + " - nothing was deleted"));
    }

    // ==================== Tool 20: every recKey of one (companyId, type) ====================

    private static final Tool LIST_META_STORAGE_REC_KEYS_TOOL = Tool.builder("mh_list_meta_storage_rec_keys",
                    objectSchema(
                            Map.of("companyId", Map.of("type", "integer",
                                            "description", "Owning company id - the COMPANY_ID column"),
                                    "type", Map.of("type", "string",
                                            "description", "Entity kind - the TYPE column. A column value, never an enum; opaque to MH."),
                                    "production", Map.of("type", "boolean",
                                            "description", "Optional. true addresses the PRODUCTION table MH_META_STORAGE; absent or false addresses MH_META_STORAGE_SYNTHETIC. Production is asked for EXPLICITLY - a caller that says nothing gets the synthetic table, because a row written to production cannot be un-written by re-running.")),
                            List.of("companyId", "type")))
            .title("List Meta Storage Rec Keys")
            .description("List every recKey stored under one (companyId, type), ordered by recKey so a run is "
                    + "reproducible. \u2757 Bodies are NOT read - this is the selection step, and the payload for a "
                    + "chosen key is fetched afterwards with mh_select_meta_storage_record. Use it to discover what a "
                    + "type actually holds before addressing anything: the store enumerates itself, so no registry "
                    + "lists these keys anywhere else. A (companyId, type) that has never been written is an empty "
                    + "list with count 0, not an error - a type only exists by virtue of something having been "
                    + "written under it.")
            .build();

    private CallToolResult handleListMetaStorageRecKeys(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long companyId = getRequiredLong(arguments, "companyId");
        final String type = getRequiredString(arguments, "type");
        final boolean synthetic = syntheticFromProduction(arguments);
        log.info("01.260.500 MCP listMetaStorageRecKeys(companyId={}, type={}, synthetic={})", companyId, type, synthetic);

        final List<String> recKeys = synthetic
                ? metaStorageSyntheticService.listKeys(companyId, type)
                : metaStorageService.listKeys(companyId, type);

        return toCallToolResult(new MetaStorageRecKeysDto(synthetic, companyId, type, recKeys.size(), recKeys));
    }

    // ==================== Tool 21: insert or update one record by its natural key ====================

    /**
     * Declared here rather than beside the other constants because static initializers run in textual
     * order and {@link #UPSERT_META_STORAGE_RECORD_TOOL} reads this while building its schema.
     */
    private static final List<String> WRITE_MODES = List.of("INSERT", "UPDATE", "UPSERT");

    private static final Tool UPSERT_META_STORAGE_RECORD_TOOL = Tool.builder("mh_upsert_meta_storage_record",
                    objectSchema(
                            Map.of("companyId", Map.of("type", "integer",
                                            "description", "Owning company id - the COMPANY_ID column, and the first segment of the natural key"),
                                    "type", Map.of("type", "string",
                                            "description", "Entity kind - the TYPE column. A column value, never an enum; opaque to MH."),
                                    "recKey", Map.of("type", "string",
                                            "description", "Natural key within (companyId, type) - the REC_KEY column. Opaque to MH."),
                                    "body", Map.of("type", "string",
                                            "description", "The payload, stored verbatim in the BODY column. Opaque to MH: not parsed, not validated, not trimmed."),
                                    "mode", Map.of("type", "string", "enum", WRITE_MODES,
                                            "description", "INSERT refuses an occupied key, UPDATE refuses an empty one, UPSERT accepts either. Required, no default."),
                                    "production", Map.of("type", "boolean",
                                            "description", "Optional. true addresses the PRODUCTION table MH_META_STORAGE; absent or false addresses MH_META_STORAGE_SYNTHETIC. Production is asked for EXPLICITLY - a caller that says nothing gets the synthetic table, because a row written to production cannot be un-written by re-running.")),
                            List.of("companyId", "type", "recKey", "body", "mode")))
            .title("Upsert Meta Storage Record")
            .description("Insert or update the one meta storage record addressed by its natural key (companyId, "
                    + "type, recKey) - the write side of mh_select_meta_storage_record. \u2757 'mode' has no default "
                    + "and is what stands between a caller and a silent overwrite: MH keeps no history of a meta "
                    + "storage record, so a write landing on an occupied key destroys the previous body outright. "
                    + "INSERT refuses when the key is already taken, UPDATE refuses when it is not, UPSERT accepts "
                    + "either - and a refusal writes nothing at all. \u26a0\ufe0f That check runs before the write "
                    + "and outside the transaction, so two callers racing on one key can both pass it; the UNIQUE "
                    + "constraint on (COMPANY_ID, TYPE, REC_KEY) is the real backstop and the loser gets a "
                    + "constraint violation. 'body' is stored VERBATIM - never parsed, never validated, never "
                    + "trimmed, so what a later read returns is exactly the string that arrived here. 'synthetic' "
                    + "chooses the table and has no default. Every write takes the next generation for the whole "
                    + "company - gen counts writes per company across all types, it is not a per-record revision - "
                    + "and stamps updatedAt. The result reports the record as it now stands, row id included, so "
                    + "nothing needs selecting afterwards.")
            .build();

    private CallToolResult handleUpsertMetaStorageRecord(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long companyId = getRequiredLong(arguments, "companyId");
        final String type = getRequiredString(arguments, "type");
        final String recKey = getRequiredString(arguments, "recKey");
        final String body = getRequiredOpaqueString(arguments, "body");
        final String mode = getRequiredMode(arguments, "mode");
        final boolean synthetic = syntheticFromProduction(arguments);
        log.info("01.260.520 MCP upsertMetaStorageRecord(companyId={}, type={}, recKey={}, mode={}, synthetic={}, bodyChars={})",
                companyId, type, recKey, mode, synthetic, body.length());

        // The table is chosen once, here, and everything below is written against these two. The
        // alternative - branching again at the existence check, again at the write and again at the
        // read-back - is three chances for one of them to address the other table.
        final Supplier<@Nullable MetaStorageRecordDto> find = synthetic
                ? () -> toDtoNullable(metaStorageSyntheticRepository.findByNaturalKey(companyId, type, recKey))
                : () -> toDtoNullable(metaStorageRepository.findByNaturalKey(companyId, type, recKey));

        // ❗ Through the orchestrator, never the repository: it resolves the key to a row id OUTSIDE the
        // transaction and hands only the id to the tx service, which is the rule every other write here
        // follows. It also allocates gen and stamps updatedAt - neither is the tool's to decide.
        final IntSupplier write = synthetic
                ? () -> metaStorageSyntheticService.upsert(companyId, List.of(new MetaStorageData.Record(type, recKey, body)))
                : () -> metaStorageService.upsert(companyId, List.of(new MetaStorageData.Record(type, recKey, body)));

        final String key = "(companyId=" + companyId + ", type=" + type + ", recKey=" + recKey + ") in " + tableName(synthetic);
        final MetaStorageRecordDto before = find.get();

        // ❗ The gate is the whole reason 'mode' exists. The underlying store offers only upsert, so
        // without this an INSERT that was meant to create lands on an occupied key and overwrites a body
        // nothing can recover. A refused mode writes nothing - that is what makes refusing worth doing.
        // ⚠️ Checked outside the transaction, so it is a guard against a mistaken caller, not against a
        // concurrent one; the UNIQUE constraint remains the backstop for the race.
        if ("INSERT".equals(mode) && before!=null) {
            return errorResult("mode=INSERT but a record already exists for " + key
                    + " - use mode=UPDATE to overwrite it deliberately, or mode=UPSERT to accept either outcome");
        }
        if ("UPDATE".equals(mode) && before==null) {
            return errorResult("mode=UPDATE but no record exists for " + key
                    + " - use mode=INSERT to create it, or mode=UPSERT to accept either outcome");
        }

        final int written = write.getAsInt();
        final MetaStorageRecordDto stored = find.get();
        if (written!=1 || stored==null) {
            return errorResult("The write reported " + written + " record(s) and the record read back "
                    + (stored==null ? "as absent" : "as present") + " for " + key);
        }
        return toCallToolResult(new MetaStorageWriteResultDto(
                true, synthetic, mode, before==null, stored.id(), companyId, type, recKey,
                stored.gen(), stored.updatedAt(), body.length(),
                (before==null ? "Inserted " : "Updated ") + key + ", gen " + stored.gen()));
    }

    // ==================== Tool 29: dispatcher event types of a range of months ====================

    private static final Tool LIST_DISPATCHER_EVENT_TYPES_TOOL = Tool.builder("mh_list_dispatcher_event_types",
                    objectSchema(
                            Map.of(
                                    "fromPeriod", Map.of("type", "integer",
                                            "description", "First month as yyyyMM (e.g. 202609), inclusive - the PERIOD column of MH_EVENT"),
                                    "toPeriod", Map.of("type", "integer",
                                            "description", "Last month as yyyyMM, inclusive")),
                            List.of("fromPeriod", "toPeriod")))
            .title("List dispatcher event types")
            .description("Every distinct dispatcher event type (MH_EVENT.EVENT) recorded in a range of months, with the "
                    + "number of events of that type and the first and last month it occurs in. An event type is a plain "
                    + "string: MH's own (BATCH_*, TASK_*) and any type a module publishes, e.g. RG profiling's "
                    + "RG_MANUAL_REQ_*. Use it to see what is there before mh_list_dispatcher_events.")
            .build();

    public record DispatcherEventTypesDto(int fromPeriod, int toPeriod, int count,
                                          List<DispatcherEventQueryUtils.EventTypeStat> types) {}

    private CallToolResult handleListDispatcherEventTypes(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final int fromPeriod = DispatcherEventQueryUtils.toPeriod("fromPeriod", getRequiredLong(arguments, "fromPeriod"));
        final int toPeriod = DispatcherEventQueryUtils.toPeriod("toPeriod", getRequiredLong(arguments, "toPeriod"));
        DispatcherEventQueryUtils.requireRange(fromPeriod, toPeriod);
        log.info("01.260.680 MCP listDispatcherEventTypes(fromPeriod={}, toPeriod={})", fromPeriod, toPeriod);

        final List<DispatcherEventQueryUtils.EventTypeStat> types = dispatcherEventQueryService.listEventTypes(fromPeriod, toPeriod);
        return toCallToolResult(new DispatcherEventTypesDto(fromPeriod, toPeriod, types.size(), types));
    }

    // ==================== Tool 30: dispatcher events, by type and contextId, paged by id ====================

    private static final Tool LIST_DISPATCHER_EVENTS_TOOL = Tool.builder("mh_list_dispatcher_events",
                    objectSchema(
                            Map.of(
                                    "fromPeriod", Map.of("type", "integer",
                                            "description", "First month as yyyyMM (e.g. 202609), inclusive - the PERIOD column of MH_EVENT"),
                                    "toPeriod", Map.of("type", "integer",
                                            "description", "Last month as yyyyMM, inclusive"),
                                    "eventTypes", Map.of("type", "array", "items", Map.of("type", "string"),
                                            "description", "Optional. Exact event types to return"),
                                    "eventTypePrefix", Map.of("type", "string",
                                            "description", "Optional. Every event type starting with this literal prefix, e.g. RG_MANUAL_REQ_. "
                                                    + "Given with eventTypes, the union of both; without either, every type"),
                                    "contextId", Map.of("type", "string",
                                            "description", "Optional. Only events with this contextId - for RG profiling, the id of one creation"),
                                    "afterId", Map.of("type", "integer",
                                            "description", "Optional, default 0. Only events with a greater id - pass the previous page's nextAfterId"),
                                    "limit", Map.of("type", "integer",
                                            "description", "Optional, default " + DEFAULT_DISPATCHER_EVENTS_LIMIT + ", at most "
                                                    + MAX_DISPATCHER_EVENTS_LIMIT + ". The most events one page returns")),
                            List.of("fromPeriod", "toPeriod")))
            .title("List dispatcher events")
            .description("Dispatcher events (MH_EVENT) of a range of months in id order, filtered by type and contextId. "
                    + "Each event: id, month, type, company, createdOn (whole seconds), contextId, params - the payload its "
                    + "publisher attached, e.g. the timing JSON of an RG profiling event - and, for MH's own events, "
                    + "batchData or taskData; error instead of those when the stored document can't be read. "
                    + "Paging: call again with afterId = nextAfterId until complete is true. contextId is not a column - it is "
                    + "inside each event's stored document - so a contextId filter reads the events of the selected months and "
                    + "types and keeps the matching ones, at most " + DispatcherEventQueryService.MAX_SCANNED + " per call: "
                    + "a page with complete=false can hold fewer than limit events, even none, and still have more after nextAfterId.")
            .build();

    private CallToolResult handleListDispatcherEvents(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final int fromPeriod = DispatcherEventQueryUtils.toPeriod("fromPeriod", getRequiredLong(arguments, "fromPeriod"));
        final int toPeriod = DispatcherEventQueryUtils.toPeriod("toPeriod", getRequiredLong(arguments, "toPeriod"));
        DispatcherEventQueryUtils.requireRange(fromPeriod, toPeriod);
        final List<String> eventTypes = optionalStringList(arguments, "eventTypes");
        final String eventTypePrefix = blankToNull(optionalString(arguments, "eventTypePrefix"));
        final String contextId = blankToNull(optionalString(arguments, "contextId"));
        final Long afterIdArg = getOptionalLong(arguments, "afterId");
        final long afterId = afterIdArg == null ? 0L : afterIdArg;
        final Integer limitArg = getOptionalInt(arguments, "limit");
        final int limit = limitArg == null ? DEFAULT_DISPATCHER_EVENTS_LIMIT : limitArg;
        if (limit < 1 || limit > MAX_DISPATCHER_EVENTS_LIMIT) {
            throw new IllegalArgumentException("Parameter 'limit' must be 1.." + MAX_DISPATCHER_EVENTS_LIMIT + ", was: " + limit);
        }
        log.info("01.260.700 MCP listDispatcherEvents(fromPeriod={}, toPeriod={}, eventTypes={}, eventTypePrefix={}, contextId={}, afterId={}, limit={})",
                fromPeriod, toPeriod, eventTypes, eventTypePrefix, contextId, afterId, limit);

        return toCallToolResult(dispatcherEventQueryService.listEvents(
                fromPeriod, toPeriod, eventTypes, eventTypePrefix, contextId, afterId, limit));
    }

    // ==================== Tool 31: long-poll an ExecContext ====================

    /**
     * ⚠️ Kept under Tomcat's default 30-second async request timeout. Whether the Streamable HTTP transport answers a
     * tools/call over an async response wasn't verified, so a longer wait could be cut by the container instead of
     * ending as a timedOut result. Raise both together once a longer call is known to come back whole.
     */
    public static final int DEFAULT_WAIT_SECONDS = 25;
    public static final int MAX_WAIT_SECONDS = 25;
    public static final long WAIT_POLL_MILLIS = 1000;

    private static final Tool WAIT_EXEC_CONTEXT_TOOL = Tool.builder("mh_wait_exec_context",
                    objectSchema(
                            Map.of(
                                    "execContextId", Map.of("type", "integer", "description", "Numeric id of the ExecContext"),
                                    "until", Map.of("type", "string",
                                            "enum", List.of("TERMINAL", "ANY_ERROR", "STATE_CHANGED"),
                                            "description", "TERMINAL - the ExecContext is FINISHED, ERROR, STOPPED or DOESNT_EXIST; "
                                                    + "ANY_ERROR - a Task is in ERROR (ERROR_WITH_RECOVERY doesn't count, such a Task "
                                                    + "is re-run); STATE_CHANGED - anything changed since sinceVersion"),
                                    "sinceVersion", Map.of("type", "string",
                                            "description", "Optional. The version a previous call returned, for STATE_CHANGED. "
                                                    + "Without it STATE_CHANGED returns at once, with the current version"),
                                    "maxSeconds", Map.of("type", "integer",
                                            "description", "Optional, default " + DEFAULT_WAIT_SECONDS + ", at most " + MAX_WAIT_SECONDS
                                                    + ". The longest this one call waits")),
                            List.of("execContextId", "until")))
            .title("Wait for an ExecContext")
            .description("Long-poll an ExecContext: returns when the condition in 'until' holds, when the ExecContext is in a "
                    + "terminal state (FINISHED, ERROR, STOPPED, DOESNT_EXIST - nothing more will change, whatever was asked), "
                    + "or after maxSeconds, whichever comes first. Use it instead of calling mh_get_exec_context_info in a "
                    + "loop: the waiting happens inside the Dispatcher. Returns met / terminal / timedOut, stateName, a "
                    + "version, the number of Tasks per state and up to " + ExecContextWaitUtils.MAX_ERROR_TASK_IDS
                    + " ids of Tasks in ERROR (details: mh_get_task_info). To wait longer than one call allows, call again; "
                    + "for STATE_CHANGED pass the returned version as sinceVersion - a change landing between two calls is "
                    + "reported by the next one, not lost.")
            .build();

    public record WaitExecContextDto(
            Long execContextId,
            String until,
            boolean met,
            boolean terminal,
            boolean timedOut,
            String stateName,
            String version,
            long waitedMillis,
            Map<String, Integer> taskStateCounts,
            List<Long> firstErrorTaskIds
    ) {}

    private CallToolResult handleWaitExecContext(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long execContextId = getRequiredLong(arguments, "execContextId");
        final ExecContextWaitUtils.Until until = getRequiredUntil(arguments, "until");
        final String sinceVersion = blankToNull(optionalString(arguments, "sinceVersion"));
        final Integer maxSecondsArg = getOptionalInt(arguments, "maxSeconds");
        final int maxSeconds = maxSecondsArg == null ? DEFAULT_WAIT_SECONDS : maxSecondsArg;
        if (maxSeconds < 1 || maxSeconds > MAX_WAIT_SECONDS) {
            throw new IllegalArgumentException("01.260.780 Parameter 'maxSeconds' must be 1.." + MAX_WAIT_SECONDS + ", was: " + maxSeconds);
        }
        log.info("01.260.760 MCP waitExecContext(execContextId={}, until={}, sinceVersion={}, maxSeconds={})",
                execContextId, until, sinceVersion, maxSeconds);
        if (execContextCache.findById(execContextId, true) == null) {
            return errorResult("ExecContext #" + execContextId + " not found");
        }
        final ExecContextWaitUtils.WaitResult r = ExecContextWaitUtils.await(
                until, sinceVersion, maxSeconds * 1000L, WAIT_POLL_MILLIS,
                () -> probeExecContext(execContextId),
                // 076-ANALYSIS-SEGMENT-READS § 4.1: the task-state records only. Was: segmentReadService.snapshot(execContextId).states()
                () -> segmentReadService.states(execContextId),
                System::currentTimeMillis,
                MhMcpToolDefinitions::sleepWhileWaiting);
        return toCallToolResult(new WaitExecContextDto(execContextId, until.name(), r.met(), r.terminal(), r.timedOut(),
                r.stateName(), r.version(), r.waitedMillis(), r.taskStateCounts(), r.firstErrorTaskIds()));
    }

    /** The cheap probe: the cached ExecContext's state and the segments' change version - no segment is loaded. */
    private ExecContextWaitUtils.@Nullable Probe probeExecContext(Long execContextId) {
        final ExecContextImpl ec = execContextCache.findById(execContextId, true);
        return ec == null ? null : new ExecContextWaitUtils.Probe(
                EnumsApi.ExecContextState.toState(ec.state), segmentReadService.changeVersion(execContextId));
    }

    private static void sleepWhileWaiting(long millis) {
        try {
            Thread.sleep(millis);
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("01.260.800 Waiting for the ExecContext was interrupted", e);
        }
    }

    /**
     * Rejected by name rather than defaulted, on the grounds {@link #getRequiredMode} gives: each value waits for
     * something different, and a guessed one would answer a question the caller didn't ask.
     */
    private static ExecContextWaitUtils.Until getRequiredUntil(Map<String, Object> arguments, String key) {
        final String value = getRequiredString(arguments, key);
        for (ExecContextWaitUtils.Until until : ExecContextWaitUtils.Until.values()) {
            if (until.name().equalsIgnoreCase(value)) {
                return until;
            }
        }
        throw new IllegalArgumentException("01.260.790 Parameter '" + key + "' must be one of "
                + Stream.of(ExecContextWaitUtils.Until.values()).map(Enum::name).toList() + ", was: " + value);
    }

    // ==================== Schedules: SourceCodes started by a clock ====================

    private static final int DEFAULT_RUNS = 10;
    private static final int MAX_RUNS = 100;

    private static final Tool LIST_SCHEDULES_TOOL = Tool.builder("mh_list_schedules", objectSchema(Map.of(), List.of()))
            .title("List schedules")
            .description("The schedules of your company - each starts a SourceCode at given times - with their state, whether they "
                    + "fire once or repeat, the next time and the last run. onHold = true: nothing is launched in this "
                    + "installation until mh_hold_schedules releases it. lastTickOn: the clock ticks every minute, so a time "
                    + "older than some minutes means that nothing fires.")
            .build();

    private CallToolResult handleListSchedules(McpSyncServerExchange exchange, CallToolRequest request) {
        final UserContext context = userContextOf(exchange);
        log.info("01.260.820 MCP listSchedules(companyId={})", context.getCompanyId());
        return toCallToolResult(MhMcpScheduleUtils.toDto(scheduleService.getSchedules(scheduleTickService.lastTickOn(), context)));
    }

    private static final Tool GET_SCHEDULE_TOOL = Tool.builder("mh_get_schedule",
                    objectSchema(
                            Map.of(
                                    "scheduleId", Map.of("type", "integer", "description", "Numeric id of the schedule, see mh_list_schedules"),
                                    "maxRuns", Map.of("type", "integer",
                                            "description", "Optional, default " + DEFAULT_RUNS + ", at most " + MAX_RUNS + ". How many of the newest runs to return")),
                            List.of("scheduleId")))
            .title("Get a schedule")
            .description("One schedule: its definition, the next times and its newest runs. The states of a run: CLAIMED - waits for "
                    + "its launch (a failed launch is tried again after 1, 5 and 15 minutes, see errors); LAUNCHED - its ExecContext "
                    + "is going, wait for it with mh_wait_exec_context; FINISHED; FINISHED_WITH_ERRORS - the ExecContext or a Task "
                    + "of it ended in ERROR; LAUNCH_FAILED; SKIPPED - activeExecContextIds held the places (a STOPPED ExecContext "
                    + "holds one too); MISSED - it came too late; CANCELLED - the schedule was disabled before the launch; "
                    + "EXEC_CONTEXT_DELETED.")
            .build();

    private CallToolResult handleGetSchedule(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long scheduleId = getRequiredLong(arguments, "scheduleId");
        final Integer maxRunsArg = getOptionalInt(arguments, "maxRuns");
        final int maxRuns = maxRunsArg == null ? DEFAULT_RUNS : maxRunsArg;
        if (maxRuns < 1 || maxRuns > MAX_RUNS) {
            return errorResult("01.260.840 Parameter 'maxRuns' must be 1.." + MAX_RUNS + ", was: " + maxRuns);
        }
        final UserContext context = userContextOf(exchange);
        log.info("01.260.830 MCP getSchedule({}, maxRuns={})", scheduleId, maxRuns);
        final ScheduleData.ScheduleResult result = scheduleService.getSchedule(scheduleId, context);
        if (result.isErrorMessages()) {
            return errorResult(result.getErrorMessagesAsStr());
        }
        return toCallToolResult(MhMcpScheduleUtils.toDto(
                result, scheduleService.getRuns(scheduleId, PageRequest.of(0, maxRuns), context).runs.getContent()));
    }

    private static final Tool UPSERT_SCHEDULE_TOOL = Tool.builder("mh_upsert_schedule",
                    objectSchema(
                            Map.ofEntries(
                                    Map.entry("name", Map.of("type", "string",
                                            "description", "Name of the schedule, unique in your company. An existing schedule with this name is replaced")),
                                    Map.entry("sourceCodeUid", Map.of("type", "string", "description", "Uid of the SourceCode to start, see mh_list_source_codes")),
                                    Map.entry("kind", Map.of("type", "string",
                                            "enum", List.of("ONCE", "CRON", "INTERVAL", "AFTER_END"),
                                            "description", "❗ ONCE - one run at startAt, then never again. The other three REPEAT until somebody "
                                                    + "disables the schedule: CRON - at the times of the cron expression; INTERVAL - every everyMinutes, "
                                                    + "counted from startAt; AFTER_END - everyMinutes after the end of the previous run")),
                                    Map.entry("timeZone", Map.of("type", "string",
                                            "description", "IANA name, e.g. America/Los_Angeles. The cron expression, startAt and endAt are local times of this zone")),
                                    Map.entry("startAt", Map.of("type", "string",
                                            "description", "Local date and time without an offset, a whole minute: 2026-12-22T09:00. ONCE: required, the time of the run. "
                                                    + "The others: optional, not earlier than that")),
                                    Map.entry("cron", Map.of("type", "string",
                                            "description", "CRON only. Five fields - minute, hour, day of month, month, day of week: '0 9 * * MON-FRI'")),
                                    Map.entry("everyMinutes", Map.of("type", "integer", "description", "INTERVAL and AFTER_END only, 1 or more")),
                                    Map.entry("endAt", Map.of("type", "string", "description", "Optional, not for ONCE. No run later than this local date and time")),
                                    Map.entry("inputs", Map.of("type", "object",
                                            "additionalProperties", Map.of("type", List.of("string", "null")),
                                            "description", "Values for the input variables which the SourceCode declares, name -> value, the same for every run. Every declared "
                                                    + "input must be here or in fireValues; a JSON null is 'no value', only for an input declared with '?'. "
                                                    + "❗ production = \"true\" makes EVERY run a production run")),
                                    Map.entry("fireValues", Map.of("type", "object",
                                            "additionalProperties", Map.of("type", "string", "enum", List.of("SCHEDULED_ON", "FIRED_ON", "RUN_ID")),
                                            "description", "Optional. Inputs whose value is known only at a run, name -> SCHEDULED_ON (the time of the occurrence, "
                                                    + "UTC: 2026-12-22T17:00:00Z), FIRED_ON (the time of the launch) or RUN_ID")),
                                    Map.entry("uidMatch", Map.of("type", "string", "enum", List.of("EXACT", "PREFIX"),
                                            "description", "Default EXACT. PREFIX - the one SourceCode, not archived, whose uid starts with sourceCodeUid, so a new version is taken over")),
                                    Map.entry("instances", Map.of("type", "integer",
                                            "description", "Default 1. How many ExecContexts of the SourceCode may be active, whoever started them; STARTED and STOPPED are active. "
                                                    + "An occurrence which finds no place is skipped for good")),
                                    Map.entry("missed", Map.of("type", "string", "enum", List.of("FIRE_ONCE", "DROP"),
                                            "description", "Default FIRE_ONCE - one late run for all times missed while the Dispatcher was down or on hold. "
                                                    + "DROP - none, when the time is over by more than missedGraceSeconds")),
                                    Map.entry("missedGraceSeconds", Map.of("type", "integer", "description", "Default 120, for DROP")),
                                    Map.entry("disableAfterFailures", Map.of("type", "integer",
                                            "description", "Default 5. The schedule disables itself after so many failed runs in a row, 0 - never")),
                                    Map.entry("keepRuns", Map.of("type", "integer",
                                            "description", "Default 0 - ExecContexts of the runs are never deleted. N - only the newest N finished runs keep theirs")),
                                    Map.entry("desc", Map.of("type", "string", "description", "Optional. What the schedule is for")),
                                    Map.entry("enabled", Map.of("type", "boolean",
                                            "description", "Default true, for a new schedule. A save never enables an existing one; false disables it"))),
                            List.of("name", "sourceCodeUid", "kind", "timeZone")))
            .title("Create or replace a schedule")
            .description("❗ Choose first: ONE run at a given time is kind ONCE. CRON, INTERVAL and AFTER_END REPEAT until somebody "
                    + "disables the schedule - don't make a repeating schedule where one run was asked for. "
                    + "The schedule starts a SourceCode as mh_create_exec_context_with_variables does, at given times. It is found by "
                    + "name in your company and replaced as a whole: what you leave out gets its default. "
                    + "A schedule whose input 'production' is \"true\" is saved DISABLED when it is new, or has just become one, "
                    + "whatever 'enabled' says; mh_schedule_target_state enables it. The answer begins with 'fires once at ...' or "
                    + "'REPEATS: ...' and the next times - check that it is what was meant. A run is found with mh_get_schedule, "
                    + "and its ExecContext is waited for with mh_wait_exec_context.")
            .build();

    private CallToolResult handleUpsertSchedule(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final String name = getRequiredString(arguments, "name");
        final String sourceCodeUid = getRequiredString(arguments, "sourceCodeUid");
        final ScheduleEnums.CadenceKind kind = getRequiredEnum(arguments, "kind", ScheduleEnums.CadenceKind.class);
        final String timeZone = getRequiredString(arguments, "timeZone");
        final UserContext context = userContextOf(exchange);
        log.info("01.260.850 MCP upsertSchedule(companyId={}, name={}, sourceCodeUid={}, kind={})", context.getCompanyId(), name, sourceCodeUid, kind);

        final ScheduleData.ScheduleResult result = scheduleService.save(new ScheduleData.SaveRequest(
                null, name, sourceCodeUid,
                orElse(getOptionalEnum(arguments, "uidMatch", ScheduleEnums.UidMatch.class), ScheduleEnums.UidMatch.EXACT),
                new ScheduleData.CadenceRequest(
                        kind, timeZone, blankToNull(optionalString(arguments, "cron")), getOptionalInt(arguments, "everyMinutes"),
                        getOptionalLocalDateTime(arguments, "startAt"), getOptionalLocalDateTime(arguments, "endAt")),
                toInputValues(arguments.get("inputs"), arguments.get("fireValues")),
                orElse(getOptionalInt(arguments, "instances"), 1),
                orElse(getOptionalEnum(arguments, "missed", ScheduleEnums.Missed.class), ScheduleEnums.Missed.FIRE_ONCE),
                orElse(getOptionalInt(arguments, "missedGraceSeconds"), 120),
                orElse(getOptionalInt(arguments, "disableAfterFailures"), 5),
                orElse(getOptionalInt(arguments, "keepRuns"), 0),
                blankToNull(optionalString(arguments, "desc")),
                arguments.get("enabled") == null || getRequiredBoolean(arguments, "enabled")), context);

        return result.isErrorMessages()
                ? errorResult("The schedule wasn't saved:\n" + String.join("\n", result.getErrorMessagesAsList()))
                : CallToolResult.builder()
                        .addTextContent(MhMcpScheduleUtils.summary(result) + "\n" + toJson(MhMcpScheduleUtils.toDto(result, List.of())))
                        .isError(false)
                        .build();
    }

    /** A JSON null is an explicit "no value". */
    private static Map<String, ScheduleParams.InputValue> toInputValues(@Nullable Object inputs, @Nullable Object fireValues) {
        final Map<String, ScheduleParams.InputValue> values = new LinkedHashMap<>();
        asMap(inputs, "inputs").forEach((name, value) ->
                values.put(name.toString(), new ScheduleParams.InputValue(value == null ? null : value.toString(), null)));
        asMap(fireValues, "fireValues").forEach((name, value) -> {
            final ScheduleEnums.FireValue fireValue = toEnum("fireValues." + name, String.valueOf(value), ScheduleEnums.FireValue.class);
            if (values.put(name.toString(), new ScheduleParams.InputValue(null, fireValue)) != null) {
                throw new IllegalArgumentException("01.260.860 the input '" + name + "' is given twice, in 'inputs' and in 'fireValues'");
            }
        });
        return values;
    }

    private static Map<?, ?> asMap(@Nullable Object value, String key) {
        if (value == null) {
            return Map.of();
        }
        if (value instanceof Map<?, ?> map) {
            return map;
        }
        throw new IllegalArgumentException("01.260.870 Parameter '" + key + "' must be an object of name -> value, was: " + value);
    }

    private static final Tool SCHEDULE_TARGET_STATE_TOOL = Tool.builder("mh_schedule_target_state",
                    objectSchema(
                            Map.of(
                                    "scheduleId", Map.of("type", "integer", "description", "Numeric id of the schedule, see mh_list_schedules"),
                                    "state", Map.of("type", "string", "enum", List.of("ENABLED", "DISABLED"), "description", "ENABLED or DISABLED")),
                            List.of("scheduleId", "state")))
            .title("Enable or disable a schedule")
            .description("ENABLED - the next time is counted from now, what came due while the schedule was disabled isn't launched; a ONCE "
                    + "whose time has passed is refused - give it a new time with mh_upsert_schedule, or use mh_run_schedule_now. "
                    + "❗ Enabling a schedule with production = true starts production runs. "
                    + "DISABLED - nothing fires, a run which waits for its launch is cancelled, an ExecContext which is going goes on.")
            .build();

    private CallToolResult handleScheduleTargetState(McpSyncServerExchange exchange, CallToolRequest request) {
        final Map<String, Object> arguments = request.arguments();
        final Long scheduleId = getRequiredLong(arguments, "scheduleId");
        final ScheduleEnums.State state = getRequiredEnum(arguments, "state", ScheduleEnums.State.class);
        final UserContext context = userContextOf(exchange);
        log.info("01.260.880 MCP scheduleTargetState({}, {})", scheduleId, state);
        final OperationStatusRest status = scheduleService.targetState(scheduleId, state, context);
        if (status.isErrorMessages()) {
            return errorResult(status.getErrorMessagesAsStr());
        }
        final ScheduleData.ScheduleResult result = scheduleService.getSchedule(scheduleId, context);
        return result.isErrorMessages() ? errorResult(result.getErrorMessagesAsStr()) : toCallToolResult(MhMcpScheduleUtils.toDto(result.schedule));
    }

    public record RunScheduleNowDto(Long scheduleId, Long runId, String next) {}

    private static final Tool RUN_SCHEDULE_NOW_TOOL = Tool.builder("mh_run_schedule_now",
                    objectSchema(
                            Map.of("scheduleId", Map.of("type", "integer", "description", "Numeric id of the schedule, see mh_list_schedules")),
                            List.of("scheduleId")))
            .title("Run a schedule now")
            .description("One run at once, also of a DISABLED schedule. Neither its state nor its next time changes: a ONCE which hasn't fired "
                    + "yet still fires at its time. Refused when the limit of active ExecContexts is reached - the answer names them - and "
                    + "while the schedules are on hold.")
            .build();

    private CallToolResult handleRunScheduleNow(McpSyncServerExchange exchange, CallToolRequest request) {
        final Long scheduleId = getRequiredLong(request.arguments(), "scheduleId");
        final UserContext context = userContextOf(exchange);
        log.info("01.260.890 MCP runScheduleNow({})", scheduleId);
        final ScheduleData.RunResult result = scheduleService.runNow(scheduleId, context);
        if (result.runId == null) {
            return errorResult(result.getErrorMessagesAsStr());
        }
        return toCallToolResult(new RunScheduleNowDto(scheduleId, result.runId,
                "mh_get_schedule shows the run and, once it is LAUNCHED, its execContextId for mh_wait_exec_context"));
    }

    private static final Tool DELETE_SCHEDULE_TOOL = Tool.builder("mh_delete_schedule",
                    objectSchema(
                            Map.of("scheduleId", Map.of("type", "integer", "description", "Numeric id of the schedule, see mh_list_schedules")),
                            List.of("scheduleId")))
            .title("Delete a schedule")
            .description("Deletes a schedule and the records of its runs; there is no undo. The ExecContexts which it started stay. "
                    + "To stop it for a while use mh_schedule_target_state.")
            .build();

    private CallToolResult handleDeleteSchedule(McpSyncServerExchange exchange, CallToolRequest request) {
        final Long scheduleId = getRequiredLong(request.arguments(), "scheduleId");
        final UserContext context = userContextOf(exchange);
        log.info("01.260.900 MCP deleteSchedule({})", scheduleId);
        final OperationStatusRest status = scheduleService.delete(scheduleId, context);
        return status.isErrorMessages() ? errorResult(status.getErrorMessagesAsStr()) : toCallToolResult(Map.of("deleted", scheduleId));
    }

    private static final Tool HOLD_SCHEDULES_TOOL = Tool.builder("mh_hold_schedules",
                    objectSchema(
                            Map.of("hold", Map.of("type", "boolean", "description", "true - nothing is launched any more; false - release")),
                            List.of("hold")))
            .title("Hold or release all schedules")
            .description("❗ About the whole installation, every company included; meant for a redeploy. While the hold is on no schedule "
                    + "launches anything and mh_run_schedule_now is refused; ExecContexts which are going go on. After the release "
                    + "every schedule which was due follows its rule for missed times. The hold survives a restart of the Dispatcher.")
            .build();

    private CallToolResult handleHoldSchedules(McpSyncServerExchange exchange, CallToolRequest request) {
        final boolean hold = getRequiredBoolean(request.arguments(), "hold");
        log.info("01.260.910 MCP holdSchedules({}), accountId={}", hold, userContextOf(exchange).getAccountId());
        scheduleService.setOnHold(hold);
        return toCallToolResult(Map.of("onHold", scheduleService.isOnHold()));
    }

    // ==================== Utility methods ====================

    private static <T> T orElse(@Nullable T value, T defaultValue) {
        return value == null ? defaultValue : value;
    }

    private static <E extends Enum<E>> E toEnum(String key, String value, Class<E> type) {
        return Stream.of(type.getEnumConstants())
                .filter(e -> e.name().equalsIgnoreCase(value.strip()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "01.260.920 Parameter '" + key + "' must be one of " + List.of(type.getEnumConstants()) + ", was: " + value));
    }

    private static <E extends Enum<E>> E getRequiredEnum(Map<String, Object> arguments, String key, Class<E> type) {
        return toEnum(key, getRequiredString(arguments, key), type);
    }

    private static <E extends Enum<E>> @Nullable E getOptionalEnum(Map<String, Object> arguments, String key, Class<E> type) {
        final Object value = arguments.get(key);
        return value == null ? null : toEnum(key, value.toString(), type);
    }

    private static @Nullable LocalDateTime getOptionalLocalDateTime(Map<String, Object> arguments, String key) {
        final Object value = arguments.get(key);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.toString().strip());
        }
        catch (DateTimeParseException e) {
            throw new IllegalArgumentException("01.260.930 Parameter '" + key + "' must be a local date and time without a zone or an offset, "
                    + "like 2026-12-22T09:00, was: " + value);
        }
    }

    private static String getRequiredString(Map<String, Object> arguments, String key) {
        Object value = arguments.get(key);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException("Required parameter '" + key + "' is missing or blank");
        }
        return value.toString().strip();
    }

    private static Long getRequiredLong(Map<String, Object> arguments, String key) {
        Object value = arguments.get(key);
        if (value == null) {
            throw new IllegalArgumentException("Required parameter '" + key + "' is missing");
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        return Long.parseLong(value.toString());
    }

    @Nullable
    private static Integer getOptionalInt(Map<String, Object> arguments, String key) {
        Object value = arguments.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.intValue();
        }
        return Integer.parseInt(value.toString());
    }

    @Nullable
    private static Long getOptionalLong(Map<String, Object> arguments, String key) {
        Object value = arguments.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        return Long.parseLong(value.toString().strip());
    }

    /** An array of strings; a single string counts as a list of one. Blank entries are dropped. */
    @Nullable
    private static List<String> optionalStringList(Map<String, Object> arguments, String key) {
        final Object value = arguments.get(key);
        if (value == null) {
            return null;
        }
        final Stream<?> items = value instanceof Collection<?> c ? c.stream() : Stream.of(value);
        return items.filter(o -> o != null && !o.toString().isBlank()).map(o -> o.toString().strip()).toList();
    }

    @Nullable
    private static String blankToNull(@Nullable String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    /**
     * \u2757 Deliberately NOT {@code Boolean.parseBoolean}, which answers false to everything that is not
     * the word "true" - a typo would silently become "read the non-synthetic table" and the caller
     * would get a real record from the wrong place. An unrecognized value is rejected by name instead.
     *
     * <p>❗ SCOPE - this rule does NOT govern {@code production}, and without saying so the file holds
     * two opposite ❗ rules for reading a flag with nothing stating which applies where. Strict
     * rejection is right when the two values name two different DESTRUCTIVE outcomes, so there is no
     * safe side to guess onto: {@code mode} in {@link #getRequiredMode}, where a wrong guess overwrites
     * a body MH keeps no history of.
     *
     * <p>{@code production} is the opposite shape and is read by {@link #syntheticFromProduction},
     * one-sidedly and on purpose: only an exact {@code true} selects MH_META_STORAGE, while absence,
     * {@code false}, an upper-cased {@code "TRUE"} and every typo alike mean a development run - none
     * of them rejected. ❗ That is the rule in force, NOT this method's strictness having been dropped
     * on the way there. A record in the synthetic table costs one re-run and a record in
     * MH_META_STORAGE cannot be un-written at all, so a safe side does exist, and an ambiguous request
     * belongs on it rather than coming back as an error the caller has to handle.
     *
     * <p>⚠️ No caller at present - the meta storage tools were moved onto {@code production}. Kept for
     * the rule above, which {@link #getRequiredMode} cites.
     */
    private static boolean getRequiredBoolean(Map<String, Object> arguments, String key) {
        Object value = arguments.get(key);
        if (value == null) {
            throw new IllegalArgumentException("Required parameter '" + key + "' is missing");
        }
        if (value instanceof Boolean b) {
            return b;
        }
        final String s = value.toString().strip();
        if ("true".equalsIgnoreCase(s)) {
            return true;
        }
        if ("false".equalsIgnoreCase(s)) {
            return false;
        }
        throw new IllegalArgumentException("Parameter '" + key + "' must be a boolean, was: " + value);
    }

    /**
     * ❗ Deliberately NOT {@link #getRequiredString}, which strips. A body is opaque - MH never parses
     * it, so it has no way to know that trimming is safe, and for a YAML document or a hashed payload
     * it is not: the trailing newline is part of what the caller sent and part of what it will compare
     * against later. A non-String is rejected by name rather than run through {@code toString()},
     * because a number arriving in this position is a caller bug rather than a body.
     */
    private static String getRequiredOpaqueString(Map<String, Object> arguments, String key) {
        final Object value = arguments.get(key);
        if (value == null) {
            throw new IllegalArgumentException("Required parameter '" + key + "' is missing");
        }
        if (!(value instanceof String s)) {
            throw new IllegalArgumentException(
                    "Parameter '" + key + "' must be a string, was: " + value.getClass().getSimpleName());
        }
        return s;
    }

    /**
     * ❗ An unrecognized mode is rejected rather than defaulted, on the same grounds as
     * {@link #getRequiredBoolean}: each value names a different expectation about the record already
     * there, and the permissive one destroys a body MH keeps no history of. Matching is
     * {@code equalsIgnoreCase} rather than an upper-casing comparison so no locale gets a say.
     */
    private static String getRequiredMode(Map<String, Object> arguments, String key) {
        final String value = getRequiredString(arguments, key);
        for (String mode : WRITE_MODES) {
            if (mode.equalsIgnoreCase(value)) {
                return mode;
            }
        }
        throw new IllegalArgumentException(
                "Parameter '" + key + "' must be one of " + String.join(", ", WRITE_MODES) + ", was: " + value);
    }

    private static Map<String, Object> objectSchema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new HashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", required);
        schema.put("additionalProperties", false);
        return schema;
    }

    private String toJson(Object result) {
        return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(result);
    }

    private CallToolResult toCallToolResult(Object result) {
        try {
            String json = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(result);
            return CallToolResult.builder()
                    .addTextContent(json)
                    .isError(false)
                    .build();
        }
        catch (JacksonException e) {
            log.error("260.240 Error serializing tool result", e);
            return CallToolResult.builder()
                    .addTextContent("Error: " + e.getMessage())
                    .isError(true)
                    .build();
        }
    }

    private static CallToolResult errorResult(String message) {
        return CallToolResult.builder()
                .addTextContent(message)
                .isError(true)
                .build();
    }
}
