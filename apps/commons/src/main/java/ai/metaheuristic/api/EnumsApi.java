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

package ai.metaheuristic.api;

import ai.metaheuristic.commons.S;
import ai.metaheuristic.commons.utils.StrUtils;
import lombok.ToString;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.time.Duration;

public class EnumsApi {

    public enum SkipPolicy {
        // propagate SKIPPED state in current taskContext and in all children
        normal,
        // propagate SKIPPED state in children only
        children,
        // only to the first child or to children if subProcess is about dynamic parallel execution
        next_only
    }

    public enum BundleItemType { function, sourceCode, auth, api }

    public enum BatchMappingKey {id, name }

    public enum SourceCodeLang { yaml, python, mhsc;

        public static @Nullable SourceCodeLang getLangFromExt(@Nullable String ext) {
            if (ext==null) {
                return null;
            }
            return switch(ext) {
                case ".yaml", ".yml" -> yaml;
                case ".mhsc" -> mhsc;
                default -> null;
            };
        }

        public static @Nullable SourceCodeLang getLangFromPath(Path path) {
            String ext = StrUtils.getExtension(path.getFileName().toString());
            EnumsApi.SourceCodeLang lang = EnumsApi.SourceCodeLang.getLangFromExt(ext);
            return lang;
        }
    }

    public enum SourceCodeType { not_exist, common, experiment, batch }

    public enum SourceCodeSubProcessLogic {
        // tasks will be evaluated in parallel order
        and,
        // tasks will be evaluated in parallel order with stop processing on first successful
        // not implemented yet
        or,
        // tasks will be evaluated in sequence order
        sequential
    }

    public enum VariableContext {
        // this variable is global
        global,
        // this variable is local
        local,
        // this variable is an array of other variables, local and global
        array
    }

    public enum FunctionExecContext { external, internal, long_running }

    // defines meaning in field value in SourceCodeParamsYaml.FunctionDefForSourceCode.code
    public enum FunctionRefType {
        //  reference to function is by code
        code,
        // reference to function is by type
        type
    }

    /**
     * local - all assets are managed locally<br/>
     * source - this dispatcher is source for all assets<br/>
     * replicated - all assets on this dispatcher are replicated from source dispatcher
     */
    public enum DispatcherAssetMode {local, source, replicated}

    public enum Fitting {

        UNKNOWN, UNDERFITTING, NORMAL, OVERFITTING;

        public static Fitting of(String s) {
            if (S.b(s)) {
                throw new IllegalStateException("Unknown Fitting enum: " + s);
            }
            return valueOf(s);
        }
    }

    public enum OS { unknown, any, windows, linux, macos }

    /**
     * OS + CPU architecture, named with the golang GOOS_GOARCH convention so the enum
     * constant doubles as the per-OS key in a Function's 'targets' map (e.g. linux_amd64).
     * detect() resolves the current JVM's os.name/os.arch into one of these constants.
     */
    public enum OsArch {
        linux_amd64(OS.linux, "amd64"),
        linux_arm64(OS.linux, "arm64"),
        windows_amd64(OS.windows, "amd64"),
        windows_arm64(OS.windows, "arm64"),
        darwin_amd64(OS.macos, "amd64"),
        darwin_arm64(OS.macos, "arm64");

        public final OS os;
        public final String arch;

        OsArch(OS os, String arch) {
            this.os = os;
            this.arch = arch;
        }

        public String key() {
            return name();
        }

        @Nullable
        public static OsArch fromKey(@Nullable String key) {
            if (key==null) {
                return null;
            }
            for (OsArch v : values()) {
                if (v.name().equals(key)) {
                    return v;
                }
            }
            return null;
        }

