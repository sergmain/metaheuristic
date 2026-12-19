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

/**
 * Processor -> Dispatcher request channels whose payloads are YAML strings.
 * The value of an OK result is the Dispatcher's response YAML.
 */
public interface DispatcherExchange {

    CommResult<String> exchange(String dispatcherUrl, String processorCommParamsYaml);

    CommResult<String> keepAlive(String dispatcherUrl, String keepAliveRequestYaml);

    CommResult<String> functionRepository(String dispatcherUrl, String functionRepositoryRequestYaml);
}
