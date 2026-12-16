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

import ai.metaheuristic.aws.license.AwsEntitlements;
import ai.metaheuristic.aws.license.AwsLicenseManagerUtils;
import ai.metaheuristic.aws.license.AwsLicenseSnapshot;
import ai.metaheuristic.aws.license.CheckoutOutcome;
import ai.metaheuristic.commons.spi.license.Feature;
import ai.metaheuristic.commons.spi.license.LicenseState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Exhaustive, Spring-less, AWS-SDK-less coverage of the cadence/grace/revocation core. Scripts
 * CheckoutOutcomes and an explicit clock; asserts the resulting snapshot's entitlements and bookkeeping.
 *
 * @author Serge
 */
@Execution(ExecutionMode.CONCURRENT)
public class AwsLicenseManagerUtilsTest {

    private static final String DIMENSION = "entitlement";
    // the MVP closure FeatureClosureResolver emits; JCONS is not in the vocabulary.
    private static final Set<String> CLOSURE = Set.of("MH.BATCH", "MH.LEGAL", "MH.RG");
    private static final Duration REVALIDATE = Duration.ofMinutes(30);
    private static final Duration GRACE = Duration.ofHours(72);
    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");
    private static final Function<Set<String>, Set<String>> MAPPER =
            AwsLicenseManagerUtils.mvpDimensionMapper(DIMENSION, CLOSURE);

    private static final Feature RG = new Feature("MH.RG");
    private static final Feature BATCH = new Feature("MH.BATCH");
    private static final Feature UNKNOWN = new Feature("MH.NOPE");

    private static AwsLicenseSnapshot apply(AwsLicenseSnapshot prev, CheckoutOutcome outcome, Instant now) {
        return AwsLicenseManagerUtils.applyOutcome(prev, outcome, now, REVALIDATE, GRACE, MAPPER);
    }

    private static AwsLicenseSnapshot grantedAt(Instant now) {
        return apply(null, new CheckoutOutcome.Granted(Set.of(DIMENSION), null), now);
    }

    @Test
    public void test_mvpMapper_knownDimension_expandsToClosure() {
        assertEquals(CLOSURE, MAPPER.apply(Set.of(DIMENSION)));
    }

    @Test
    public void test_mvpMapper_unknownDimension_empty() {
        assertEquals(Set.of(), MAPPER.apply(Set.of("something-else")));
    }

    @Test
    public void test_granted_fromNull_isValidWithClosure() {
        AwsLicenseSnapshot s = grantedAt(T0);
        AwsEntitlements e = s.entitlements();
        assertTrue(e.valid());
        assertEquals(LicenseState.VALID, e.state());
        assertTrue(e.has(RG));
        assertTrue(e.has(BATCH));
        assertFalse(e.has(UNKNOWN));
        assertEquals(T0, s.lastGoodInstant());
        assertEquals(T0.plus(REVALIDATE), s.nextRevalidateAt());
    }

    @Test
    public void test_granted_carriesExpiry() {
        Instant exp = T0.plus(Duration.ofDays(365));
        AwsLicenseSnapshot s = apply(null, new CheckoutOutcome.Granted(Set.of(DIMENSION), exp), T0);
        assertEquals(exp, s.entitlements().expiresAt().orElseThrow());
    }

    @Test
    public void test_granted_unmappedDimension_validButNoFeatures() {
        AwsLicenseSnapshot s = apply(null, new CheckoutOutcome.Granted(Set.of("other"), null), T0);
        assertTrue(s.entitlements().valid());
        assertFalse(s.entitlements().has(RG));
    }

    @Test
    public void test_revoked_isInvalidAndDropsLastGood() {
        AwsLicenseSnapshot good = grantedAt(T0);
        AwsLicenseSnapshot s = apply(good, new CheckoutOutcome.Revoked("grant-deleted"), T0.plus(REVALIDATE));
        assertFalse(s.entitlements().valid());
        assertEquals(LicenseState.REVOKED, s.entitlements().state());
        assertFalse(s.entitlements().has(RG));
        assertNull(s.lastGoodInstant());
    }

    @Test
    public void test_transient_withinGrace_staysValid() {
        AwsLicenseSnapshot good = grantedAt(T0);
        Instant now = T0.plus(Duration.ofHours(1));
        AwsLicenseSnapshot s = apply(good, new CheckoutOutcome.TransientFailure("timeout"), now);
        assertTrue(s.entitlements().valid());
        assertEquals(LicenseState.GRACE, s.entitlements().state());
        assertTrue(s.entitlements().has(RG));
        assertEquals(T0, s.lastGoodInstant());
    }

    @Test
    public void test_transient_justInsideGraceBoundary_stillValid() {
        AwsLicenseSnapshot good = grantedAt(T0);
        Instant justInside = T0.plus(GRACE).minusSeconds(1);
        AwsLicenseSnapshot s = apply(good, new CheckoutOutcome.TransientFailure("timeout"), justInside);
        assertTrue(s.entitlements().valid());
    }

    @Test
    public void test_transient_exactlyAtGraceEnd_failsClosed() {
        AwsLicenseSnapshot good = grantedAt(T0);
        AwsLicenseSnapshot s = apply(good, new CheckoutOutcome.TransientFailure("timeout"), T0.plus(GRACE));
        assertFalse(s.entitlements().valid());
        assertEquals(LicenseState.UNAVAILABLE, s.entitlements().state());
    }

    @Test
    public void test_transient_pastGrace_failsClosed() {
        AwsLicenseSnapshot good = grantedAt(T0);
        Instant past = T0.plus(GRACE).plusSeconds(1);
        AwsLicenseSnapshot s = apply(good, new CheckoutOutcome.TransientFailure("timeout"), past);
        assertFalse(s.entitlements().valid());
        assertEquals(LicenseState.UNAVAILABLE, s.entitlements().state());
        assertFalse(s.entitlements().has(RG));
    }

    @Test
    public void test_transient_noPriorGood_isNoLicense() {
        AwsLicenseSnapshot s = apply(null, new CheckoutOutcome.TransientFailure("timeout"), T0);
        assertFalse(s.entitlements().valid());
        assertEquals(LicenseState.NO_LICENSE, s.entitlements().state());
    }

    @Test
    public void test_revokedThenTransient_cannotResurrectViaGrace() {
        AwsLicenseSnapshot good = grantedAt(T0);
        AwsLicenseSnapshot revoked = apply(good, new CheckoutOutcome.Revoked("x"), T0.plus(Duration.ofMinutes(1)));
        AwsLicenseSnapshot s = apply(revoked, new CheckoutOutcome.TransientFailure("timeout"), T0.plus(Duration.ofMinutes(2)));
        assertFalse(s.entitlements().valid());
        assertEquals(LicenseState.NO_LICENSE, s.entitlements().state());
    }

    @Test
    public void test_grantedAfterGrace_recovers() {
        AwsLicenseSnapshot good = grantedAt(T0);
        AwsLicenseSnapshot failed = apply(good, new CheckoutOutcome.TransientFailure("t"), T0.plus(GRACE).plusSeconds(1));
        assertFalse(failed.entitlements().valid());
        Instant recover = T0.plus(GRACE).plus(Duration.ofHours(1));
        AwsLicenseSnapshot s = apply(failed, new CheckoutOutcome.Granted(Set.of(DIMENSION), null), recover);
        assertTrue(s.entitlements().valid());
        assertEquals(recover, s.lastGoodInstant());
        assertTrue(s.entitlements().has(RG));
    }
}
