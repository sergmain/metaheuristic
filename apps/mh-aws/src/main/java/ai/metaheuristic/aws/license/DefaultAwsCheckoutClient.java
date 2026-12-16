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
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.licensemanager.LicenseManagerClient;
import software.amazon.awssdk.services.licensemanager.model.CheckoutLicenseRequest;
import software.amazon.awssdk.services.licensemanager.model.CheckoutLicenseResponse;
import software.amazon.awssdk.services.licensemanager.model.CheckoutType;
import software.amazon.awssdk.services.licensemanager.model.EntitlementData;
import software.amazon.awssdk.services.licensemanager.model.EntitlementDataUnit;
import software.amazon.awssdk.services.licensemanager.model.NoEntitlementsAllowedException;
import software.amazon.awssdk.services.licensemanager.model.ResourceNotFoundException;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.UUID;

/**
 * The ONLY class that touches the AWS SDK. Performs one CheckoutLicense (PROVISIONAL, so it is a
 * liveness check that does not draw down billing - section 8.1) and classifies the result into a
 * CheckoutOutcome. A non-throwing response means the configured dimension is entitled (a missing
 * entitlement throws NoEntitlementsAllowedException), so the granted dimension set is taken from the
 * request and expiry is read from response.expiration(). Authoritative-negative exceptions map to
 * Revoked; every other SdkException (network / throttling / server) maps to TransientFailure so the
 * grace window (section 8.5) can absorb it.
 *
 * Compiles against the pinned SDK; not runtime-verified here (needs a Marketplace listing + a grant).
 *
 * @author Serge
 */
public class DefaultAwsCheckoutClient implements AwsCheckoutClient {

    private final LicenseManagerClient client;
    private final AwsLicenseConfig config;

    public DefaultAwsCheckoutClient(LicenseManagerClient client, AwsLicenseConfig config) {
        this.client = client;
        this.config = config;
    }

    @Override
    public CheckoutOutcome checkout() {
        try {
            final EntitlementData entitlement = EntitlementData.builder()
                    .name(config.dimension())
                    .unit(EntitlementDataUnit.NONE)
                    .build();

            final CheckoutLicenseRequest request = CheckoutLicenseRequest.builder()
                    .productSKU(config.productSku())
                    .keyFingerprint(config.issuerFingerprint())
                    .checkoutType(CheckoutType.PROVISIONAL)
                    .entitlements(entitlement)
                    .clientToken(UUID.randomUUID().toString())
                    .build();

            final CheckoutLicenseResponse response = client.checkoutLicense(request);

            return new CheckoutOutcome.Granted(Set.of(config.dimension()), parseExpiration(response.expiration()));
        }
        catch (NoEntitlementsAllowedException | ResourceNotFoundException e) {
            // AWS authoritatively denies the entitlement -> revoked, never grace
            return new CheckoutOutcome.Revoked(e.getClass().getSimpleName());
        }
        catch (SdkException e) {
            // network / throttling / server / cross-partition -> retryable, absorbed by the grace window
            return new CheckoutOutcome.TransientFailure(e.getClass().getSimpleName());
        }
    }

    private static @Nullable Instant parseExpiration(@Nullable String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(iso);
        }
        catch (DateTimeParseException e) {
            return null;
        }
    }
}
