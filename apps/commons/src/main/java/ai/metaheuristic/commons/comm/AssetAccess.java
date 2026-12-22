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

package ai.metaheuristic.commons.comm;

import java.nio.file.Path;

/**
 * Processor -> asset manager channels.
 */
public interface AssetAccess {

    CommResult<ContextInfo> contextInfo(String assetManagerUrl);

    /**
     * The whole Function's file is written to target.
     */
    CommResult<Void> downloadFunction(String assetManagerUrl, String functionCode, Path target);

    /**
     * @return the Function's config as YAML
     */
    CommResult<String> functionConfig(String assetManagerUrl, String functionCode);
}
