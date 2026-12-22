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

import ai.metaheuristic.ai.processor.ProcessorAndCoreData;
import ai.metaheuristic.ai.sec.DispatcherCredentialService;
import ai.metaheuristic.ai.sec.PasswordDispatcherCredentialProvider;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupExtendedParams;
import ai.metaheuristic.ai.yaml.dispatcher_lookup.DispatcherLookupParamsYaml;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.commons.dispatcher_schedule.DispatcherSchedule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.identity.spi.AwsCredentialsIdentity;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 20 - Processor side of the {@code iam} mechanism: the header is a {@code GetCallerIdentity} signed
 * with the task role for the configured STS endpoint, naming the Dispatcher in a signed {@code X-MH-Server-ID}; it is
 * reused for five minutes per Dispatcher, signed again after that or for new credentials; a Processor whose lookup says
 * {@code authType: iam} sends it on every Dispatcher call. Real AWS SDK signer, made-up credentials, no AWS.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class IamDispatcherCredentialProviderTest {

    @Test
    public void test_theHeaderIsASignedGetCallerIdentity() {
        final IamDispatcherCredentialProvider provider = IamTestSigning.provider(new IamTestSigning.MovableClock(IamTestSigning.T0));
        assertEquals("iam", provider.authType());

        final String header = IamTestSigning.header(provider, IamTestSigning.DISPATCHER + "/");
        assertTrue(header.startsWith("MH-AWS-IAM "), header);

        final IamSignedRequest request = IamSignedRequest.decode(IamTestSigning.encoded(header));
        assertEquals("POST", request.method());
        assertEquals(IamTestSigning.STS, request.url());
        assertEquals("Action=GetCallerIdentity&Version=2011-06-15", request.body());
        assertEquals(List.of("https://mh.079-iam.test"), request.header("X-MH-Server-ID"), "PHASE #20: the Dispatcher's URL as the lookup names it");
        assertEquals(List.of("20261215T120000Z"), request.header("X-Amz-Date"));
        assertEquals(List.of("made-up-session-token-1"), request.header("X-Amz-Security-Token"), "PHASE #20: a role's temporary credentials");
        assertEquals(List.of("sts.us-east-1.amazonaws.com"), request.header("Host"));

        final String authorization = request.header("Authorization").getFirst();
        assertTrue(authorization.startsWith("AWS4-HMAC-SHA256 Credential=ASIA079EXAMPLE00001/20261215/us-east-1/sts/aws4_request"), authorization);
        final List<String> signed = IamRequestVerifier.signedHeadersOf(authorization);
        assertTrue(signed.containsAll(List.of("host", "x-amz-date", "x-mh-server-id")), "PHASE #20: the server ID is signed: " + signed);
        assertFalse(header.contains("made-up-secret-1"), "PHASE #20: the secret key never travels");
    }

    @Test
    public void test_theHeaderIsReusedForFiveMinutes() {
        final IamTestSigning.MovableClock clock = new IamTestSigning.MovableClock(IamTestSigning.T0);
        final IamDispatcherCredentialProvider provider = IamTestSigning.provider(clock);
        final String first = IamTestSigning.header(provider, IamTestSigning.DISPATCHER);

        clock.move(IamDispatcherCredentialProvider.REUSE.minusSeconds(1));
        assertEquals(first, IamTestSigning.header(provider, IamTestSigning.DISPATCHER), "PHASE #20: the Dispatcher asks STS once for it");

        clock.move(Duration.ofSeconds(1));
        final String second = IamTestSigning.header(provider, IamTestSigning.DISPATCHER);
        assertNotEquals(first, second, "PHASE #20: signed again after five minutes");
        assertEquals(List.of("20261215T120500Z"), IamSignedRequest.decode(IamTestSigning.encoded(second)).header("X-Amz-Date"));
    }

    @Test
    public void test_newCredentialsAreSignedAtOnce() {
        final AtomicReference<AwsCredentialsIdentity> credentials = new AtomicReference<>(IamTestSigning.CREDENTIALS);
        final IamDispatcherCredentialProvider provider = IamTestSigning.provider(new IamTestSigning.MovableClock(IamTestSigning.T0), credentials);
        final String first = IamTestSigning.header(provider, IamTestSigning.DISPATCHER);

        credentials.set(AwsSessionCredentials.create("ASIA079EXAMPLE00001", "made-up-secret-1", "made-up-session-token-2"));
        final String second = IamTestSigning.header(provider, IamTestSigning.DISPATCHER);

        assertNotEquals(first, second, "PHASE #20: a rotated role session signs a new request");
        assertEquals(List.of("made-up-session-token-2"), IamSignedRequest.decode(IamTestSigning.encoded(second)).header("X-Amz-Security-Token"));
    }

    @Test
    public void test_eachDispatcherHasItsOwnServerId() {
        final IamDispatcherCredentialProvider provider = IamTestSigning.provider(new IamTestSigning.MovableClock(IamTestSigning.T0));

        final IamSignedRequest one = IamSignedRequest.decode(IamTestSigning.encoded(IamTestSigning.header(provider, "https://one.079-iam.test")));
        final IamSignedRequest two = IamSignedRequest.decode(IamTestSigning.encoded(IamTestSigning.header(provider, "http://two.079-iam.test:8080/")));

        assertEquals(List.of("https://one.079-iam.test"), one.header("X-MH-Server-ID"));
        assertEquals(List.of("http://two.079-iam.test:8080"), two.header("X-MH-Server-ID"));
    }

    @Test
    public void test_noRegionFailsAtTheFirstSigning() {
        final IamDispatcherCredentialProvider provider = new IamDispatcherCredentialProvider(() -> IamTestSigning.CREDENTIALS,
                () -> new IamProperties(false, null, null, null).sts(() -> null), new IamTestSigning.MovableClock(IamTestSigning.T0));

        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> IamTestSigning.header(provider, IamTestSigning.DISPATCHER));
        assertTrue(String.valueOf(e.getMessage()).startsWith("05.107.010"), e.getMessage());
    }

    @Test
    public void test_aProcessorWithAuthTypeIamSendsTheHeaderOnEveryCall() {
        final DispatcherCredentialService service = new DispatcherCredentialService(List.of(
                new PasswordDispatcherCredentialProvider(), IamTestSigning.provider(new IamTestSigning.MovableClock(IamTestSigning.T0))));
        final AtomicInteger asked = new AtomicInteger();
        final Function<DispatcherLookupParamsYaml.DispatcherLookup, String> resolver = lookup -> {
            asked.incrementAndGet();
            return service.authorizationHeader(lookup);
        };

        final DispatcherLookupParamsYaml.DispatcherLookup iam = new DispatcherLookupParamsYaml.DispatcherLookup();
        iam.url = IamTestSigning.DISPATCHER;
        iam.authType = EnumsApi.AuthType.iam;
        final DispatcherLookupExtendedParams.DispatcherLookupExtended dispatcher = new DispatcherLookupExtendedParams.DispatcherLookupExtended(
                new ProcessorAndCoreData.DispatcherUrl(iam.url), iam, DispatcherSchedule.createDispatcherSchedule(null), resolver);
        assertEquals(1, asked.get(), "a lookup without a usable credential fails at the start");

        for (int i = 0; i < 3; i++) {
            assertTrue(dispatcher.authHeader().startsWith("MH-AWS-IAM "), "PHASE #20: no username, no password - the IAM header");
        }
        assertEquals(4, asked.get(), "PHASE #20: asked for on every call - a signed request expires");

        final DispatcherLookupParamsYaml.DispatcherLookup basic = new DispatcherLookupParamsYaml.DispatcherLookup();
        basic.url = "https://other.079-iam.test";
        basic.authType = EnumsApi.AuthType.basic;
        basic.restUsername = "rest_user";
        basic.restPassword = "made-up";
        assertTrue(service.authorizationHeader(basic).startsWith("Basic "), "a basic lookup is untouched");
    }
}
