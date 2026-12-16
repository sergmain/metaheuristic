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

package ai.metaheuristic.aws.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.services.s3.S3Client;

import java.io.InputStream;
import java.util.Arrays;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 17 - the S3 client's credentials: nothing in MH's configuration, the AWS default credentials chain
 * (the ECS task role on AWS, the environment or the profile elsewhere). Building the client resolves nothing, so the
 * test needs no AWS.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class S3StorageConfigTest {

    @Test
    public void test_theClientIsBuiltWithoutKeyProperties() {
        try (S3Client client = new S3StorageConfig(new S3StorageProperties()).s3Client()) {
            assertInstanceOf(DefaultCredentialsProvider.class, client.serviceClientConfiguration().credentialsProvider());
        }
    }

    @Test
    public void test_noKeyCanBeConfigured() throws Exception {
        // a key that can be configured is a key that ends up in a file, an image or a log
        assertTrue(Arrays.stream(S3StorageProperties.class.getDeclaredFields())
                        .noneMatch(f -> f.getName().toLowerCase().contains("key") || f.getName().toLowerCase().contains("secret")),
                Arrays.toString(S3StorageProperties.class.getDeclaredFields()));
        final Properties defaults = new Properties();
        try (InputStream is = S3StorageConfigTest.class.getResourceAsStream("/application-s3-storage.properties")) {
            assertNotNull(is);
            defaults.load(is);
        }
        assertFalse(defaults.isEmpty());
        assertTrue(defaults.stringPropertyNames().stream().noneMatch(n -> n.contains("key") || n.contains("secret")),
                defaults.stringPropertyNames().toString());
    }
}
