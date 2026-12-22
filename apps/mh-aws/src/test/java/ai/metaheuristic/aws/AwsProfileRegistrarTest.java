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
package ai.metaheuristic.aws;

import ai.metaheuristic.ai.utils.SpringHelpersUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.List;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

/**
 * The profile names this module owns, and the wiring that makes them arrive in time.
 *
 * <p>Worth pinning because BOTH halves fail silently. A profile registered too late is simply
 * absent when MH validates, and MH exits the JVM with -501; and if this class is renamed or moved
 * without updating META-INF/spring.factories, Spring just never calls it and the same thing
 * happens. Neither shows up as a compile error, and nothing in this repository activates these profiles, so no other test would notice.
 *
 * @author Sergio Lissner
 */
@Execution(CONCURRENT)
public class AwsProfileRegistrarTest {

    private static final String FACTORIES = "META-INF/spring.factories";

    @Test
    public void test_registersEveryProfileThisModuleOwns() {
        new AwsProfileRegistrar().postProcessEnvironment(null, null);

        assertTrue(SpringHelpersUtils.getPossibleProfiles().contains("s3-storage"));
        assertTrue(SpringHelpersUtils.getPossibleProfiles().contains("aws-lm"));
    }

    @Test
    public void test_registrationIsIdempotent() {
        new AwsProfileRegistrar().postProcessEnvironment(null, null);
        new AwsProfileRegistrar().postProcessEnvironment(null, null);

        assertTrue(SpringHelpersUtils.getPossibleProfiles().contains("s3-storage"));
    }

    @Test
    public void test_springFactoriesNamesThisClass() {
        // the silent failure mode: a rename or a package move leaves this file pointing at nothing,
        // Spring never invokes the registrar, and the profile is rejected as unknown at boot.
        //
        // Every spring.factories on the classpath is read, not just the first: a module can carry one
        // in main and another in test, and getResourceAsStream would return whichever came first -
        // which is how this test first failed against wiring that was actually correct.
        //
        // Both facts must hold in the SAME file. Concatenating every file and asking whether the
        // interface name appears anywhere cannot fail: Spring Boot's own spring.factories declares
        // that key, so the assertion was satisfied by the framework no matter what this module's
        // file said. It passed while our file still named the deprecated interface - which is
        // exactly the silent breakage this test exists to catch.
        final List<String> files = readEach(FACTORIES);

        assertTrue(files.stream().anyMatch(f -> f.contains(AwsProfileRegistrar.class.getName())
                        && f.contains("org.springframework.boot.EnvironmentPostProcessor=")),
                "no single spring.factories declares " + AwsProfileRegistrar.class.getName()
                        + " under org.springframework.boot.EnvironmentPostProcessor: " + files);
    }

    @Test
    public void test_registrarRunsBeforeAnyBeanExists() {
        // an EnvironmentPostProcessor is invoked while the environment is being prepared. That is the
        // whole point: a static initializer on the auto-config class ran AFTER MH's profile check,
        // because auto-configuration bean definitions are registered after component-scanned ones.
        assertTrue(org.springframework.boot.EnvironmentPostProcessor.class
                .isAssignableFrom(AwsProfileRegistrar.class));
    }

    /** One entry per spring.factories on the classpath, kept separate so a claim can be tied to a file. */
    private static List<String> readEach(String resource) {
        try {
            final List<String> out = new ArrayList<>();
            final Enumeration<URL> urls = AwsProfileRegistrarTest.class.getClassLoader().getResources(resource);
            assertTrue(urls.hasMoreElements(), "not on the classpath at all: " + resource);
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
