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

import java.util.Base64;
import java.util.List;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 20 - the signed request on the wire: base64 of JSON, back unchanged; anything else refused; the
 * endpoint and the server ID in the one form both sides compare.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class IamSignedRequestTest {

    @Test
    public void test_encodeAndDecode() {
        final IamSignedRequest request = new IamSignedRequest("POST", IamTestSigning.STS,
                Map.of("Authorization", List.of("AWS4-HMAC-SHA256 Credential=x"), "X-Amz-Date", List.of("20261215T120000Z")),
                IamSignedRequest.GET_CALLER_IDENTITY_BODY);

        final IamSignedRequest back = IamSignedRequest.decode(request.encode());

        assertEquals(request, back);
        assertEquals(List.of("20261215T120000Z"), back.header("x-amz-date"), "a header's name is matched without regard to case");
        assertEquals(List.of(), back.header(IamSignedRequest.SERVER_ID_HEADER));
    }

    @Test
    public void test_anythingElseIsRefused() {
        for (String encoded : List.of(
                "%%%",
                base64("not json"),
                base64("{}"),
                base64("{\"method\":\"POST\",\"url\":\"u\",\"body\":\"b\"}"),
                base64("[1,2]"),
                base64("null"))) {
            assertThrows(IllegalArgumentException.class, () -> IamSignedRequest.decode(encoded), encoded);
        }
    }

    @Test
    public void test_theEndpointForm() {
        assertEquals("https://sts.us-east-1.amazonaws.com/", IamSignedRequest.normalizedUrl("HTTPS://STS.us-east-1.AmazonAWS.com"));
        assertEquals("https://sts.us-east-1.amazonaws.com/", IamSignedRequest.normalizedUrl(" https://sts.us-east-1.amazonaws.com/ "));
        assertEquals("http://127.0.0.1:8181/", IamSignedRequest.normalizedUrl("http://127.0.0.1:8181"));
        for (String url : List.of("sts.amazonaws.com", "https://sts.amazonaws.com/?Action=AssumeRole", "https://u:p@sts.amazonaws.com/",
                "https://sts.amazonaws.com/#x", "https://sts amazonaws.com/")) {
            assertThrows(IllegalArgumentException.class, () -> IamSignedRequest.normalizedUrl(url), url);
        }
    }

    @Test
    public void test_theServerIdForm() {
        assertEquals("https://mh.079-iam.test", IamSignedRequest.serverIdOf("https://MH.079-iam.test/"));
        assertEquals("https://mh.079-iam.test", IamSignedRequest.serverIdOf("https://mh.079-iam.test"));
        assertEquals("http://localhost:8080", IamSignedRequest.serverIdOf("http://localhost:8080/"));
        assertEquals("https://mh.079-iam.test/mh", IamSignedRequest.serverIdOf("https://mh.079-iam.test/mh/"));
    }

    private static String base64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(UTF_8));
    }
}
