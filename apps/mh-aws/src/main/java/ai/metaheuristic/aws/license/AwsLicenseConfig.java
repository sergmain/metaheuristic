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

import java.time.Duration;

/**
 * Backend configuration for the AWS License Manager source (Appendix C, the mh.license.aws.* keys). A
 * plain record so the cadence/grace core stays free of Spring; the @ConfigurationProperties binding
 * that populates it is the section-10 backend-selection wiring, deferred. checkoutTtl is kept for
 * fidelity to the config surface; the MVP re-checkout cadence is driven by revalidateInterval.
 *
 * @author Serge
 */
public record AwsLicenseConfig(
        String dimension,
        Duration checkoutTtl,
        Duration revalidateInterval,
        Duration graceWindow,
        String productSku,
        String issuerFingerprint) {

    public AwsLicenseConfig {
        if (dimension == null || dimension.isBlank()) {
            throw new IllegalArgumentException("255.010 mh.license.aws.dimension must be non-blank");
        }
        if (revalidateInterval == null || revalidateInterval.isNegative() || revalidateInterval.isZero()) {
            throw new IllegalArgumentException("255.020 mh.license.aws.revalidate-interval must be positive");
        }
        if (graceWindow == null || graceWindow.isNegative()) {
            throw new IllegalArgumentException("255.030 mh.license.aws.grace-window must be zero or positive");
        }
    }
}
