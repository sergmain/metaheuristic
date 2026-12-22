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

package ai.metaheuristic.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.StandardEnvironment;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static ai.metaheuristic.ai.Consts.COMM_JVM_PROFILE;
import static ai.metaheuristic.ai.Consts.COMM_REMOTE_PROFILE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 081, Phase 14 - the comm profile added to the environment at startup.
 */
@Execution(ExecutionMode.CONCURRENT)
public class CommProfileEnvironmentPostProcessorTest {

    private static Set<String> postProcess(String... activeProfiles) {
        final StandardEnvironment environment = new StandardEnvironment();
        environment.setActiveProfiles(activeProfiles);
        new CommProfileEnvironmentPostProcessor(Supplier::get).postProcessEnvironment(environment, null);
        return Set.of(environment.getActiveProfiles());
    }

    @Test
    public void test_dispatcherAndProcessor_commJvmActive() {
        assertEquals(Set.of("dispatcher", "processor", COMM_JVM_PROFILE), postProcess("dispatcher", "processor"));
    }

    @Test
    public void test_processorOnly_commRemoteActive() {
        assertEquals(Set.of("processor", COMM_REMOTE_PROFILE), postProcess("processor"));
    }

    @Test
    public void test_commProfileGiven_nothingAdded() {
        assertEquals(Set.of("processor", COMM_REMOTE_PROFILE), postProcess("processor", COMM_REMOTE_PROFILE));
    }

    @Test
    public void test_dispatcherOnly_nothingAdded() {
        assertEquals(Set.of("dispatcher"), postProcess("dispatcher"));
    }

    @Test
    public void test_runsAfterConfigData() {
        // spring.profiles.active is resolved by ConfigDataEnvironmentPostProcessor - before it the active profiles of a
        // launch aren't known yet
        assertTrue(new CommProfileEnvironmentPostProcessor(Supplier::get).getOrder() > ConfigDataEnvironmentPostProcessor.ORDER);
    }

    @Test
    public void test_springFactoriesNamesThisClass() {
        // a rename or a package move leaves spring.factories pointing at nothing and Spring silently never calls the
        // post-processor. Both facts must hold in the SAME file: Spring Boot's own spring.factories declares the key too.
        final List<String> files = readEach("META-INF/spring.factories");
        assertTrue(files.stream().anyMatch(f -> f.contains(CommProfileEnvironmentPostProcessor.class.getName())
                        && f.contains("org.springframework.boot.EnvironmentPostProcessor=")),
                "no single spring.factories declares " + CommProfileEnvironmentPostProcessor.class.getName()
                        + " under org.springframework.boot.EnvironmentPostProcessor: " + files);
    }

    private static List<String> readEach(String resource) {
        try {
            final List<String> out = new ArrayList<>();
            final Enumeration<URL> urls = CommProfileEnvironmentPostProcessorTest.class.getClassLoader().getResources(resource);
            while (urls.hasMoreElements()) {
                try (InputStream is = urls.nextElement().openStream()) {
                    out.add(new String(is.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            return out;
        }
        catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
