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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

/**
 * plan 079, item 22 - finds credentials in a jar: every entry, the jars nested in it (a Spring Boot jar's BOOT-INF/lib)
 * at any depth, {@code .class} files included. An entry is read as bytes, one byte one char, so text in a constant pool
 * is found as in a resource.
 *
 * <ul>
 *     <li>a bcrypt hash ({@code $2a$10$} + 53 chars) - in any entry;</li>
 *     <li>a PEM private key block - header, base64 body, footer - in any entry; a header alone (a PEM parser's constant)
 *     is no key;</li>
 *     <li>a value of {@code mh.dispatcher.master-*} - an assignment ({@code =} or {@code :}) in any entry that isn't a
 *     {@code .class} file, and a nested {@code master-*:} key in a YAML file; in a class the name is a property name
 *     (a binding, a message), never a credential.</li>
 * </ul>
 */
final class JarSecretScanner {

    static final Pattern BCRYPT = Pattern.compile("\\$2[abxy]?\\$\\d{2}\\$[./A-Za-z0-9]{53}");
    static final Pattern PRIVATE_KEY_BLOCK = Pattern.compile(
            "-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----[A-Za-z0-9+/=\\s:,-]{64,}?-----END (?:[A-Z0-9]+ )*PRIVATE KEY-----");
    static final Pattern MASTER_ASSIGNMENT = Pattern.compile("mh\\.dispatcher\\.master-[a-z-]+[ \\t]*[=:]");
    static final Pattern MASTER_YAML_KEY = Pattern.compile("(?m)^[ \\t]*master-[a-z-]+[ \\t]*:");

    record Finding(String entry, String what, String sample) {}

    /** What was scanned - entries of every jar, and the nested jars by path. */
    static final class Scan {
        final List<Finding> findings = new ArrayList<>();
        final List<String> nestedJars = new ArrayList<>();
        int entries = 0;
        int classes = 0;
    }

    private JarSecretScanner() {
    }

    static Scan scan(InputStream jar, String name) throws IOException {
        final Scan scan = new Scan();
        scan(jar, name, scan);
        return scan;
    }

    private static void scan(InputStream jar, String path, Scan scan) throws IOException {
        final ZipInputStream zip = new ZipInputStream(jar);
        ZipEntry entry;
        while ((entry = zip.getNextEntry()) != null) {
            if (entry.isDirectory()) {
                continue;
            }
            final String entryPath = path + "!/" + entry.getName();
            final byte[] bytes = zip.readAllBytes();
            scan.entries++;
            if (entry.getName().endsWith(".jar")) {
                scan.nestedJars.add(entryPath);
                scan(new ByteArrayInputStream(bytes), entryPath, scan);
                continue;
            }
            final boolean isClass = entry.getName().endsWith(".class");
            if (isClass) {
                scan.classes++;
            }
            check(scan, entryPath, new String(bytes, ISO_8859_1), isClass,
                    entry.getName().endsWith(".yaml") || entry.getName().endsWith(".yml"));
        }
    }

    static void check(Scan scan, String entryPath, String text, boolean isClass, boolean isYaml) {
        find(scan, entryPath, "bcrypt hash", BCRYPT.matcher(text));
        find(scan, entryPath, "private key", PRIVATE_KEY_BLOCK.matcher(text));
        if (!isClass) {
            find(scan, entryPath, "mh.dispatcher.master-* value", MASTER_ASSIGNMENT.matcher(text));
        }
        if (isYaml) {
            find(scan, entryPath, "master-* value in YAML", MASTER_YAML_KEY.matcher(text));
        }
    }

    private static void find(Scan scan, String entryPath, String what, Matcher m) {
        while (m.find()) {
            final String found = m.group();
            scan.findings.add(new Finding(entryPath, what, found.length() > 40 ? found.substring(0, 40) + "..." : found));
        }
    }
}
