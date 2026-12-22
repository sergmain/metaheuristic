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

package ai.metaheuristic.ai;

import ai.metaheuristic.ai.yaml.communication.processor.ProcessorCommParamsYaml;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.CommonConsts;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@SuppressWarnings("DeprecatedIsStillUsed")
public class Consts {

    // - = +

    public static final String WEB_CONTAINER_SESSIONID_NAME = "JSESSIONID";

    public static final long SESSION_TTL = TimeUnit.MINUTES.toMillis(30);
    public static final long SESSION_UPDATE_TIMEOUT = TimeUnit.MINUTES.toMillis(2);


    public static final String SERVER_REST_URL_V2 = "/srv-v2";
    public static final String KEEP_ALIVE_REST_URL = "/keep-alive";
    public static final String FUNCTION_REPOSITORY_REST_URL = "/function";
    public static final String UPLOAD_REST_URL = "/upload";
    public static final String VARIABLE_STATUS_REST_URL = "/variable-status";
    public static final String REST_ASSET_URL = "/rest/v1/asset";
    public static final String WS_DISPATCHER_URL = "/ws/dispatcher";

    public static final MediaType APPLICATION_JSON_UTF8 = new MediaType(MediaType.APPLICATION_JSON.getType(), MediaType.APPLICATION_JSON.getSubtype(), StandardCharsets.UTF_8);

    public static final String SEED = "seed";

    public static final Long LONG_0 = 0L;
    public static final PageRequest PAGE_REQUEST_1_REC = PageRequest.of(0, 1);
    public static final PageRequest PAGE_REQUEST_10_REC = PageRequest.of(0, 10);
    public static final PageRequest PAGE_REQUEST_20_REC = PageRequest.of(0, 20);
    public static final PageRequest PAGE_REQUEST_100_REC = PageRequest.of(0, 100);

    public static final Map<String, String> EMPTY_UNMODIFIABLE_MAP = Collections.unmodifiableMap(new HashMap<>(0));

    public static final ByteArrayResource ZERO_BYTE_ARRAY_RESOURCE = new ByteArrayResource(new byte[0]);

    // dir at dispatcher where all functions will be stored
    public static final String FUNCTIONS_RESOURCE_DIR = "functions";

    public static final String EXPERIMENT_DIR = "experiment";
    public static final String SYSTEM_DIR = "system";
    public static final String RESOURCES_DIR = "resources";
    public static final String TASK_DIR = "task";
    public static final String DISPATCHER_DIR = "dispatcher";
    public static final String PROCESSOR_DIR = "processor";
    public static final String STORAGE_DIR = "storage";
    public static final String VARIABLES_DIR = "variables";
    public static final String GLOBAL_VARIABLES_DIR = "global-variables";
    public static final String FUNCTIONS_DIR = "functions";
    public static final String CACHE_VARIABLES_DIR = "cache-variables";


    public static final String METADATA_YAML_FILE_NAME = "metadata.yaml";
    public static final String METADATA_YAML_BAK_FILE_NAME = "metadata.yaml.bak";
    public static final String ENV_YAML_FILE_NAME = "env.yaml";
    public static final String DISPATCHER_YAML_FILE_NAME = "dispatcher.yaml";
    public static final String MH_METADATA_YAML_FILE_NAME = "mh-metadata.yaml";

    public static final String MH_SYSTEM_CONSOLE_OUTPUT_FILE_NAME = "mh-system-console.log";

    public static final String PARAMS_YAML_MASK = "params-v%d.yaml";
    public static final String TASK_YAML = "task.yaml";

    public static final String MH_EXEC_CONTEXT_INPUT_VARIABLE = "mh.exec-context-input-variable";
    public static final String LOCALHOST_IP = "127.0.0.1";


    public static final String MODEL_ATTR_ERROR_MESSAGE = "errorMessage";
    public static final String MODEL_ATTR_INFO_MESSAGES = "infoMessages";

    public static final String UNKNOWN_INFO = "[unknown]";


    public static final String COMPANIES_CACHE = "companies";
    public static final String ACCOUNTS_CACHE = "accounts";
    public static final String EXEC_CONTEXT_CACHE = "exec_contexts";
    public static final String PROCESSORS_CACHE = "processors";
    public static final String BATCHES_CACHE = "batches";
    public static final String EXPERIMENTS_CACHE = "experiments";
    public static final String SOURCE_CODES_CACHE = "source_codes";
    public static final String FUNCTIONS_CACHE = "functions";
    public static final String DISPATCHERS_CACHE = "dispatchers";

    public static final String MAIN_DOCUMENT_POOL_CODE_FOR_BATCH = "mainDocument";

    public static final String HEADER_MH_IS_LAST_CHUNK = "mh-is-last-chunk";
    public static final String HEADER_MH_CHUNK_SIZE = "mh-chunk-size";
    public static final String RESOURCES_TO_CLEAN = "mh-to-clean";

    public static final String META_PREDICTED_DATA = "mh-predicted-data";
    public static final String META_FITTED = "mh-fitted";
    public static final String META_FUNCTION_DOWNLOAD_STATUS = "mh-function-download-status";

    public static final String RESULT_ZIP = "result.zip";
    public static final Long MANAGEMENT_COMPANY_ID = 1L;

    public static final String MH_NOP_FUNCTION = "mh.nop";
    // process tag marking a process that must run even when its upstream errors, and must never be SKIPPED
    public static final String TAG_TERMINAL = "terminal";
    public static final String MH_BATCH_SPLITTER_FUNCTION = "mh.batch-splitter";
    public static final String MH_BATCH_LINE_SPLITTER_FUNCTION = "mh.batch-line-splitter";

