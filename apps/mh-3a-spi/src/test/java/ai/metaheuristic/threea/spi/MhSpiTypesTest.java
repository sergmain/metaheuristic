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

package ai.metaheuristic.threea.spi;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class MhSpiTypesTest {

    @Test
    public void test_auditEventDetailsAreACopy() {
        final Map<String, String> details = new HashMap<>();
        details.put("reason", "bad credentials");

        final MhAuditEvent event = new MhAuditEvent(MhAuditEventType.AUTH_FAILURE, Instant.EPOCH, "local", "qqq", 2L, null, details);
        details.put("reason", "changed after the event");
        details.put("other", "x");

        assertEquals(Map.of("reason", "bad credentials"), event.details(), "the event keeps the details it was created with");
        assertThrows(UnsupportedOperationException.class, () -> event.details().put("k", "v"));
    }

    @Test
    public void test_credentialRequestNeverPrintsThePassword() {
        final MhDispatcherCredentialRequest request = new MhDispatcherCredentialRequest("http://localhost:64967", "rest_user", "secret-123");

        final String text = request.toString();

        assertFalse(text.contains("secret-123"), text);
        assertTrue(text.contains("restPassword=***"), text);
        assertTrue(text.contains("rest_user"), text);
        assertTrue(text.contains("http://localhost:64967"), text);
    }

    @Test
    public void test_credentialRequestWithoutPassword() {
        final MhDispatcherCredentialRequest request = new MhDispatcherCredentialRequest("http://localhost:64967", null, null);

        assertTrue(request.toString().contains("restPassword=null"), request.toString());
        assertNull(request.restPassword());
    }
}