        public static OsArch normalize(String osName, String osArch) {
            final String n = osName.toLowerCase();
            final OS os;
            // mac/darwin MUST be checked before windows: "darwin" contains the substring "win"
            if (n.contains("mac") || n.contains("darwin")) {
                os = OS.macos;
            }
            else if (n.contains("win")) {
                os = OS.windows;
            }
            else if (n.contains("nux") || n.contains("nix") || n.contains("aix")) {
                os = OS.linux;
            }
            else {
                os = OS.unknown;
            }

            final String a = osArch.toLowerCase();
            final String arch;
            if (a.equals("amd64") || a.equals("x86_64") || a.equals("x64")) {
                arch = "amd64";
            }
            else if (a.equals("aarch64") || a.equals("arm64")) {
                arch = "arm64";
            }
            else {
                arch = a;
            }

            for (OsArch v : values()) {
                if (v.os==os && v.arch.equals(arch)) {
                    return v;
                }
            }
            throw new IllegalStateException("Unsupported OS/arch combination: os.name='" + osName + "', os.arch='" + osArch + "'");
        }

        public static OsArch detect() {
            return normalize(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
        }
    }

    @ToString
    public enum DataSourcing {
        // data will be downloaded from dispatcher
        dispatcher(1),
        // data already has been deployed locally at processor
        disk(2),
        // data will be downloaded from git
        git(3),
        // data will be provided via inline as metadata
        inline(4);

        public final int value;

        DataSourcing(int value) {
            this.value = value;
        }

        @SuppressWarnings({"Duplicates", "DuplicateBranchesInSwitch"})
        public static DataSourcing to(int value) {
            return switch (value) {
                case 1 -> dispatcher;
                case 2 -> disk;
                case 3 -> git;
                case 4 -> inline;
                default -> dispatcher;
            };
        }

        public static String from(int value) {
            //noinspection unused
            DataSourcing state = to(value);
            return state.toString();
        }
    }

    @ToString
    public enum FunctionSourcing {
        // function will be downloaded from dispatcher
        dispatcher(1),

        // function already has been deployed locally at processor
        // processor(2), --> not used anymore. function.yaml must be re-written according with bundle structure

        // function will be downloaded from git
        git(3);

        public final int value;

        FunctionSourcing(int value) {
            this.value = value;
        }

        @SuppressWarnings("Duplicates")
        public static FunctionSourcing to(int value) {
            return switch (value) {
                case 1 -> dispatcher;
                case 2 -> throw new IllegalStateException("not used anymore.");
                case 3 -> git;
                default -> dispatcher;
            };
        }

        public static String from(int value) {
            //noinspection unused
            FunctionSourcing state = to(value);
            return state.toString();
        }

    }

    /**
     * Defines what a Processor deletes after a Task, which used this Function, was completed and delivered.
     * This is a Processor-side only option, there isn't any business logic for it at Dispatcher side.
     *
     * ALL    - the whole dir of Task is deleted, i.e. exactly the same behaviour as SourceCode's 'clean' option.
     * ASSETS - only the 'asset' sub-dir of Task's dir is deleted. It exists only when
     *          FunctionConfigYaml.function.assetDir isn't null, the rest of Task's dir is left as is.
     */
    /**
     * What a durable admission block covers.
     *
     * <p>Lives here rather than with the dispatcher's own enums because a Function descriptor declares
     * it, and descriptors are read on both sides.
     *
     * <p>There is deliberately no {@code core}: cores are virtual parts of one Processor running inside
     * the same JVM, so blocking a single core is not a meaningful unit — the Processor is.
     *
     * <p>{@code global} and {@code company} are dispatcher-only; {@code api}, {@code function} and
     * {@code processor} may also be declared by a Function descriptor.
     */
    public enum GateScope { global, company, api, function, processor }

    /** What a {@link CleaningPolicy} deletes in the dir of a Task on the Processor side */
    public enum CleaningTarget { TASK_DIR, ASSET_DIR }

