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

import ai.metaheuristic.threea.spi.MhDispatcherCredentialRequest;
import org.jspecify.annotations.Nullable;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.identity.spi.AwsCredentialsIdentity;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

/**
 * plan 079, Phase 20 - what the tests of the {@code iam} mechanism share: a task role's temporary credentials (made up,
 * nothing on AWS), a clock that is moved by hand, the real {@link IamDispatcherCredentialProvider} signing with them,
 * and a fake STS that answers as STS does.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
final class IamTestSigning {

    static final String REGION = "us-east-1";
    static final String STS = "https://sts.us-east-1.amazonaws.com/";
    static final String DISPATCHER = "https://mh.079-iam.test";
    static final Instant T0 = Instant.parse("2026-12-15T12:00:00Z");

    static final String PROCESSOR_SESSION = "arn:aws:sts::079000000020:assumed-role/mh-processor/1f2e3d4c5b6a";
    static final String PROCESSOR_ROLE = "arn:aws:iam::079000000020:role/mh-processor";

    static final AwsSessionCredentials CREDENTIALS = AwsSessionCredentials.create("ASIA079EXAMPLE00001", "made-up-secret-1", "made-up-session-token-1");

    private IamTestSigning() {
    }

    /** A clock moved by hand. */
    static final class MovableClock extends Clock {
        private final AtomicReference<Instant> now;

        MovableClock(Instant start) {
            this.now = new AtomicReference<>(start);
        }

        void move(Duration by) {
            now.updateAndGet(i -> i.plus(by));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }

    /** STS as the Dispatcher sees it: records what it was sent, answers what it is told to. */
    static final class FakeSts implements StsGateway {
        final List<IamSignedRequest> received = new CopyOnWriteArrayList<>();
        volatile int status = 200;
        volatile String body = answerFor(PROCESSOR_SESSION);
        volatile @Nullable IOException failure = null;

        @Override
        public Answer send(IamSignedRequest request) throws IOException {
            received.add(request);
            if (failure != null) {
                throw failure;
            }
            return new Answer(status, body);
        }
    }

    /** STS's answer to {@code GetCallerIdentity} for a caller. */
    static String answerFor(String callerArn) {
        return """
                <GetCallerIdentityResponse xmlns="https://sts.amazonaws.com/doc/2011-06-15/">
                  <GetCallerIdentityResult>
                    <Arn>%s</Arn>
                    <UserId>AROA079EXAMPLE:1f2e3d4c5b6a</UserId>
                    <Account>079000000020</Account>
                  </GetCallerIdentityResult>
                  <ResponseMetadata>
                    <RequestId>01234567-89ab-cdef-0123-456789abcdef</RequestId>
                  </ResponseMetadata>
                </GetCallerIdentityResponse>
                """.formatted(callerArn);
    }

    static IamDispatcherCredentialProvider provider(Clock clock) {
        return provider(clock, STS);
    }

    static IamDispatcherCredentialProvider provider(Clock clock, String stsEndpoint) {
        return new IamDispatcherCredentialProvider(() -> CREDENTIALS, () -> new IamProperties.Sts(REGION, stsEndpoint), clock);
    }

    static IamDispatcherCredentialProvider provider(Clock clock, AtomicReference<AwsCredentialsIdentity> credentials) {
        return new IamDispatcherCredentialProvider(credentials::get, () -> new IamProperties.Sts(REGION, STS), clock);
    }

    /** The whole {@code Authorization} header a Processor sends to {@link #DISPATCHER}. */
    static String header(IamDispatcherCredentialProvider provider, String dispatcherUrl) {
        return provider.authorizationHeader(new MhDispatcherCredentialRequest(dispatcherUrl, null, null));
    }

    /** The part after the scheme. */
    static String encoded(String header) {
        return header.substring(IamSignedRequest.SCHEME.length() + 1);
    }
}
