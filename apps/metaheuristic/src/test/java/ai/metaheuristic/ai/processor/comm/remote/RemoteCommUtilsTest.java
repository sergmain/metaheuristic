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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 081, Phase 4 - every HTTP code the actors branch on maps to its own CommStatus.
 */
@Execution(ExecutionMode.CONCURRENT)
public class RemoteCommUtilsTest {

    @Test
    public void test_success() {
        assertEquals(CommStatus.OK, RemoteCommUtils.fromHttpStatus(200));
        assertEquals(CommStatus.NO_CONTENT, RemoteCommUtils.fromHttpStatus(204));
    }

    @Test
    public void test_clientErrors() {
        assertEquals(CommStatus.UNAUTHORIZED, RemoteCommUtils.fromHttpStatus(401));
        assertEquals(CommStatus.FORBIDDEN, RemoteCommUtils.fromHttpStatus(403));
        assertEquals(CommStatus.NOT_FOUND, RemoteCommUtils.fromHttpStatus(404));
        assertEquals(CommStatus.NOT_ACCEPTABLE, RemoteCommUtils.fromHttpStatus(406));
        assertEquals(CommStatus.CONFLICT, RemoteCommUtils.fromHttpStatus(409));
        assertEquals(CommStatus.GONE, RemoteCommUtils.fromHttpStatus(410));
        assertEquals(CommStatus.RANGE_NOT_SATISFIABLE, RemoteCommUtils.fromHttpStatus(416));
        assertEquals(CommStatus.UNPROCESSABLE, RemoteCommUtils.fromHttpStatus(422));
        assertEquals(CommStatus.LOCKED, RemoteCommUtils.fromHttpStatus(423));
    }

    @Test
    public void test_serverErrors() {
        assertEquals(CommStatus.SERVER_ERROR, RemoteCommUtils.fromHttpStatus(500));
        assertEquals(CommStatus.BAD_GATEWAY, RemoteCommUtils.fromHttpStatus(502));
        assertEquals(CommStatus.SERVICE_UNAVAILABLE, RemoteCommUtils.fromHttpStatus(503));
    }

    @Test
    public void test_unknownCodes() {
        assertEquals(CommStatus.OTHER, RemoteCommUtils.fromHttpStatus(400));
        assertEquals(CommStatus.OTHER, RemoteCommUtils.fromHttpStatus(418));
        assertEquals(CommStatus.OTHER, RemoteCommUtils.fromHttpStatus(504));
        assertEquals(CommStatus.OTHER, RemoteCommUtils.fromHttpStatus(302));
    }

    @Test
    public void test_resultOf() {
        final CommResult<String> other = RemoteCommUtils.resultOf(418);
        assertEquals(CommStatus.OTHER, other.status());
        assertNull(other.value());
        assertEquals("418", other.detail());

        final CommResult<String> gone = RemoteCommUtils.resultOf(410);
        assertEquals(CommStatus.GONE, gone.status());
        assertNull(gone.value());
        assertNull(gone.detail());
    }
}