    /**
     * Processor-side cleaning of the dir of a Task, declared by a Function as a comma-separated list, e.g.
     * {@code cleaningPolicy: ASSETS, FULL_AFTER_ONE_WEEK}. A policy is applied once the Task is done (delivered
     * and completed) and its timeout since the Task's finishedOn has passed; Duration.ZERO - immediately.
     * ALL - the whole dir of the Task, exactly the same as SourceCode's 'clean' option;
     * ASSETS - only the 'asset' sub-dir of the Task's dir;
     * FULL_AFTER_ONE_WEEK - the whole dir of the Task, as ALL, one week after the Task was finished.
     */
    public enum CleaningPolicy {
        ALL(CleaningTarget.TASK_DIR, Duration.ZERO),
        ASSETS(CleaningTarget.ASSET_DIR, Duration.ZERO),
        FULL_AFTER_ONE_WEEK(CleaningTarget.TASK_DIR, Duration.ofDays(7));

        public final CleaningTarget target;
        // since the Task's finishedOn
        public final Duration timeout;

        CleaningPolicy(CleaningTarget target, Duration timeout) {
            this.target = target;
            this.timeout = timeout;
        }
    }

    public enum SourceCodeValidateStatus { OK, NOT_VERIFIED_YET,
        SOURCE_CODE_NOT_FOUND_ERROR,
        EXEC_CONTEXT_NOT_FOUND_ERROR,
        YAML_PARSING_ERROR,
        ALREADY_PRODUCED_ERROR,
        NOT_VALIDATED_YET_ERROR,
        SOURCE_CODE_UID_EMPTY_ERROR,
        SOURCE_CODE_RECURSION_ERROR,
        SOURCE_CODE_PARAMS_EMPTY_ERROR,
        EXEC_CONTEXT_DOESNT_EXIST_ERROR,
        NO_ANY_PROCESSES_ERROR,
        INPUT_TYPE_EMPTY_ERROR,
        OUTPUT_VARIABLE_NOT_DEFINED_ERROR,
        INPUT_VARIABLE_NOT_DEFINED_ERROR,
        INPUT_VARIABLES_COUNT_MISMATCH_ERROR,
        OUTPUT_VARIABLES_COUNT_MISMATCH_ERROR,
        SOURCE_OF_VARIABLE_NOT_FOUND_ERROR,
        NOT_ENOUGH_FOR_PARALLEL_EXEC_ERROR,
        FUNCTION_NOT_DEFINED_ERROR,
        PROCESS_CODE_NOT_UNIQUE_ERROR,
        PROCESS_PARAMS_EMPTY_ERROR,
        FUNCTION_ALREADY_PROVIDED_BY_EXPERIMENT_ERROR,
        PROCESS_CODE_NOT_FOUND_ERROR,
        TOO_MANY_FUNCTION_CODES_ERROR,
        INPUT_CODE_NOT_SPECIFIED_ERROR,
        FUNCTION_NOT_FOUND_ERROR,
        FUNCTION_REF_TYPE_EMPTY_ERROR,
        FUNCTION_WITH_SUCH_TYPE_DOESNT_EXIST_ERROR,
        FITTING_FUNCTION_NOT_FOUND_ERROR,
        VERSION_OF_FUNCTION_IS_TOO_LOW_ERROR,
        EXPERIMENT_NOT_FOUND_ERROR,
        EXPERIMENT_ALREADY_STARTED_ERROR,
        EXPERIMENT_HASNT_ALL_FUNCTIONS_ERROR,
        EXPERIMENT_META_NOT_FOUND_ERROR,
        EXPERIMENT_META_FEATURE_NOT_FOUND_ERROR,
        EXPERIMENT_META_DATASET_NOT_FOUND_ERROR,
        EXPERIMENT_META_ASSEMBLED_RAW_NOT_FOUND_ERROR,
        EXPERIMENT_MUST_BE_LAST_PROCESS_ERROR,
        RESOURCE_CODE_CONTAINS_ILLEGAL_CHAR_ERROR,
        PROCESS_CODE_CONTAINS_ILLEGAL_CHAR_ERROR,
        SOURCING_OF_VARIABLE_NOT_DEFINED_ERROR,
        START_VARIABLE_EMPTY_ERROR,
        START_RESOURCE_POOL_IS_EMPTY_ERROR,
        PROCESS_VALIDATOR_NOT_FOUND_ERROR,
        MIXED_EXTERNAL_AND_INTERNAL_FUNCTIONS_ERROR,
        PRE_FUNCTION_WITH_INTERNAL_FUNCTION_ERROR,
        POST_FUNCTION_WITH_INTERNAL_FUNCTION_ERROR,
        INTERNAL_FUNCTION_WITH_PARALLEL_EXEC_ERROR,
        INTERNAL_AND_EXTERNAL_FUNCTION_IN_THE_SAME_PROCESS_ERROR,
        TOO_MANY_INTERNAL_FUNCTIONS_ERROR,
        INTERNAL_FUNCTION_SUPPORT_ONLY_DISPATCHER_ERROR,
        INTERNAL_FUNCTION_NOT_FOUND_ERROR,
        WRONG_CODE_OF_PROCESS_ERROR,
        DYNAMIC_OUTPUT_SUPPORTED_ONLY_FOR_INTERNAL_ERROR,
        WRONG_FORMAT_OF_FUNCTION_CODE_ERROR,
        WRONG_FORMAT_OF_VARIABLE_NAME_ERROR,
        WRONG_FORMAT_OF_INLINE_VARIABLE_ERROR,
        CACHING_ISNT_SUPPORTED_FOR_INTERNAL_FUNCTION_ERROR,
        SUB_PROCESS_LOGIC_NOT_DEFINED,
        META_NOT_FOUND_ERROR,
        STRICT_NAMING_REQUIRED_ERROR,
        GENERAL_ERROR
    }

