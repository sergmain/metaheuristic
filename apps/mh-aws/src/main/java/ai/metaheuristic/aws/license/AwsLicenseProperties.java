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

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Binding for the mh.license.aws.* keys (design Appendix C). Kept separate from
 * {@link AwsLicenseConfig}, which stays a plain validated record so the cadence/grace core remains
 * Spring-free.
 *
 * @author Sergio Lissner
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "mh.license.aws")
public class AwsLicenseProperties {

    /** Entitled dimension API name. Immutable once the Marketplace listing is published. */
    private String dimension = "entitlement";

    private String region = "us-east-1";

    private String productSku = "";

    private String issuerFingerprint = "";

    private Duration checkoutTtl = Duration.ofHours(1);

    private Duration revalidateInterval = Duration.ofMinutes(15);

    /** How long a cached entitlement keeps working while AWS is unreachable (design 8.5). */
    private Duration graceWindow = Duration.ofHours(72);

    public AwsLicenseConfig toConfig() {
        return new AwsLicenseConfig(
                dimension, checkoutTtl, revalidateInterval, graceWindow, productSku, issuerFingerprint);
    }
}
