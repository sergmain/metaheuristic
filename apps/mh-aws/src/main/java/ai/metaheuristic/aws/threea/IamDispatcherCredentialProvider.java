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

import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.threea.spi.MhDispatcherCredentialProvider;
import ai.metaheuristic.threea.spi.MhDispatcherCredentialRequest;
import org.jspecify.annotations.Nullable;
import software.amazon.awssdk.http.ContentStreamProvider;
import software.amazon.awssdk.http.SdkHttpMethod;
import software.amazon.awssdk.http.SdkHttpRequest;
import software.amazon.awssdk.http.auth.aws.signer.AwsV4HttpSigner;
import software.amazon.awssdk.http.auth.spi.signer.HttpSigner;
import software.amazon.awssdk.http.auth.spi.signer.SignedRequest;
import software.amazon.awssdk.identity.spi.AwsCredentialsIdentity;
import software.amazon.awssdk.identity.spi.AwsSessionCredentialsIdentity;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * plan 079, item 20 - Processor side of the {@code iam} mechanism ({@code authType: iam} in the dispatcher lookup): the
 * {@code Authorization} header is an STS {@code GetCallerIdentity} request signed with the task's IAM role, taken from
 * the default credentials chain - no secret in the Processor's configuration. The lookup's REST username and password
 * are not used.
 *
 * <p>A signed request is valid for 15 minutes and the Dispatcher caches the identity STS gave for it, so the header is
 * reused for {@link #REUSE} per Dispatcher and signed again after that, or at once when the chain hands out other
 * credentials (a rotated task role session).
 *
 * <p>Error code prefix: {@code 05.102.} (unique to this class).
 */
public final class IamDispatcherCredentialProvider implements MhDispatcherCredentialProvider {

    /** How long one signed request is sent - well inside the 15 minutes STS accepts it. */
    static final Duration REUSE = Duration.ofMinutes(5);

    private record Signed(String header, Instant signedAt, String accessKeyId, @Nullable String sessionToken) {}

    private final Supplier<? extends AwsCredentialsIdentity> credentials;
    private final Supplier<IamProperties.Sts> sts;
    private final Clock clock;
    private final Map<String, Signed> signedByServerId = new ConcurrentHashMap<>();
    private volatile IamProperties.@Nullable Sts resolvedSts = null;

    /**
     * @param credentials the task role's credentials - the default credentials chain
     * @param sts         the STS endpoint and region, asked for once, at the first signing
     */
    public IamDispatcherCredentialProvider(Supplier<? extends AwsCredentialsIdentity> credentials, Supplier<IamProperties.Sts> sts, Clock clock) {
        this.credentials = credentials;
        this.sts = sts;
        this.clock = clock;
    }

    @Override
    public String authType() {
        return EnumsApi.AuthType.iam.name();
    }

    @Override
    public String authorizationHeader(MhDispatcherCredentialRequest request) {
        final String serverId = IamSignedRequest.serverIdOf(request.dispatcherUrl());
        final AwsCredentialsIdentity identity = credentials.get();
        final String sessionToken = identity instanceof AwsSessionCredentialsIdentity s ? s.sessionToken() : null;
        final Instant now = clock.instant();
        final Signed cached = signedByServerId.get(serverId);
        if (cached != null && cached.accessKeyId().equals(identity.accessKeyId()) && Objects.equals(cached.sessionToken(), sessionToken)
            && !now.isBefore(cached.signedAt()) && now.isBefore(cached.signedAt().plus(REUSE))) {
            return cached.header();
        }
        final Signed signed = new Signed(IamSignedRequest.SCHEME + " " + sign(identity, serverId).encode(), now, identity.accessKeyId(), sessionToken);
        signedByServerId.put(serverId, signed);
        return signed.header();
    }

    /** {@code GetCallerIdentity} for the endpoint, signed (SigV4, service {@code sts}) with {@value IamSignedRequest#SERVER_ID_HEADER}. */
    IamSignedRequest sign(AwsCredentialsIdentity identity, String serverId) {
        final IamProperties.Sts endpoint = sts();
        final SdkHttpRequest httpRequest = SdkHttpRequest.builder()
                .method(SdkHttpMethod.POST)
                .uri(URI.create(endpoint.endpoint()))
                .putHeader("Content-Type", IamSignedRequest.CONTENT_TYPE)
                .putHeader(IamSignedRequest.SERVER_ID_HEADER, serverId)
                .build();
        final SignedRequest signed = AwsV4HttpSigner.create().sign(r -> r
                .identity(identity)
                .request(httpRequest)
                .payload(ContentStreamProvider.fromUtf8String(IamSignedRequest.GET_CALLER_IDENTITY_BODY))
                .putProperty(AwsV4HttpSigner.SERVICE_SIGNING_NAME, "sts")
                .putProperty(AwsV4HttpSigner.REGION_NAME, endpoint.region())
                .putProperty(HttpSigner.SIGNING_CLOCK, clock));
        return new IamSignedRequest(SdkHttpMethod.POST.name(), endpoint.endpoint(), signed.request().headers(), IamSignedRequest.GET_CALLER_IDENTITY_BODY);
    }

    private IamProperties.Sts sts() {
        IamProperties.Sts s = resolvedSts;
        if (s == null) {
            s = sts.get();
            resolvedSts = s;
        }
        return s;
    }
}