    public enum TaskProducingStatus {
        OK,
        NOT_PRODUCING_YET_ERROR,
        TASK_PRODUCING_ERROR,
        EXPERIMENT_NOT_FOUND_BY_CODE_ERROR,
        PRODUCING_OF_EXPERIMENT_ERROR,
        INPUT_VARIABLE_DOESNT_EXIST_ERROR,
        INPUT_VARIABLE_FROM_META_DOESNT_EXIST_ERROR,
        SOURCE_CODE_UID_ALREADY_EXIST_ERROR,
        META_WASNT_CONFIGURED_FOR_EXPERIMENT_ERROR,
        EXEC_CONTEXT_NOT_FOUND_ERROR,
        SOURCE_CODE_NOT_FOUND_ERROR,
        PROCESS_NOT_FOUND_ERROR,
        WRONG_FORMAT_OF_FUNCTION_CODE,
        ERROR,
        TOO_MANY_TASKS_PER_SOURCE_CODE_ERROR,
        TOO_MANY_LEVELS_OF_SUBPROCESSES_ERROR,
        INTERNAL_FUNCTION_DECLARED_AS_EXTERNAL_ERROR
    }

    public enum DataType {variable, global_variable, function}

    public enum OperationStatus {OK, ERROR, INFO}

    public enum ExperimentTaskType {
        UNKNOWN(0), FIT(1), PREDICT(2);

        public final int value;

        ExperimentTaskType(int value) {
            this.value = value;
        }

        public static ExperimentTaskType from(int type) {
            return switch (type) {
                case 1 -> FIT;
                case 2 -> PREDICT;
                default -> UNKNOWN;
            };
        }
    }

    public enum ExecContextState {
        ERROR(-2),          // some error in configuration
        UNKNOWN(-1),        // unknown state
        NONE(0),            // just created execContext
        NOT_USED_ANYMORE_1(1),       // producing was just started
        NOT_USED_ANYMORE_2(2),        // former 'PRODUCED' status
        STARTED(3),         // started
        STOPPED(4),         // stopped
        FINISHED(5),        // finished
        DOESNT_EXIST(6),    // doesn't exist. this state is needed at processor side to reconcile list of tasks
        CLONING(7);         // ExecContext is mid-clone (rows being copied / refs being rewritten); flips to FINISHED on completion

