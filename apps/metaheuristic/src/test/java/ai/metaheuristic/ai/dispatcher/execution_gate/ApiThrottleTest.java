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

package ai.metaheuristic.ai.dispatcher.execution_gate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The adaptive limit on Task starts per API key: nothing is limited until the provider pushes back,
 * a pushback halves the starts of the window, and a clean window in which the limit was the binding
 * constraint raises it again.
 *
 * @author Sergio Lissner
 * Date: 12/25/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class ApiThrottleTest {

    private static final String KEY = "1:ANTHROPIC_API_KEY";
    private static final long T0 = 1_000_000L;
    private static final long WINDOW = ApiThrottle.WINDOW_MILLS;

    private static void start(ApiThrottle t, String key, int n, long at) {
        for (int i = 0; i < n; i++) {
            t.started(key, at);
        }
    }

    @Test
    public void test_noLimitUntilTheFirstPushback() {
        final ApiThrottle t = new ApiThrottle();
        start(t, KEY, 100, T0);

        assertNull(t.limit(KEY));
        assertTrue(t.admit(KEY, T0 + 1), "a key the provider never pushed back on is never limited");
    }

    @Test
    public void test_aKeyNeverSeenIsAdmitted() {
        final ApiThrottle t = new ApiThrottle();

        assertTrue(t.admit(KEY, T0));
        assertNull(t.limit(KEY));
    }

    @Test
    public void test_aPushbackHalvesTheStartsOfTheWindow() {
        final ApiThrottle t = new ApiThrottle();
        start(t, KEY, 40, T0);

        t.pushback(KEY, T0 + 1_000);

        assertEquals(20, t.limit(KEY));
        assertFalse(t.admit(KEY, T0 + 2_000), "40 starts in the window are over a limit of 20");
        assertTrue(t.admit(KEY, T0 + WINDOW + 1), "the starts fall out of the window a minute later");
    }

    @Test
    public void test_onlyOnePushbackPerWindow() {
        final ApiThrottle t = new ApiThrottle();
        start(t, KEY, 40, T0);

        t.pushback(KEY, T0 + 1_000);
        // the rest of one burst's 429s arrive one after another - they are the same pushback
        t.pushback(KEY, T0 + 2_000);
        t.pushback(KEY, T0 + WINDOW);

        assertEquals(20, t.limit(KEY));
    }

    @Test
    public void test_aPushbackAWindowLaterHalvesTheLimitAgain() {
        final ApiThrottle t = new ApiThrottle();
        start(t, KEY, 40, T0);
        t.pushback(KEY, T0 + 1_000);

        start(t, KEY, 20, T0 + WINDOW + 2_000);
        t.pushback(KEY, T0 + WINDOW + 3_000);

        assertEquals(10, t.limit(KEY));
    }

    @Test
    public void test_aPushbackHalvesWhatActuallyStarted_whenThatIsBelowTheLimit() {
        final ApiThrottle t = new ApiThrottle();
        start(t, KEY, 40, T0);
        t.pushback(KEY, T0 + 1_000);

        start(t, KEY, 6, T0 + WINDOW + 2_000);
        t.pushback(KEY, T0 + WINDOW + 3_000);

        assertEquals(3, t.limit(KEY), "the provider refused 6 starts a minute - a limit of 20 would let the next burst through");
    }

    @Test
    public void test_theLimitNeverDropsBelowOne() {
        final ApiThrottle t = new ApiThrottle();

        // e.g. right after a restart: the refused call was started by the previous Dispatcher
        t.pushback(KEY, T0);
        assertEquals(1, t.limit(KEY));

        t.pushback(KEY, T0 + WINDOW + 1);
        assertEquals(1, t.limit(KEY));
        assertTrue(t.admit(KEY, T0 + WINDOW + 2), "a limit of 1 still lets one Task a minute through");
    }

    @Test
    public void test_aCleanWindowWhereTheLimitBindsRaisesIt() {
        final ApiThrottle t = new ApiThrottle();
        start(t, KEY, 40, T0);
        t.pushback(KEY, T0 + 1_000);

        start(t, KEY, 20, T0 + WINDOW + 2_000);
        t.succeeded(KEY, T0 + WINDOW + 3_000);

        assertEquals(22, t.limit(KEY), "+10% of 20");
    }

    @Test
    public void test_theRaiseIsAtLeastOne() {
        final ApiThrottle t = new ApiThrottle();
        start(t, KEY, 8, T0);
        t.pushback(KEY, T0 + 1_000);
        assertEquals(4, t.limit(KEY));

        start(t, KEY, 4, T0 + WINDOW + 2_000);
        t.succeeded(KEY, T0 + WINDOW + 3_000);

        assertEquals(5, t.limit(KEY));
    }

    @Test
    public void test_aCleanWindowWhereTheLimitDoesNotBindKeepsIt() {
        final ApiThrottle t = new ApiThrottle();
        start(t, KEY, 40, T0);
        t.pushback(KEY, T0 + 1_000);

        start(t, KEY, 5, T0 + WINDOW + 2_000);
        t.succeeded(KEY, T0 + WINDOW + 3_000);

        assertEquals(20, t.limit(KEY), "a limit that nothing reached says nothing about whether a higher one would hold");
    }

    @Test
    public void test_successesWithinAWindowOfAChangeKeepTheLimit() {
        final ApiThrottle t = new ApiThrottle();
        start(t, KEY, 40, T0);
        t.pushback(KEY, T0 + 1_000);

        t.succeeded(KEY, T0 + 2_000);

        assertEquals(20, t.limit(KEY));
    }

    @Test
    public void test_oneRaisePerWindow() {
        final ApiThrottle t = new ApiThrottle();
        start(t, KEY, 40, T0);
        t.pushback(KEY, T0 + 1_000);

        start(t, KEY, 20, T0 + WINDOW + 2_000);
        t.succeeded(KEY, T0 + WINDOW + 3_000);
        start(t, KEY, 2, T0 + WINDOW + 4_000);
        t.succeeded(KEY, T0 + WINDOW + 5_000);

        assertEquals(22, t.limit(KEY));
    }

    @Test
    public void test_aPushbackRightAfterARaiseIsNotIgnored() {
        final ApiThrottle t = new ApiThrottle();
        start(t, KEY, 40, T0);
        t.pushback(KEY, T0 + 1_000);
        start(t, KEY, 20, T0 + WINDOW + 2_000);
        t.succeeded(KEY, T0 + WINDOW + 3_000);
        assertEquals(22, t.limit(KEY));

        // the raise overshot: the very next call is refused
        t.pushback(KEY, T0 + WINDOW + 4_000);

        assertEquals(10, t.limit(KEY), "min(22, 20 started in the window) / 2");
    }

    @Test
    public void test_successesWithoutALimitChangeNothing() {
        final ApiThrottle t = new ApiThrottle();
        start(t, KEY, 40, T0);

        t.succeeded(KEY, T0 + WINDOW + 1);

        assertNull(t.limit(KEY));
    }

    @Test
    public void test_keysAreIndependent() {
        final ApiThrottle t = new ApiThrottle();
        final String other = "2:ANTHROPIC_API_KEY";
        start(t, KEY, 40, T0);
        start(t, other, 40, T0);

        t.pushback(KEY, T0 + 1_000);

        assertEquals(20, t.limit(KEY));
        assertNull(t.limit(other));
        assertTrue(t.admit(other, T0 + 2_000));
    }
}
