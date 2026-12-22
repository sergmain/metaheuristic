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
 * Outcome of one Processor -> Dispatcher call, independent of the transport.
 * comm-remote maps an HTTP status code to one value; every connection-level exception is {@link #UNREACHABLE}.
 * comm-jvm maps the outcome of a direct call to the value the HTTP path would have produced.
 */
public enum CommStatus {
    OK, NO_CONTENT, UNAUTHORIZED, FORBIDDEN, NOT_FOUND, NOT_ACCEPTABLE, CONFLICT, GONE,
    RANGE_NOT_SATISFIABLE, UNPROCESSABLE, LOCKED, SERVER_ERROR, BAD_GATEWAY, SERVICE_UNAVAILABLE,
    OTHER, UNREACHABLE
}
