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

/**
 * Immutable cache cell held in an AtomicReference by AwsLicenseManagerSource. Carries the current
 * entitlements plus the two instants the cadence/grace logic reads: lastGoodInstant (when the last
 * Granted checkout happened; null until the first success and after an authoritative Revoked) and
 * nextRevalidateAt (when to attempt the next CheckoutLicense).
 *
 * @author Serge
 */
public record AwsLicenseSnapshot(
        AwsEntitlements entitlements,
        @Nullable Instant lastGoodInstant,
        Instant nextRevalidateAt) {
}
