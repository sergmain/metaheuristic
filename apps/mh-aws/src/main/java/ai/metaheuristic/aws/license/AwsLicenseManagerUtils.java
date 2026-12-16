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
package ai.metaheuristic.aws.license;

import ai.metaheuristic.commons.spi.license.LicenseState;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.function.Function;

/**
 * Pure cadence / grace / revocation logic for the AWS backend - no AWS SDK type, no Spring - so the
 * fail-open window (section 8.5) is exhaustively unit-testable by feeding scripted CheckoutOutcomes and
 * an explicit clock. Every method is a static function of its inputs.
 *
 * Transition rules (Appendix E states):
 *   Granted          -> VALID, refresh lastGoodInstant=now.
 *   Revoked          -> REVOKED and DROP lastGoodInstant (authoritative: grace must not resurrect it).
 *   TransientFailure -> within [lastGood, lastGood+grace): GRACE (valid, last-good set);
 *                       otherwise UNAVAILABLE, or NO_LICENSE when there was never a success.
 *
 * @author Serge
 */
public final class AwsLicenseManagerUtils {

    private AwsLicenseManagerUtils() {
    }

    /**
     * MVP dimension -> feature-key mapper (section 5.2 boundary expansion, Appendix D/J): the single
     * entitled dimension expands to the already-closed feature-key set. Returned as a Function so the
     * proprietary FeatureClosureResolver can replace it later without touching the source or the core.
     */
    public static Function<Set<String>, Set<String>> mvpDimensionMapper(String dimension, Set<String> closure) {
        final Set<String> frozenClosure = Set.copyOf(closure);
        return entitledDimensions -> entitledDimensions.contains(dimension) ? frozenClosure : Set.of();
    }

    public static AwsLicenseSnapshot applyOutcome(
            @Nullable AwsLicenseSnapshot prev,
            CheckoutOutcome outcome,
            Instant now,
            Duration revalidateInterval,
            Duration graceWindow,
            Function<Set<String>, Set<String>> dimensionToFeatureNames) {

        final Instant nextRevalidateAt = now.plus(revalidateInterval);
        final Instant prevLastGood = prev == null ? null : prev.lastGoodInstant();

        return switch (outcome) {
            case CheckoutOutcome.Granted g -> {
                final Set<String> names = dimensionToFeatureNames.apply(g.entitledDimensions());
                yield new AwsLicenseSnapshot(AwsEntitlements.valid(names, g.expiry()), now, nextRevalidateAt);
            }
            case CheckoutOutcome.Revoked _ -> {
                // authoritative negative: clear lastGood so a following TransientFailure cannot fall into grace
                yield new AwsLicenseSnapshot(AwsEntitlements.invalid(LicenseState.REVOKED), null, nextRevalidateAt);
            }
            case CheckoutOutcome.TransientFailure _ -> {
                if (prevLastGood != null && now.isBefore(prevLastGood.plus(graceWindow))) {
                    final AwsEntitlements last = prev.entitlements();
                    final AwsEntitlements grace = AwsEntitlements.grace(last.grantedNames(), last.expiresAt().orElse(null));
                    // keep the ORIGINAL lastGood so the grace window keeps counting from the last success
                    yield new AwsLicenseSnapshot(grace, prevLastGood, nextRevalidateAt);
                }
                final LicenseState st = prevLastGood == null ? LicenseState.NO_LICENSE : LicenseState.UNAVAILABLE;
                yield new AwsLicenseSnapshot(AwsEntitlements.invalid(st), prevLastGood, nextRevalidateAt);
            }
        };
    }
}
