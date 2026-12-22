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

import ai.metaheuristic.commons.spi.license.Entitlements;
import ai.metaheuristic.commons.spi.license.LicenseSource;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Scenario A (Appendix B): the LicenseSource backed by AWS License Manager. License authority is AWS;
 * there is no vendor keypair and no license file on this path, and this bean is absent from standalone
 * / air-gapped installs. All AWS SDK access is isolated behind the AwsCheckoutClient seam, so this
 * class holds only cadence orchestration: reuse the cached snapshot until nextRevalidateAt, otherwise
 * re-checkout and fold the outcome through the pure AwsLicenseManagerUtils.applyOutcome.
 *
 * Thread-safety (Appendix F): the snapshot lives in an AtomicReference and is always an immutable
 * value; concurrent callers past the cadence may each re-checkout, and the last write wins.
 *
 * Backend-selection wiring (@Profile("aws-lm") + @ConfigurationProperties("mh.license.aws")) is the
 * section-10 step and is deliberately kept out of this class so the logic stays Spring-free.
 *
 * @author Serge
 */
public class AwsLicenseManagerSource implements LicenseSource {

    private final AwsLicenseConfig config;
    private final AwsCheckoutClient checkoutClient;
    private final Function<Set<String>, Set<String>> dimensionToFeatureNames;
    private final Supplier<Instant> clock;
    private final AtomicReference<@Nullable AwsLicenseSnapshot> ref = new AtomicReference<>();

    public AwsLicenseManagerSource(
            AwsLicenseConfig config,
            AwsCheckoutClient checkoutClient,
            Function<Set<String>, Set<String>> dimensionToFeatureNames,
            Supplier<Instant> clock) {
        this.config = config;
        this.checkoutClient = checkoutClient;
        this.dimensionToFeatureNames = dimensionToFeatureNames;
        this.clock = clock;
    }

    @Override
    public Entitlements current() {
        final Instant now = clock.get();
        final AwsLicenseSnapshot prev = ref.get();
        if (prev != null && now.isBefore(prev.nextRevalidateAt())) {
            return prev.entitlements();
        }
        final CheckoutOutcome outcome = checkoutClient.checkout();
        final AwsLicenseSnapshot next = AwsLicenseManagerUtils.applyOutcome(
                prev, outcome, now, config.revalidateInterval(), config.graceWindow(), dimensionToFeatureNames);
        ref.set(next);
        return next.entitlements();
    }
}
