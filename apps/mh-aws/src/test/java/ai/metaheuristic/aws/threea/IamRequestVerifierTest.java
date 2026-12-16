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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 20 - Dispatcher side, against a fake STS: a request the real provider signed is sent to STS once and
 * its role session accepted as the role, until the signature expires; a request for another server ID, for a host that
 * isn't the STS endpoint, for anything but {@code GetCallerIdentity}, or with the server ID outside the signature is
 * refused without calling STS; STS's refusal, an IAM user, an unreachable or unreadable STS are refused.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class IamRequestVerifierTest {

    @Test
    public void test_aRoleSessionIsAcceptedAsItsRole() {
        final IamTestSigning.MovableClock clock = new IamTestSigning.MovableClock(IamTestSigning.T0);
        final IamTestSigning.FakeSts sts = new IamTestSigning.FakeSts();
        final String encoded = IamTestSigning.encoded(IamTestSigning.header(IamTestSigning.provider(clock), IamTestSigning.DISPATCHER));

        final IamRequestVerifier.Outcome outcome = verifier(sts, clock).verify(encoded);

        assertEquals(new IamRequestVerifier.Accepted(IamTestSigning.PROCESSOR_ROLE), outcome);
        assertEquals(1, sts.received.size());
        assertEquals(IamSignedRequest.decode(encoded), sts.received.getFirst(), "PHASE #20: sent to STS as it was signed");
    }

    @Test
    public void test_theIdentityIsCachedUntilTheSignatureExpires() {
        final IamTestSigning.MovableClock clock = new IamTestSigning.MovableClock(IamTestSigning.T0);
        final IamTestSigning.FakeSts sts = new IamTestSigning.FakeSts();
        final IamRequestVerifier verifier = verifier(sts, clock);
        final String encoded = IamTestSigning.encoded(IamTestSigning.header(IamTestSigning.provider(clock), IamTestSigning.DISPATCHER));

        assertInstanceOf(IamRequestVerifier.Accepted.class, verifier.verify(encoded));
        clock.move(IamRequestVerifier.VALIDITY.minusSeconds(1));
        assertInstanceOf(IamRequestVerifier.Accepted.class, verifier.verify(encoded));
        assertEquals(1, sts.received.size(), "PHASE #20: STS is asked once per signed request");

        clock.move(Duration.ofSeconds(1));
        assertEquals(new IamRequestVerifier.Refused("expired", null), verifier.verify(encoded));
        assertEquals(1, sts.received.size());
        assertEquals(0, verifier.cacheSize(), "the expired identity is forgotten");
    }

    @Test
    public void test_anotherServerIdIsRefused() {
        final IamTestSigning.MovableClock clock = new IamTestSigning.MovableClock(IamTestSigning.T0);
        final IamTestSigning.FakeSts sts = new IamTestSigning.FakeSts();
        final String forOther = IamTestSigning.encoded(IamTestSigning.header(IamTestSigning.provider(clock), "https://other.079-iam.test"));

        assertEquals(new IamRequestVerifier.Refused("other-server-id", null), verifier(sts, clock).verify(forOther),
                "PHASE #20: a request captured on the way to another Dispatcher");
        assertTrue(sts.received.isEmpty());
    }

    @Test
    public void test_aHostThatIsNotTheStsEndpointIsRefused() {
        final IamTestSigning.MovableClock clock = new IamTestSigning.MovableClock(IamTestSigning.T0);
        final IamTestSigning.FakeSts sts = new IamTestSigning.FakeSts();
        for (String host : List.of("https://evil.079-iam.test/", "https://sts.us-west-2.amazonaws.com/", "http://sts.us-east-1.amazonaws.com/")) {
            final String encoded = IamTestSigning.encoded(IamTestSigning.header(IamTestSigning.provider(clock, host), IamTestSigning.DISPATCHER));
            assertEquals(new IamRequestVerifier.Refused("not-the-sts-endpoint", null), verifier(sts, clock).verify(encoded), host);
        }
        assertTrue(sts.received.isEmpty(), "PHASE #20: the Dispatcher calls no host but its STS endpoint");
    }

    @Test
    public void test_onlyGetCallerIdentityIsSent() {
        final IamTestSigning.MovableClock clock = new IamTestSigning.MovableClock(IamTestSigning.T0);
        final IamTestSigning.FakeSts sts = new IamTestSigning.FakeSts();
        final IamSignedRequest signed = IamSignedRequest.decode(IamTestSigning.encoded(IamTestSigning.header(IamTestSigning.provider(clock), IamTestSigning.DISPATCHER)));

        final IamSignedRequest assumeRole = new IamSignedRequest(signed.method(), signed.url(), signed.headers(),
                "Action=AssumeRole&Version=2011-06-15&RoleArn=arn:aws:iam::079000000020:role/x&RoleSessionName=s");
        final IamSignedRequest get = new IamSignedRequest("GET", signed.url(), signed.headers(), signed.body());

        assertEquals(new IamRequestVerifier.Refused("not-get-caller-identity", null), verifier(sts, clock).verify(assumeRole.encode()));
        assertEquals(new IamRequestVerifier.Refused("not-get-caller-identity", null), verifier(sts, clock).verify(get.encode()));
        assertTrue(sts.received.isEmpty());
    }

    @Test
    public void test_aServerIdOutsideTheSignatureIsRefused() {
        final IamTestSigning.MovableClock clock = new IamTestSigning.MovableClock(IamTestSigning.T0);
        final IamTestSigning.FakeSts sts = new IamTestSigning.FakeSts();
        final IamSignedRequest signed = IamSignedRequest.decode(IamTestSigning.encoded(IamTestSigning.header(IamTestSigning.provider(clock), IamTestSigning.DISPATCHER)));

        final Map<String, List<String>> headers = new LinkedHashMap<>(signed.headers());
        final String authorizationName = headers.keySet().stream().filter(n -> n.equalsIgnoreCase("Authorization")).findFirst().orElseThrow();
        headers.put(authorizationName, List.of(headers.get(authorizationName).getFirst().replace(";x-mh-server-id", "")));
        final IamSignedRequest unsigned = new IamSignedRequest(signed.method(), signed.url(), headers, signed.body());

        assertEquals(new IamRequestVerifier.Refused("server-id-not-signed", null), verifier(sts, clock).verify(unsigned.encode()),
                "PHASE #20: a server ID STS doesn't check is no server ID");
        assertTrue(sts.received.isEmpty());
    }

    @Test
    public void test_stsRefusalIsRefusedAndNotCached() {
        final IamTestSigning.MovableClock clock = new IamTestSigning.MovableClock(IamTestSigning.T0);
        final IamTestSigning.FakeSts sts = new IamTestSigning.FakeSts();
        sts.status = 403;
        sts.body = "<ErrorResponse><Error><Code>SignatureDoesNotMatch</Code></Error></ErrorResponse>";
        final IamRequestVerifier verifier = verifier(sts, clock);
        final String encoded = IamTestSigning.encoded(IamTestSigning.header(IamTestSigning.provider(clock), IamTestSigning.DISPATCHER));

        assertEquals(new IamRequestVerifier.Refused("sts-refused", null), verifier.verify(encoded));
        assertEquals(new IamRequestVerifier.Refused("sts-refused", null), verifier.verify(encoded));
        assertEquals(2, sts.received.size());
        assertEquals(0, verifier.cacheSize());
    }

    @Test
    public void test_aCallerThatIsNoRoleSessionIsRefused() {
        final IamTestSigning.MovableClock clock = new IamTestSigning.MovableClock(IamTestSigning.T0);
        final IamTestSigning.FakeSts sts = new IamTestSigning.FakeSts();
        sts.body = IamTestSigning.answerFor("arn:aws:iam::079000000020:user/bob");
        final String encoded = IamTestSigning.encoded(IamTestSigning.header(IamTestSigning.provider(clock), IamTestSigning.DISPATCHER));

        assertEquals(new IamRequestVerifier.Refused("not-a-role", "arn:aws:iam::079000000020:user/bob"), verifier(sts, clock).verify(encoded),
                "PHASE #20: an IAM user's long-lived keys are no machine identity");
    }

    @Test
    public void test_anUnreachableOrUnreadableStsIsRefused() {
        final IamTestSigning.MovableClock clock = new IamTestSigning.MovableClock(IamTestSigning.T0);
        final String encoded = IamTestSigning.encoded(IamTestSigning.header(IamTestSigning.provider(clock), IamTestSigning.DISPATCHER));

        final IamTestSigning.FakeSts down = new IamTestSigning.FakeSts();
        down.failure = new IOException("connect timed out");
        assertEquals(new IamRequestVerifier.Refused("sts-unreachable", null), verifier(down, clock).verify(encoded));

        for (String body : List.of("<x/>", "{\"Arn\":\"" + IamTestSigning.PROCESSOR_SESSION + "\"}",
                "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><r><Arn>&e;</Arn></r>",
                "<r><Arn>a</Arn><Arn>b</Arn></r>")) {
            final IamTestSigning.FakeSts odd = new IamTestSigning.FakeSts();
            odd.body = body;
            assertEquals(new IamRequestVerifier.Refused("sts-answer-unreadable", null), verifier(odd, clock).verify(encoded), body);
        }
    }

    @Test
    public void test_malformedHeadersAreRefused() {
        final IamTestSigning.MovableClock clock = new IamTestSigning.MovableClock(IamTestSigning.T0);
        final IamTestSigning.FakeSts sts = new IamTestSigning.FakeSts();
        final IamSignedRequest signed = IamSignedRequest.decode(IamTestSigning.encoded(IamTestSigning.header(IamTestSigning.provider(clock), IamTestSigning.DISPATCHER)));
        final Map<String, List<String>> noDate = new LinkedHashMap<>(signed.headers());
        noDate.keySet().removeIf(n -> n.equalsIgnoreCase("X-Amz-Date"));

        assertEquals(new IamRequestVerifier.Refused("malformed", null), verifier(sts, clock).verify("not base64 at all"));
        assertEquals(new IamRequestVerifier.Refused("malformed", null),
                verifier(sts, clock).verify(new IamSignedRequest(signed.method(), signed.url(), noDate, signed.body()).encode()));
        assertTrue(sts.received.isEmpty());
    }

    @Test
    public void test_signedHeadersOf() {
        assertEquals(List.of("content-type", "host", "x-amz-date", "x-mh-server-id"), IamRequestVerifier.signedHeadersOf(
                "AWS4-HMAC-SHA256 Credential=A/20261215/us-east-1/sts/aws4_request, SignedHeaders=content-type;host;x-amz-date;x-mh-server-id, Signature=abc"));
        assertEquals(List.of(), IamRequestVerifier.signedHeadersOf("Basic cmVzdF91c2VyOnF3ZQ=="));
        assertEquals(List.of(), IamRequestVerifier.signedHeadersOf("AWS4-HMAC-SHA256 Credential=A, Signature=abc"));
    }

    private static IamRequestVerifier verifier(StsGateway sts, IamTestSigning.MovableClock clock) {
        return new IamRequestVerifier(IamTestSigning.STS, IamTestSigning.DISPATCHER, sts, clock);
    }
}