        public final int code;

        ExecContextState(int code) {
            this.code = code;
        }

        public static ExecContextState toState(int code) {
            return switch (code) {
                case -2 -> ERROR;
                case -1 ->
                        //noinspection
                        UNKNOWN;
                case 0 -> NONE;
                case 1 -> NOT_USED_ANYMORE_1;
                case 2 -> NOT_USED_ANYMORE_2;
                case 3 -> STARTED;
                case 4 -> STOPPED;
                case 5 -> FINISHED;
                case 6 -> DOESNT_EXIST;
                case 7 -> CLONING;
                default -> UNKNOWN;
            };
        }

        public static ExecContextState from(String state) {
            try {
                return valueOf(state);
            }
            catch(Throwable th) {
                return UNKNOWN;
            }
        }

        public static String from(int code) {
            //noinspection unused
            ExecContextState state = toState(code);
            return state.toString();
        }

        public static ExecContextState fromCode(int code) {
            ExecContextState state = toState(code);
            return state;
        }

        public static boolean isFinishedState(int state) {
            return isFinishedState(fromCode(state));
        }

        public static boolean isFinishedState(ExecContextState state) {
            return state==FINISHED || state==ERROR || state==CLONING;
        }
    }

    public enum TaskExecState {
        NONE(0, "Task is ready for processing"),
        IN_PROGRESS(1, "Task is processing"),
        ERROR(2, "Task finished with an error"),
        OK(3, "Task finished with OK"),
        NOT_USED_ANYMORE(4, "Not used anymore"),
        SKIPPED(5, "Task was skipped"),
        CHECK_CACHE(6, "Task for checking cache"),
        ERROR_WITH_RECOVERY(7, "Task was finished with an error but will be re-run again"),
        INIT(8, "Task marked for initializing of variables"),
        PRE_INIT(9, "Task was created, but init of variables postponed until all previous tasks will finish")
        ;

        public final int value;
        public final String desc;
        TaskExecState(int value, String desc) {
            this.value = value;
            this.desc = desc;
        }

        public static TaskExecState from(int type) {
            return switch (type) {
                case 0 -> NONE;
                case 1 -> IN_PROGRESS;
                case 2, 4 -> ERROR;
                case 3 -> OK;
                case 5 -> SKIPPED;
                case 6 -> CHECK_CACHE;
                case 7 -> ERROR_WITH_RECOVERY;
                case 8 -> INIT;
                case 9 -> PRE_INIT;
                default -> throw new IllegalStateException("Unknown type : " + type);
            };
        }

        public static boolean isFinishedState(TaskExecState state) {
            return isFinishedState(state.value);
        }

        public static boolean isFinishedState(int state) {
            return state== TaskExecState.OK.value || state== TaskExecState.ERROR.value || state== TaskExecState.SKIPPED.value;
        }

        public static boolean isFinishedStateIncludingRecovery(TaskExecState state) {
            return isFinishedStateIncludingRecovery(state.value);
        }

        public static boolean isFinishedStateIncludingRecovery(int state) {
            return state== TaskExecState.OK.value || state== TaskExecState.ERROR_WITH_RECOVERY.value || state== TaskExecState.ERROR.value || state== TaskExecState.SKIPPED.value;
        }
    }

    public enum HashAlgo {
        MD5(false, null), SHA256(false, null), SHA256WithSignature(true, "SHA256withRSA");

        public final boolean isSigned;

        @Nullable
        public final String signatureAlgo;

        HashAlgo(boolean isSigned, @Nullable String signatureAlgo) {
            this.isSigned = isSigned;
            this.signatureAlgo = signatureAlgo;
        }

    }

