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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import software.amazon.awssdk.services.licensemanager.LicenseManagerClient;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 23 - the License Manager client of the {@code aws-lm} profile is built with this module's classpath:
 * one synchronous HTTP client is chosen though the classpath has two ({@code url-connection-client}, and
 * {@code apache-client} that {@code licensemanager} brings), and Netty - the asynchronous client's - is not on it.
 * Building the client resolves no credential and calls nothing, so the test needs no AWS.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class AwsLicenseConfigurationTest {

    @Test
    public void test_theLicenseManagerClientIsBuilt() {
        try (LicenseManagerClient client = new AwsLicenseConfiguration().licenseManagerClient(new AwsLicenseProperties())) {
            assertEquals("us-east-1", client.serviceClientConfiguration().region().id());
        }
    }

    @Test
    public void test_nettyIsNotOnTheClasspath() {
        assertThrows(ClassNotFoundException.class, () -> Class.forName("io.netty.handler.ssl.OpenSsl"),
                "PHASE #23: the asynchronous client's Netty - and the PEM private key in netty-handler - is excluded");
        assertThrows(ClassNotFoundException.class, () -> Class.forName("software.amazon.awssdk.http.nio.netty.NettyNioAsyncHttpClient"));
    }
}
