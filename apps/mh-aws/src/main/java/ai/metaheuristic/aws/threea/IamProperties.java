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

package ai.metaheuristic.aws.threea;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

import java.util.function.Supplier;

/**
 * plan 079, item 20: the values of the {@code iam} mechanism -
 * <pre>
 * mh.3a.iam.enabled        Dispatcher: true to accept machines signed in with their IAM role (default false)
 * mh.3a.iam.server-id      Dispatcher: its URL as the Processors' dispatcher lookup names it - the X-MH-Server-ID it accepts
 * mh.3a.iam.sts-region     both sides: the region of the STS endpoint; default - the AWS region of the task (AWS_REGION)
 * mh.3a.iam.sts-endpoint   both sides: the STS endpoint; default - https://sts.&lt;sts-region&gt;.amazonaws.com/
 * </pre>
 * Through the STS VPC interface endpoint with private DNS, the regional host resolves to the VPC endpoint - the default
 * endpoint needs no change there. Both sides must name the same endpoint: the Processor signs for its host, the
 * Dispatcher sends the request only there.
 *
 * <p>Error code prefix: {@code 05.107.} (unique to this class).
 */
public record IamProperties(boolean enabled, @Nullable String serverId, @Nullable String stsRegion, @Nullable String stsEndpoint) {

    public static final String PREFIX = "mh.3a.iam";

    /** The STS endpoint and the region a request is signed for. */
    public record Sts(String region, String endpoint) {}

    public static IamProperties bind(Environment environment) {
        return Binder.get(environment).bind(PREFIX, IamProperties.class).orElse(new IamProperties(false, null, null, null));
    }

    /** The STS endpoint, normalized; the region from {@code sts-region}, else from the AWS region chain. */
    public Sts sts(Supplier<@Nullable String> awsRegion) {
        final String region = stsRegion != null && !stsRegion.isBlank() ? stsRegion.strip() : awsRegion.get();
        if (region == null || region.isBlank()) {
            throw new IllegalStateException("05.107.010 no region for STS - set " + PREFIX + ".sts-region or AWS_REGION");
        }
        final String endpoint = stsEndpoint != null && !stsEndpoint.isBlank() ? stsEndpoint : "https://sts." + region + ".amazonaws.com/";
        return new Sts(region, IamSignedRequest.normalizedUrl(endpoint));
    }

    /** The Dispatcher's server ID - required when the mechanism is enabled. */
    public String requiredServerId() {
        if (serverId == null || serverId.isBlank()) {
            throw new IllegalStateException("05.107.020 " + PREFIX + ".enabled is true, but " + PREFIX
                    + ".server-id isn't set - it must be the Dispatcher's URL as the Processors' dispatcher lookup names it");
        }
        return IamSignedRequest.serverIdOf(serverId);
    }
}
