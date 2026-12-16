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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 23 - the no-secret scanner on jars made here: a bcrypt hash copied into a resource of a nested jar
 * is found (the acceptance's "red when a test copies a hash into a resource"), so are a private key block and a
 * master-admin value; a property name in a class, a PEM header alone and a clean jar are no finding.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class JarSecretScannerTest {

    /** The hash srv carried before plan 079 (of "123"). */
    static final String HASH = "$2a$10$jaQkP.gqwgenn.xKtjWIbeP4X.LDJx92FKaQ9VfrN2jgdOUTPTMIu";

    @Test
    public void test_aHashCopiedIntoANestedResourceIsFound() throws IOException {
        final byte[] srv = jar(Map.of("application.properties", "mh.home=/x\n# " + HASH + "\n"));
        final byte[] boot = jar(Map.of("BOOT-INF/lib/srv-8.1.1.jar", srv, "BOOT-INF/classes/config/application.properties", "mh.3a.local.enabled=false\n"));

        final JarSecretScanner.Scan scan = JarSecretScanner.scan(new ByteArrayInputStream(boot), "aws.jar");

        assertEquals(List.of(new JarSecretScanner.Finding("aws.jar!/BOOT-INF/lib/srv-8.1.1.jar!/application.properties", "bcrypt hash",
                HASH.substring(0, 40) + "...")), scan.findings, "PHASE #23: red when a hash is copied into a resource");
        assertEquals(List.of("aws.jar!/BOOT-INF/lib/srv-8.1.1.jar"), scan.nestedJars);
    }

    @Test
    public void test_aHashInAClassIsFound() throws IOException {
        final byte[] jar = jar(Map.of("a/B.class", "Êþº¾..." + HASH + "..."));

        assertEquals(1, JarSecretScanner.scan(new ByteArrayInputStream(jar), "x.jar").findings.size(), "a constant pool is text too");
    }

    @Test
    public void test_aPrivateKeyBlockIsFoundAHeaderAloneIsNot() throws IOException {
        final String block = "-----BEGIN PRIVATE KEY-----\nMIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQC7VJTUt9Us8cKj\n"
                             + "MzEfYyjiWA4R4/M2bS1GB4t7NXp98C3SC6dVMvDuictGeurT8jNbvJZHtCSuYEvu\n-----END PRIVATE KEY-----\n";
        final String rsa = block.replace("BEGIN PRIVATE", "BEGIN RSA PRIVATE").replace("END PRIVATE", "END RSA PRIVATE");

        final JarSecretScanner.Scan scan = JarSecretScanner.scan(new ByteArrayInputStream(jar(Map.of(
                "keys/k.pem", block, "keys/rsa.pem", rsa, "org/x/PemParser.class", "....-----BEGIN PRIVATE KEY-----....-----END PRIVATE KEY-----...."))), "x.jar");

        assertEquals(List.of("x.jar!/keys/k.pem", "x.jar!/keys/rsa.pem"), scan.findings.stream().map(JarSecretScanner.Finding::entry).sorted().toList());
    }

    @Test
    public void test_aMasterAdminValueIsFoundItsNameInAClassIsNot() throws IOException {
        final JarSecretScanner.Scan scan = JarSecretScanner.scan(new ByteArrayInputStream(jar(Map.of(
                "application.properties", "mh.dispatcher.master-username=q\n",
                "application.yaml", "mh:\n  dispatcher:\n    master-password: x\n",
                "ai/metaheuristic/ai/Globals.class", "...${mh.dispatcher.master-password:}...mh.dispatcher.master-username, and ...",
                "README.md", "the mh.dispatcher.master-* properties live in the self-hosted assembly"))), "x.jar");

        assertEquals(List.of("x.jar!/application.properties", "x.jar!/application.yaml"),
                scan.findings.stream().map(JarSecretScanner.Finding::entry).sorted().toList());
    }

    @Test
    public void test_aCleanJarHasNoFinding() throws IOException {
        final JarSecretScanner.Scan scan = JarSecretScanner.scan(new ByteArrayInputStream(jar(Map.of(
                "BOOT-INF/classes/config/application.properties", "mh.3a.local.enabled=false\nmh.3a.audit.sink=json-stdout\n",
                "BOOT-INF/lib/x.jar", jar(Map.of("a/A.class", "nothing to see"))))), "aws.jar");

        assertTrue(scan.findings.isEmpty(), scan.findings.toString());
        assertEquals(3, scan.entries);
        assertEquals(1, scan.classes);
    }

    // ---------------------------------------------------------------------------------------------------------

    /** A jar of the entries - text (UTF-8) or bytes (a nested jar). */
    private static byte[] jar(Map<String, ?> entries) throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, ?> e : new LinkedHashMap<>(entries).entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue() instanceof byte[] b ? b : String.valueOf(e.getValue()).getBytes(UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
