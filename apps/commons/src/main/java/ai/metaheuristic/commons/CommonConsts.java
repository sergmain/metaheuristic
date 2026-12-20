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

package ai.metaheuristic.commons;

import java.time.format.DateTimeFormatter;

public class CommonConsts {

    public static final String FIT_TYPE = "fit";
    public static final String PREDICT_TYPE = "predict";
    public static final String CHECK_FITTING_TYPE = "check-fitting";

    public static final String REST_V1_URL = "/rest/v1";
    public final static DateTimeFormatter EVENT_DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");
    public static final String MULTI_LANG_STRING = "ИИИ, 日本語, natürlich";
    public static final String METAHEURISTIC_TEMP = "metaheuristic-temp";

    public static final int NODEJS_STANDALONE_PORT_NUMBER = 64968;
    public static final String METAHEURISTIC_USERHOME_PATH = ".metaheuristic";

    public static final String FRONTEND_URL = "http://localhost:"+ CommonConsts.NODEJS_STANDALONE_PORT_NUMBER;
    public static final String APP_UUID_NONE = "none";


    public static final String MH_FUNCTION_YAML = "mh-function.yaml";
    public static final String MH_BUNDLE_YAML = "mh-bundle.yaml";
    public static final String DEFAULT_FUNCTION_SRC_DIR = "src";

    // Fallback key for a Function's per-OS 'targets' map: an OS-agnostic target used
    // when no entry matches the Processor's detected OsArch. Also the key under which a
    // legacy single src/file bundle is placed during V2->V3 upgrade.
    public static final String MH_DEFAULT_OS_KEY = "mh-default";
    public static final String ZIP_EXTENSION = ".zip";
    public static final String GIT_REPO = "git-repo";
    public static final String HTTP = "http://";
    public static final String HTTPS = "https://";
    public static final String WS_PROTOCOL = "ws://";
    public static final String WSS_PROTOCOL = "wss://";
    public static final String YAML_EXT = ".yaml";
    public static final String YML_EXT = ".yml";
    public static final String MHSC_EXT = ".mhsc";
    public static final String MHSCP_EXT = ".mhscp";
    public static final String ZIP_EXT = ".zip";
    public static final String XML_EXT = ".xml";
    public static final String RAR_EXT = ".rar";
    public static final String BIN_EXT = ".bin";
    public static final String TOP_LEVEL_CONTEXT_ID = "1";
    public static final String SECOND_LEVEL_CONTEXT_ID = "1,2";
    public static final String MH_FINISH_FUNCTION = "mh.finish";
    /** DSL v4 (078 Phase 2): the internal function of the gate Task that ends each round of a repeated graft */
    public static final String MH_REPEAT_FUNCTION = "mh.repeat";
    /** DSL v4 (078 Phase 2): the gate's process code is the graft node's process code with this suffix */
    public static final String REPEAT_GATE_SUFFIX = ":repeat";
    /** DSL v4 (078 Phase 2): the round number of a repeated graft, written at each round's line ctx */
    public static final String REPEAT_ROUND_VARIABLE = "mh_repeat_round";
    /**
     * DSL v4 (078 Phase 2): the line ctx of the previous round, written at each round from the second on - a round whose ctx
     * is one of these values has a later round, and a reset reaching it is refused
     */
    public static final String REPEAT_PREVIOUS_VARIABLE = "mh_repeat_previous";
}
