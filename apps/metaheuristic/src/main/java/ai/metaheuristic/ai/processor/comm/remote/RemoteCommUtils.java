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

package ai.metaheuristic.ai.processor.comm.remote;

import ai.metaheuristic.commons.comm.CommResult;
import ai.metaheuristic.commons.comm.CommStatus;

/**
 * plan 081: HTTP status code -> {@link CommStatus} for the comm-remote implementations.
 */
public class RemoteCommUtils {

    public static CommStatus fromHttpStatus(int code) {
        return switch (code) {
            case 200 -> CommStatus.OK;
            case 204 -> CommStatus.NO_CONTENT;
            case 401 -> CommStatus.UNAUTHORIZED;
            case 403 -> CommStatus.FORBIDDEN;
            case 404 -> CommStatus.NOT_FOUND;
            case 406 -> CommStatus.NOT_ACCEPTABLE;
            case 409 -> CommStatus.CONFLICT;
            case 410 -> CommStatus.GONE;
            case 416 -> CommStatus.RANGE_NOT_SATISFIABLE;
            case 422 -> CommStatus.UNPROCESSABLE;
            case 423 -> CommStatus.LOCKED;
            case 500 -> CommStatus.SERVER_ERROR;
            case 502 -> CommStatus.BAD_GATEWAY;
            case 503 -> CommStatus.SERVICE_UNAVAILABLE;
            default -> CommStatus.OTHER;
        };
    }

    /**
     * A result without a value for an HTTP status code; the code goes to detail for {@link CommStatus#OTHER}.
     */
    public static <T> CommResult<T> resultOf(int code) {
        final CommStatus status = fromHttpStatus(code);
        return new CommResult<>(status, null, status==CommStatus.OTHER ? Integer.toString(code) : null);
    }
}
