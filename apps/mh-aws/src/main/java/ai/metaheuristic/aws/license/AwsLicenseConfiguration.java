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

import ai.metaheuristic.commons.spi.license.LicenseSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.licensemanager.LicenseManagerClient;

import java.time.Clock;
import java.time.Instant;
import java.util.Set;

/**
 * Backend selection for Scenario A: binds {@link AwsLicenseManagerSource} to the {@code aws-lm}
 * profile (design section 10).
 *
 * <p>Kept out of {@code AwsLicenseManagerSource} itself so that class stays Spring-free and its
 * cadence/grace logic remains testable without a context.
 *
 * <p>❗ Exactly one licence backend is active per dispatcher. {@code aws-lm} and {@code internal-lm}
 * are mutually exclusive by construction: each declares its own bean positively, and a dispatcher
 * with neither has no {@code LicenseSource} at all and will not start.
 *
 * @author Sergio Lissner
 */
@Configuration
@Profile("dispatcher & aws-lm")
@EnableConfigurationProperties(AwsLicenseProperties.class)
@Slf4j
public class AwsLicenseConfiguration {

    /**
     * The dimension -> capability closure. ❗ ISV knowledge, deliberately NOT configurable: on this
     * backend AWS is the authority, and a customer who could edit the closure would be granting
     * themselves capabilities the entitlement never covered — the same self-signing problem the
     * offline path has, but here it would defeat the authority outright.
     *
     * <p>One entitled dimension maps to the whole product (Appendix D): a Marketplace subscription
     * is not sold per-capability.
     */
    private static final Set<String> CLOSURE =
            Set.of("MH.RG", "MH.LEGAL", "MH.BATCH");

    @Bean
    public LicenseManagerClient licenseManagerClient(AwsLicenseProperties props) {
        return LicenseManagerClient.builder().region(Region.of(props.getRegion())).build();
    }

    @Bean
    public AwsCheckoutClient awsCheckoutClient(LicenseManagerClient client, AwsLicenseProperties props) {
        return new DefaultAwsCheckoutClient(client, props.toConfig());
    }

    @Bean
    public LicenseSource licenseSource(AwsCheckoutClient checkoutClient, AwsLicenseProperties props) {
        final AwsLicenseConfig config = props.toConfig();
        log.info("Initializing the AWS License Manager backend, dimension: {}, revalidate: {}, grace: {}",
                config.dimension(), config.revalidateInterval(), config.graceWindow());
        return new AwsLicenseManagerSource(
                config,
                checkoutClient,
                AwsLicenseManagerUtils.mvpDimensionMapper(config.dimension(), CLOSURE),
                () -> Instant.now(Clock.systemUTC()));
    }
}