    // don't create TASK_CREATE type because a support of such type would dramatically decrease performance of transactions
    public enum DispatcherEventType {
        BATCH_FILE_UPLOADED,
        BATCH_CREATED,
        BATCH_PROCESSING_STARTED,   // processing time doesn't include the time for creating tasks
        BATCH_PROCESSING_FINISHED,
        BATCH_FINISHED_WITH_ERROR,
        TASK_ASSIGNED,
        TASK_FINISHED,
        TASK_ERROR

    }

    public enum MetricsStatus { NotFound, Ok, Error }

    public enum ChecksumState { not_yet, not_presented, correct, wrong, runtime }

    public enum SignatureState { not_yet, not_presented, correct, wrong, runtime }

    public enum FunctionState {
        // state is unknown, task for downloading of function is just created
        none(true, 0, true),
        // asset file for function exists and we need to check checksum and signature, if they are presented
        ok(true, 0, false),
        // function is ready for executing
        ready,

        not_found(true),
        not_supported_os(true),
        asset_error(true),
        download_error(true, 10*60*1000, true), // recheck every 10 minutes
        function_config_error(false, 10*60*1000, true),
        io_error(true),
        dispatcher_config_error(true),
        signature_wrong(true),
        checksum_wrong(true);

        public boolean needVerification = false;
        public long recheckPeriod = 0;
        public boolean needDownload = false;
        // is this function failed permanently?
        public boolean failed = false;

        FunctionState() {
        }

        FunctionState(boolean failed) {
            this.failed = failed;
        }

        FunctionState(boolean needVerification, long recheckPeriod, boolean needDownload) {
            this.needVerification = needVerification;
            this.recheckPeriod = recheckPeriod;
            this.needDownload = needDownload;
        }
    }

    public enum VariableType {
        unknown(false, null), text(false, ".txt"), json(false, ".json"),
        yaml(false, ".yaml"), image(true, ".png"), binary(true, ".json"),
        html(false, ".html"), xml(false, ".xml"), zip(true, ".zip"),
        pdf(true, ".pdf");

        public final boolean isBinary;
        public final @Nullable String ext;

        VariableType(boolean isBinary, @Nullable String ext) {
            this.isBinary = isBinary;
            this.ext = ext;
        }
    }


    public enum TokenPlace { param, header }

    public enum PromptPlace { uri, text }

    public enum PromptResponseType {
        json(false, false), text(false, false), image(true, false),
        image_base64(true, true);

        public final boolean binary;
        public final boolean base64;
        PromptResponseType(boolean binary, boolean base64) {
            this.binary = binary;
            this.base64 = base64;
        }
    }

    // plan 079, item 20: iam - a Processor on AWS signs in with its task's IAM role, no secret in its configuration
    public enum AuthType { basic, token, iam }

    public enum HttpMethodType { get, post }

    public enum GitStatus {unknown, processing, installed, not_found, error }

