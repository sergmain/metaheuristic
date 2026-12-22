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

package ai.metaheuristic.aws.assembly;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 23 (item 22) - no credential of any kind in the AWS image: the jar this module builds, every entry
 * of it and of its nested jars, {@code .class} files included, has no bcrypt hash, no private key block and no value
 * of {@code mh.dispatcher.master-*} ({@link JarSecretScanner}).
 *
 * <p>Run by failsafe at {@code verify}, after the Spring Boot repackaging - surefire excludes it; the jar's path comes
 * in {@code mh.aws.jar}. That the scanner turns red is {@link JarSecretScannerTest}'s.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class AwsJarNoSecretTest {

    @Test
    public void test_theAwsJarCarriesNoSecret() throws Exception {
        final String property = System.getProperty("mh.aws.jar");
        assertNotNull(property, "mh.aws.jar - the path of the built jar, given by failsafe");
        final Path jar = Path.of(property);
        assertTrue(Files.isRegularFile(jar), "the jar is built at package: " + jar);

        final JarSecretScanner.Scan scan;
        try (InputStream is = Files.newInputStream(jar)) {
            scan = JarSecretScanner.scan(is, jar.getFileName().toString());
        }

        // what was scanned is the whole image - the assembly's own resources and the MH jars in it
        assertTrue(scan.nestedJars.stream().anyMatch(p -> p.contains("BOOT-INF/lib/srv-")), "srv is in it: " + scan.nestedJars.size());
        assertTrue(scan.nestedJars.stream().anyMatch(p -> p.contains("BOOT-INF/lib/mh-3a-sso-")), "mh-3a-sso is in it");
        // BOOT-INF/lib names a dependency artifactId-version.jar, whatever its finalName
        assertTrue(scan.nestedJars.stream().anyMatch(p -> p.contains("BOOT-INF/lib/mh-aws-")), "mh-aws is in it");
        assertTrue(scan.classes > 10_000, "classes scanned: " + scan.classes);

        assertTrue(scan.findings.isEmpty(), () -> "PHASE #23: a credential in the AWS jar:\n"
                + String.join("\n", scan.findings.stream().map(f -> f.what() + " in " + f.entry() + ": " + f.sample()).toList()));
    }
}
