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

package ai.metaheuristic.ai.processor;

import ai.metaheuristic.ai.processor.processor_environment.EnvYamlProvider;
import ai.metaheuristic.ai.processor.processor_environment.EnvYamlProviderUtils;
import ai.metaheuristic.ai.processor.processor_environment.FileEnvYamlProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.core.io.DefaultResourceLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 081, Phase 15 - the default env.yaml as a location: classpath:, file:, or a file path without a prefix.
 */
@Execution(ExecutionMode.CONCURRENT)
public class EnvYamlProviderUtilsTest {

    private static final String CLASSPATH_LOCATION = "classpath:env_yaml/env-yaml-provider-utils-test.yaml";
    private static final String CONTENT = "version: 5\nenvs:\n  - code: java-25\n";

    private static String read(EnvYamlProvider provider) throws IOException {
        try (InputStream is = provider.provide()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Path envYaml(Path dir) throws IOException {
        return Files.writeString(dir.resolve("env.yaml"), CONTENT, StandardCharsets.UTF_8);
    }

    @Test
    public void test_classpathLocation() throws IOException {
        final EnvYamlProvider provider = EnvYamlProviderUtils.provider(CLASSPATH_LOCATION, new DefaultResourceLoader());
        assertNotNull(provider);
        final String content = read(provider);
        assertTrue(content.contains("code: java-25"), content);
        assertTrue(content.contains("code: proc-01"), content);
    }

    @Test
    public void test_unprefixedAbsolutePath(@TempDir Path dir) throws IOException {
        final Path file = envYaml(dir);
        final EnvYamlProvider provider = EnvYamlProviderUtils.provider(file.toAbsolutePath().toString(), new DefaultResourceLoader());
        assertNotNull(provider);
        assertInstanceOf(FileEnvYamlProvider.class, provider);
        assertEquals(CONTENT, read(provider));
    }

    @Test
    public void test_fileLocation(@TempDir Path dir) throws IOException {
        final Path file = envYaml(dir);
        final String location = file.toAbsolutePath().toUri().toString();
        assertTrue(location.startsWith("file:"), location);
        final EnvYamlProvider provider = EnvYamlProviderUtils.provider(location, new DefaultResourceLoader());
        assertNotNull(provider);
        assertEquals(CONTENT, read(provider));
    }

    @Test
    public void test_missingClasspathLocation() {
        assertNull(EnvYamlProviderUtils.provider("classpath:env_yaml/no-such-env.yaml", new DefaultResourceLoader()));
    }

    @Test
    public void test_missingFile(@TempDir Path dir) {
        final Path file = dir.resolve("no-such-env.yaml");
        assertNull(EnvYamlProviderUtils.provider(file.toAbsolutePath().toString(), new DefaultResourceLoader()));
        assertNull(EnvYamlProviderUtils.provider(file.toAbsolutePath().toUri().toString(), new DefaultResourceLoader()));
    }

    @Test
    public void test_noLocation() {
        assertNull(EnvYamlProviderUtils.provider(null, new DefaultResourceLoader()));
        assertNull(EnvYamlProviderUtils.provider(" ", new DefaultResourceLoader()));
    }

    @Test
    public void test_envYamlMissing() {
        final EnvYamlProvider provider = EnvYamlProviderUtils.provider(CLASSPATH_LOCATION, new DefaultResourceLoader());
        assertFalse(EnvYamlProviderUtils.envYamlMissing(true, null));
        assertTrue(EnvYamlProviderUtils.envYamlMissing(false, null));
        assertFalse(EnvYamlProviderUtils.envYamlMissing(false, provider));
        assertFalse(EnvYamlProviderUtils.envYamlMissing(true, provider));
    }
}