    /**
     * Who owns a thing's role set — used in two symmetric places.
     *
     * <p>On a ROLE it answers <b>who may grant this role</b>. On an ACCOUNT it
     * answers <b>who owns this account's role set</b>. Both questions need
     * answering and neither implies the other:
     * <ul>
     *   <li>Role-side only: an admin cannot grant the managed role, but can still
     *       add OTHER roles to a managed account — the account widens while its
     *       managed role sits untouched.</li>
     *   <li>Account-side only: managed accounts are safe, but an admin can create
     *       a fresh account and hand it the managed role, producing something
     *       that works exactly like a managed account with no record of where it
     *       came from. A provenance hole rather than a privilege one, which is
     *       worse in an audit because nothing looks wrong.</li>
     * </ul>
     *
     * <p><b>An enum, deliberately not a String.</b> A string sitting beside
     * {@code ROLE_*} names invites being read as a role, and this is not a role:
     * a managing mechanism is system code, not an authenticated principal
     * holding an authority.
     *
     * <p><b>An owner, deliberately not a boolean.</b> A flag like {@code locked}
     * records THAT something is protected without recording WHO may unprotect
     * it; the second mechanism needing the same protection adds a second boolean
     * and their interaction is undefined. Naming the owner keeps one uniform
     * check for every mechanism that will ever exist: is the caller the owner?
     *
     * <p>Mechanisms are infrastructure, so this enum is closed to plugins. A
     * plugin contributes ROLES; it does not invent ways of managing them.
     *
     * <p>The two flags are independent, exactly as {@link RoleScope}'s two
     * universes are. Callers ask the question they actually have — may a person
     * grant this, may a mechanism mint it — instead of comparing the constant
     * against {@code admin}, which silently means "not a mechanism" and stops
     * being true the moment a role is both.
     */
    public enum RoleManager {
        /** Ordinary human administration. The default. */
        admin(true, false),
        /**
         * Owned by the communication-channel mechanism: granted only when a
         * channel token is activated, and not editable by hand afterwards.
         */
        commChannel(false, true),
        /**
         * Minted by the communication-channel mechanism AND grantable by hand.
         *
         * <p>For a role an operator must be able to hand out directly while the
         * channel mechanism still mints it on token activation. ❗ Holding such a
         * role therefore no longer implies an issuance record exists — the
         * provenance the mechanism provides becomes one source among two.
         */
        commChannelAndAdmin(true, true),
        /**
         * plan 079: an external account signed in through SSO. Its roles in the security context come from the
         * identity provider's group as the MH management company mapped it; the row's ROLES is informative only.
         */
        sso(false, true),
        /**
         * plan 079: an external account of a machine signed in with its AWS IAM role. Its roles come from the IAM role
         * mapping; the row's ROLES is informative only.
         */
        iam(false, true);

        /** A person — an administrator on a Roles page — may grant and revoke this role. */
        public final boolean user;

        /** A mechanism mints this role; system code grants it without a person acting. */
        public final boolean server;

        RoleManager(boolean user, boolean server) {
            this.user = user;
            this.server = server;
        }
    }

    /**
     * Which companies a role may be assigned in.
     *
     * <p>The installation separates two role universes — one for the management
     * company and one for every other — because the management company runs no
     * business logic. {@link #all} is the default and reproduces the behaviour
     * that existed before this enum, so nothing changes for a provider that does
     * not care.
     */
    @ToString
    public enum RoleScope {
        /** Management company only. */
        managementCompany(true, false),
        /**
         * Every company EXCEPT the management one. The right scope for any role
         * that presupposes owning projects or data, since the management company
         * owns neither.
         */
        notManagementCompany(false, true),
        /** Both universes — the default. */
        all(true, true);

        public final boolean managementCompanyUniverse;
        public final boolean regularUniverse;

        RoleScope(boolean managementCompanyUniverse, boolean regularUniverse) {
            this.managementCompanyUniverse = managementCompanyUniverse;
            this.regularUniverse = regularUniverse;
        }
    }

    /**
     * Why a communication-channel token may not be activated, or {@link #ok}
     * when it may.
     *
     * <p>Includes the success case rather than returning {@code null} for it, so
     * no caller has to null-check and a {@code switch} over the causes can be
     * exhaustive.
     *
     * <p>❗ <b>These values are for the OPERATOR'S LOG and never for the
     * caller.</b> Telling a caller "expired" rather than "not found" confirms
     * the token existed, which turns a refusal into an oracle for enumerating
     * valid tokens. An enum helps keep that true: a String is one concatenation
     * away from ending up in a response message, whereas reaching one of these
     * constants requires a deliberate conversion that stands out in review.
     */
    public enum ActivationCheck {
        /** Activatable. */
        ok,
        /** No channel carries this token. */
        notFound,
        /** Withdrawn by an operator, or the channel was revoked. */
        withdrawn,
        /** Already activated. Terminal — the single-use guarantee. */
        alreadyActivated,
        /** Past its absolute deadline. */
        expired;

        public boolean isOk() {
            return this==ok;
        }
    }
}