    public static final String MH_PERMUTE_VARIABLES_FUNCTION = "mh.permute-variables";
    public static final String MH_PERMUTE_VALUES_OF_VARIABLES_FUNCTION = "mh.permute-values-of-variables";

    public static final String MH_AGGREGATE_FUNCTION = "mh.aggregate";
    public static final String MH_EXPERIMENT_RESULT_PROCESSOR = "mh.experiment-result-processor";
    public static final String MH_EXPERIMENT_REDUCE_VARIABLES = "mh.experiment-reduce-variables";
    public static final String MH_BATCH_RESULT_PROCESSOR_FUNCTION = "mh.batch-result-processor";
    public static final String MH_EXEC_SOURCE_CODE_FUNCTION = "mh.exec-source-code";
    public static final String MH_EVALUATION_FUNCTION = "mh.evaluation";
    public static final String MH_INLINE_AS_VARIABLE_FUNCTION = "mh.inline-as-variable";
    public static final String MH_STRING_AS_VARIABLE_FUNCTION = "mh.string-as-variable";
    public static final String MH_REDUCE_VARIABLES_FUNCTION = "mh.reduce-variables";
    public static final String MH_API_CALL_FUNCTION = "mh.api-call";
    public static final String MH_ENHANCE_TEXT_FUNCTION = "mh.enhance-text";
    public static final String MH_ACCEPTANCE_TEST_FUNCTION = "mh.acceptance-test";
    public static final String MH_META_STORAGE_FUNCTION = "mh.meta-storage";
    public static final String MH_META_STORAGE_REGISTRY_FUNCTION = "mh.meta-storage-registry";

    public static final ExecContextParams.FunctionDefinition MH_FINISH_FUNCTION_INSTANCE = new ExecContextParams.FunctionDefinition(CommonConsts.MH_FINISH_FUNCTION, EnumsApi.FunctionExecContext.internal);

    public static final String UNKNOWN_FILENAME_IN_BATCH = Consts.UNKNOWN_INFO;

    // Processor's version for communicating with dispatcher
    public static final int PROCESSOR_COMM_VERSION = new ProcessorCommParamsYaml().version;

    public static final String SOURCE_CODE_UID = "source-code-uid";

    public static final EnumsApi.TaskExecState INITIAL_TASK_STATE = EnumsApi.TaskExecState.CHECK_CACHE;

    public static final Duration DURATION_5_SECONDS = Duration.ofSeconds(5);
    public static final Duration DURATION_20_SECONDS = Duration.ofSeconds(20);
    public static final Duration DURATION_1_HOUR = Duration.ofHours(1);

    public static final Duration DURATION_DISPATCHER_SOCKET_TIMEOUT_SECONDS = DURATION_20_SECONDS;
    public static final long DISPATCHER_SOCKET_TIMEOUT_MILLISECONDS = DURATION_DISPATCHER_SOCKET_TIMEOUT_SECONDS.toMillis();

    public static final Duration DURATION_DISPATCHER_REQUEST_PROCESSSING_SECONDS = DURATION_DISPATCHER_SOCKET_TIMEOUT_SECONDS.minus(DURATION_5_SECONDS);
//    public static final Duration DURATION_DISPATCHER_REQUEST_PROCESSSING_SECONDS = DURATION_1_HOUR;
    public static final long DISPATCHER_REQUEST_PROCESSSING_MILLISECONDS = DURATION_DISPATCHER_REQUEST_PROCESSSING_SECONDS.toMillis();

    public static final String GIT_PATH = "git";

    public static final String BRANCH_MAIN = "main";
    public static final String COMMIT_ORIGIN = "origin";

    public static final String JSONPATH_CONTENT = "$['input'][*]['content']";

    public static final String EXPECTED = "expected";
    public static final String STANDALONE_PROFILE = "standalone";

    /**
     * Profile expression for beans that require a signed-file license backend. The family is
     * OPEN - internal-lm plus each test harness - so it is named ONCE here rather than repeated
     * at every bean; adding a backend edits this line only.
     *
     * A profile expression rather than @ConditionalOnBean(SignedFileLicenseSource.class):
     * @ConditionalOnBean is only ordering-safe inside auto-configuration. On component-scanned
     * beans it is evaluated against whatever definitions happen to be registered at that moment,
     * so two classes carrying the identical condition can disagree - which is exactly what
     * happened: LicenseRestController loaded while LicenseArtifactService did not, and the
     * failure surfaced as an unsatisfied dependency instead of a skipped bean.
     */
    public static final String SIGNED_FILE_LM_PROFILE = "dispatcher & (internal-lm | mh-test-lm)";
    public static final String WEBSOCKET_PROFILE = "websocket";
    // Processor -> Dispatcher transport: HTTP + STOMP websocket
    public static final String COMM_REMOTE_PROFILE = "comm-remote";
    // Processor -> Dispatcher transport: direct calls inside the Dispatcher's JVM, @Async events instead of websocket
    public static final String COMM_JVM_PROFILE = "comm-jvm";
    public static final String OPENAI_API_KEY = "OPENAI_API_KEY";
    public static final String ANTHROPIC_API_KEY = "ANTHROPIC_API_KEY";
    public static final String REST_USER = "rest_user";

    public static final int STANDALONE_PORT_NUMBER = 64967;

    public static final String UUID_ARG = "uuid=";
    public static final String ELECTRON_PATH = "electron";
    public static final String X_AUTH_TOKEN = "x-auth-token";
    public static final String BEARER = "Bearer ";
    public static final String DEFAULT_PUBLIC_KEY_CODE = "default";
}
