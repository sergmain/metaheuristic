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
package ai.metaheuristic.ai.yaml.exec_context;

import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.json.versioning_json.BaseJsonUtils;

import java.util.Map;

/**
 * <b>!!! BEFORE MAKING ANY EDITION IN THIS CLASS, READ <a href="https://github.com/sergmain/metaheuristic/wiki/multi-versioning-mechanic">...</a></b>
 * <br/>
 *
 */
public class ExecContextParamsUtils {

    private static final ExecContextParamsUtilsV1 UTILS_V_1 = new ExecContextParamsUtilsV1();
    private static final ExecContextParamsUtilsV2 UTILS_V_2 = new ExecContextParamsUtilsV2();
    private static final ExecContextParamsUtilsV2 DEFAULT_UTILS = UTILS_V_2;

    public static final BaseJsonUtils<ExecContextParams> BASE_UTILS = new BaseJsonUtils<>(
            Map.of(
                    1, UTILS_V_1,
                    2, UTILS_V_2
            ),
            DEFAULT_UTILS
    );
}
