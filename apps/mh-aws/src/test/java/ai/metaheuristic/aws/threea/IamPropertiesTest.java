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
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 20 - {@code mh.3a.iam.*}: off by default; the regional STS endpoint from the region, the region from
 * the AWS chain unless given; a Dispatcher with the mechanism on and no server ID doesn't start.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class IamPropertiesTest {

    @Test
    public void test_offByDefault() {
        final IamProperties properties = IamProperties.bind(new MockEnvironment());

        assertFalse(properties.enabled());
        assertFalse(IamProperties.bind(new MockEnvironment().withProperty("mh.3a.iam.sts-region", "eu-west-1")).enabled());
    }

    @Test
    public void test_theRegionalEndpoint() {
        final IamProperties properties = IamProperties.bind(new MockEnvironment()
                .withProperty("mh.3a.iam.enabled", "true")
                .withProperty("mh.3a.iam.server-id", "https://MH.079-iam.test/")
                .withProperty("mh.3a.iam.sts-region", "eu-west-1"));

        assertTrue(properties.enabled());
        assertEquals("https://mh.079-iam.test", properties.requiredServerId());
        assertEquals(new IamProperties.Sts("eu-west-1", "https://sts.eu-west-1.amazonaws.com/"), properties.sts(() -> "us-east-1"),
                "sts-region wins over the AWS chain");
        assertEquals(new IamProperties.Sts("us-east-1", "https://sts.us-east-1.amazonaws.com/"),
                new IamProperties(true, null, null, null).sts(() -> "us-east-1"), "the task's region by default");
    }

    @Test
    public void test_anEndpointGivenWins() {
        final IamProperties properties = new IamProperties(true, "https://mh.079-iam.test", "us-east-1",
                "https://vpce-0a1b2c3d-x.sts.us-east-1.vpce.amazonaws.com");

        assertEquals(new IamProperties.Sts("us-east-1", "https://vpce-0a1b2c3d-x.sts.us-east-1.vpce.amazonaws.com/"), properties.sts(() -> null));
    }

    @Test
    public void test_whatIsMissingStopsTheStart() {
        final IllegalStateException noServerId = assertThrows(IllegalStateException.class,
                () -> new IamProperties(true, " ", "us-east-1", null).requiredServerId());
        assertTrue(String.valueOf(noServerId.getMessage()).startsWith("05.107.020"), noServerId.getMessage());

        final IllegalStateException noRegion = assertThrows(IllegalStateException.class, () -> new IamProperties(true, "x", null, null).sts(() -> null));
        assertTrue(String.valueOf(noRegion.getMessage()).startsWith("05.107.010"), noRegion.getMessage());
    }
}
