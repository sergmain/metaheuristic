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
package ai.metaheuristic.legal.aws;

import ai.metaheuristic.aws.license.*;
import ai.metaheuristic.commons.spi.license.Entitlements;
import ai.metaheuristic.commons.spi.license.Feature;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Spring-less, AWS-SDK-less coverage of the source's cadence orchestration: a scripted AwsCheckoutClient
 * counts calls, a mutable clock drives time. Verifies reuse-within-cadence skips the seam, re-checkout
 * fires after the interval, and both grace outcomes are reachable end-to-end through current().
 *
 * @author Serge
 */
@Execution(ExecutionMode.CONCURRENT)
public class AwsLicenseManagerSourceTest {

    private static final String DIMENSION = "entitlement";
    // the MVP closure FeatureClosureResolver emits; JCONS is not in the vocabulary.
    private static final Set<String> CLOSURE = Set.of("MH.BATCH", "MH.LEGAL", "MH.RG");
    private static final Feature RG = new Feature("MH.RG");
    private static final Duration REVALIDATE = Duration.ofMinutes(30);
    private static final Duration GRACE = Duration.ofHours(72);
    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    private static AwsLicenseConfig config() {
        return new AwsLicenseConfig(DIMENSION, Duration.ofMinutes(15), REVALIDATE, GRACE, "sku-1", "fp-1");
    }

    private static Function<Set<String>, Set<String>> mapper() {
        return AwsLicenseManagerUtils.mvpDimensionMapper(DIMENSION, CLOSURE);
    }

    /** Scripted seam: pops a queued outcome per call, counting invocations. */
    private static final class ScriptedClient implements AwsCheckoutClient {
        final Deque<CheckoutOutcome> script = new ArrayDeque<>();
        final AtomicInteger calls = new AtomicInteger();
        @Override public CheckoutOutcome checkout() {
            calls.incrementAndGet();
            return script.isEmpty() ? new CheckoutOutcome.TransientFailure("empty") : script.pop();
        }
    }

    @Test
    public void test_firstCall_checksOut_andIsValid() {
        ScriptedClient seam = new ScriptedClient();
        seam.script.add(new CheckoutOutcome.Granted(Set.of(DIMENSION), null));
        AwsLicenseManagerSource src = new AwsLicenseManagerSource(config(), seam, mapper(), () -> T0);

        Entitlements e = src.current();
        assertTrue(e.valid());
        assertTrue(e.has(RG));
        assertEquals(1, seam.calls.get());
    }

    @Test
    public void test_secondCall_withinCadence_reusesWithoutCheckout() {
        ScriptedClient seam = new ScriptedClient();
        seam.script.add(new CheckoutOutcome.Granted(Set.of(DIMENSION), null));
        AtomicReference<Instant> now = new AtomicReference<>(T0);
        AwsLicenseManagerSource src = new AwsLicenseManagerSource(config(), seam, mapper(), now::get);

        src.current();
        now.set(T0.plus(Duration.ofMinutes(10)));
        Entitlements e = src.current();

        assertTrue(e.valid());
        assertEquals(1, seam.calls.get());
    }

    @Test
    public void test_afterCadence_rechecksOut() {
        ScriptedClient seam = new ScriptedClient();
        seam.script.add(new CheckoutOutcome.Granted(Set.of(DIMENSION), null));
        seam.script.add(new CheckoutOutcome.Granted(Set.of(DIMENSION), null));
        AtomicReference<Instant> now = new AtomicReference<>(T0);
        AwsLicenseManagerSource src = new AwsLicenseManagerSource(config(), seam, mapper(), now::get);

        src.current();
        now.set(T0.plus(REVALIDATE).plusSeconds(1));
        src.current();

        assertEquals(2, seam.calls.get());
    }

    @Test
    public void test_transientAfterGood_withinGrace_staysValidThroughCurrent() {
        ScriptedClient seam = new ScriptedClient();
        seam.script.add(new CheckoutOutcome.Granted(Set.of(DIMENSION), null));
        seam.script.add(new CheckoutOutcome.TransientFailure("timeout"));
        AtomicReference<Instant> now = new AtomicReference<>(T0);
        AwsLicenseManagerSource src = new AwsLicenseManagerSource(config(), seam, mapper(), now::get);

        assertTrue(src.current().valid());
        now.set(T0.plus(REVALIDATE).plusSeconds(1));
        Entitlements e = src.current();
        assertTrue(e.valid());
        assertTrue(e.has(RG));
    }

    @Test
    public void test_transientAfterGood_pastGrace_failsClosedThroughCurrent() {
        ScriptedClient seam = new ScriptedClient();
        seam.script.add(new CheckoutOutcome.Granted(Set.of(DIMENSION), null));
        seam.script.add(new CheckoutOutcome.TransientFailure("timeout"));
        AtomicReference<Instant> now = new AtomicReference<>(T0);
        AwsLicenseManagerSource src = new AwsLicenseManagerSource(config(), seam, mapper(), now::get);

        assertTrue(src.current().valid());
        now.set(T0.plus(GRACE).plusSeconds(1));
        assertFalse(src.current().valid());
    }
}
