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

package ai.metaheuristic.threea.sso;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.time.Duration;
import java.util.Base64;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 10 - {@link BearerTokenService}: session and selection tokens round-trip; each is only what it says;
 * they expire (1 hour, 5 minutes); a token of another key or a tampered one is nothing.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class BearerTokenServiceTest {

    @Test
    public void test_sessionTokenRoundTrip() {
        final BearerTokenService tokens = new BearerTokenService(new TestDispatcherData.MovableClock());

        final String token = tokens.issueSession(new BearerTokenService.Session(5L, 2L, 9L));

        assertEquals(new BearerTokenService.Session(5L, 2L, 9L), tokens.readSession(token));
    }

    @Test
    public void test_selectionTokenRoundTrip() {
        final BearerTokenService tokens = new BearerTokenService(new TestDispatcherData.MovableClock());

        final String token = tokens.issueSelection("ann@079.test", 3L, List.of(
                new BearerTokenService.Choice(11L, 1L, "Management company", "ROLE_MAIN_OPERATOR"),
                new BearerTokenService.Choice(12L, 2L, "Company #1", "ROLE_ADMIN")));

        assertEquals(new BearerTokenService.Selection("ann@079.test", 3L, List.of(11L, 12L)), tokens.readSelection(token));
        final String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), UTF_8);
        assertTrue(payload.contains("\"companyName\":\"Company #1\""), () -> "PHASE #10: the UI reads the choices from the token: " + payload);
    }

    @Test
    public void test_eachTokenIsOnlyWhatItSays() {
        final BearerTokenService tokens = new BearerTokenService(new TestDispatcherData.MovableClock());
        final String session = tokens.issueSession(new BearerTokenService.Session(5L, 2L, 9L));
        final String selection = tokens.issueSelection("ann@079.test", 3L, List.of(new BearerTokenService.Choice(11L, 1L, "c", "r")));

        assertNull(tokens.readSelection(session), "PHASE #10: a session token selects nothing");
        assertNull(tokens.readSession(selection), "PHASE #10: a selection token authenticates nothing");
    }

    @Test
    public void test_sessionTokenExpiresAfterAnHour() {
        final TestDispatcherData.MovableClock clock = new TestDispatcherData.MovableClock();
        final BearerTokenService tokens = new BearerTokenService(clock);
        final String token = tokens.issueSession(new BearerTokenService.Session(5L, 2L, 9L));

        clock.advance(Duration.ofMinutes(59));
        assertNotNull(tokens.readSession(token));

        clock.advance(Duration.ofMinutes(1).plusSeconds(1));
        assertNull(tokens.readSession(token), "PHASE #10: 1 hour");
    }

    @Test
    public void test_selectionTokenExpiresAfterFiveMinutes() {
        final TestDispatcherData.MovableClock clock = new TestDispatcherData.MovableClock();
        final BearerTokenService tokens = new BearerTokenService(clock);
        final String token = tokens.issueSelection("ann@079.test", 3L, List.of(new BearerTokenService.Choice(11L, 1L, "c", "r")));

        clock.advance(Duration.ofMinutes(5).plusSeconds(1));

        assertNull(tokens.readSelection(token), "PHASE #10: 5 minutes");
    }

    @Test
    public void test_tokenOfAnotherKeyIsNothing() {
        final TestDispatcherData.MovableClock clock = new TestDispatcherData.MovableClock();
        final String foreign = new BearerTokenService(clock).issueSession(new BearerTokenService.Session(5L, 2L, 9L));

        assertNull(new BearerTokenService(clock).readSession(foreign), "PHASE #10: a restart - a new key - ends every token");
    }

    @Test
    public void test_tamperedTokenIsNothing() {
        final BearerTokenService tokens = new BearerTokenService(new TestDispatcherData.MovableClock());
        final String[] parts = tokens.issueSession(new BearerTokenService.Session(5L, 2L, 9L)).split("\\.");
        final String payload = new String(Base64.getUrlDecoder().decode(parts[1]), UTF_8).replace("\"company\":2", "\"company\":1");
        final String tampered = parts[0] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(UTF_8)) + "." + parts[2];

        assertTrue(payload.contains("\"company\":1"), payload);
        assertNull(tokens.readSession(tampered));
    }

    @Test
    public void test_garbageIsNothing() {
        final BearerTokenService tokens = new BearerTokenService(new TestDispatcherData.MovableClock());

        assertNull(tokens.readSession(null));
        assertNull(tokens.readSession(""));
        assertNull(tokens.readSession("not-a-jwt"));
        assertNull(tokens.readSession("a.b.c"));
        assertNull(tokens.readSelection("eyJhbGciOiJub25lIn0.eyJzdWIiOiIxIn0."), "an unsigned token");
    }
}
