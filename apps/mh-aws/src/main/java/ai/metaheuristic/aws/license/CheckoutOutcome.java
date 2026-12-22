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

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Set;

/**
 * Result of one AWS License Manager CheckoutLicense attempt, expressed WITHOUT any AWS SDK type so the
 * cadence/grace core (AwsLicenseManagerUtils) stays pure and unit-testable. The SDK seam
 * (AwsCheckoutClient / DefaultAwsCheckoutClient) is the only place that translates SDK responses and
 * exceptions into these three cases.
 *
 * Granted          - AWS returned a live entitlement (authoritative positive).
 * Revoked          - AWS authoritatively says there is no entitlement (grant deleted / not allowed).
 *                    MUST NOT enter the fail-open grace window (section 8.5).
 * TransientFailure - network / throttling / server / cross-partition seam. Absorbed by the grace window.
 *
 * @author Serge
 */
public sealed interface CheckoutOutcome {

    record Granted(Set<String> entitledDimensions, @Nullable Instant expiry) implements CheckoutOutcome {
        public Granted {
            entitledDimensions = Set.copyOf(entitledDimensions);
        }
    }

    record Revoked(String reason) implements CheckoutOutcome {}

    record TransientFailure(String reason) implements CheckoutOutcome {}
}
