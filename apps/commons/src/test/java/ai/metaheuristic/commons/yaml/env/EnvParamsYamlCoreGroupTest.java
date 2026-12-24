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

package ai.metaheuristic.commons.yaml.env;

import ai.metaheuristic.commons.exceptions.CheckIntegrityFailedException;
import ai.metaheuristic.commons.exceptions.WrongVersionOfParamsException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * env.yaml v5 with coreGroups - the in-memory EnvParamsYaml holds the cores every group stands for, in cores
 */
@Execution(ExecutionMode.CONCURRENT)
public class EnvParamsYamlCoreGroupTest {

    private static final String ENV_YAML_WITH_CORE_GROUPS = """
        version: 5
        coreGroups:
          - code: 'proc-{1..10}'
            tags: rg, nrrvv
          - code: 'proc-{11}'
            tags: rg, nrrvv
        envs:
          - code: java-25
            exec: java -Dfile.encoding=UTF-8 -jar
            verify:
              run: true
              params: --version
        quotas:
          disabled: true
        """;

    private static final String ENV_YAML_60_CORES = """
        version: 5
        coreGroups:
          - code: 'proc-{1..60}'
            tags: rg
        quotas:
          disabled: true
        """;

    private static final String ENV_YAML_WITHOUT_CORE_GROUPS = """
        version: 5
        cores:
          - code: proc-01
            tags: rg, nrrvv
          - code: proc-02
            tags: rg, nrrvv
          - code: proc-03
            tags: ai
        envs:
          - code: java-25
            exec: java -Dfile.encoding=UTF-8 -jar
        quotas:
          disabled: true
        """;

    private static List<String> codes(EnvParamsYaml env) {
        return env.cores.stream().map(o -> o.code).toList();
    }

    private static List<String> tags(EnvParamsYaml env) {
        return env.cores.stream().map(o -> o.tags).toList();
    }

    @Test
    public void test_coreGroups_areReplacedWithTheirCores() {
        final EnvParamsYaml env = EnvParamsYamlUtils.BASE_YAML_UTILS.to(ENV_YAML_WITH_CORE_GROUPS);

        assertEquals(
            List.of("proc-1", "proc-2", "proc-3", "proc-4", "proc-5", "proc-6", "proc-7", "proc-8", "proc-9", "proc-10", "proc-11"),
            codes(env));
        for (EnvParamsYaml.Core core : env.cores) {
            assertEquals("rg, nrrvv", core.tags, core.code);
        }
        assertTrue(env.coreGroups.isEmpty(), "in memory every group is already in cores");

        assertEquals(1, env.envs.size());
        assertEquals("java-25", env.envs.get(0).code);
        assertEquals("java -Dfile.encoding=UTF-8 -jar", env.envs.get(0).exec);
        assertNotNull(env.envs.get(0).verify);
        assertTrue(env.envs.get(0).verify.run);
        assertEquals("--version", env.envs.get(0).verify.params);
    }

    @Test
    public void test_onlyCoreGroups_withoutCoresKey() {
        final String yaml = """
            version: 5
            coreGroups:
              - code: 'proc-{1..3}'
                tags: rg
            quotas:
              disabled: true
            """;
        assertFalse(yaml.contains("cores:"), yaml);

        final EnvParamsYaml env = EnvParamsYamlUtils.BASE_YAML_UTILS.to(yaml);

        assertEquals(List.of("proc-1", "proc-2", "proc-3"), codes(env));
        assertEquals(List.of("rg", "rg", "rg"), tags(env));
        assertTrue(env.coreGroups.isEmpty());
    }

    @Test
    public void test_coreGroup_60cores() {
        final EnvParamsYaml env = EnvParamsYamlUtils.BASE_YAML_UTILS.to(ENV_YAML_60_CORES);

        assertEquals(60, env.cores.size());
        assertEquals("proc-1", env.cores.get(0).code);
        assertEquals("proc-10", env.cores.get(9).code);
        assertEquals("proc-60", env.cores.get(59).code);
        assertEquals(IntStream.rangeClosed(1, 60).mapToObj(i -> "proc-" + i).toList(), codes(env));
        assertEquals(60, env.cores.stream().map(o -> o.code).distinct().count());
        for (EnvParamsYaml.Core core : env.cores) {
            assertEquals("rg", core.tags, core.code);
        }
    }

    @Test
    public void test_coresFirst_thenCoreGroupsInTheirOrder() {
        final String yaml = """
            version: 5
            cores:
              - code: main
                tags: stat
            coreGroups:
              - code: 'rg-{1..2}'
                tags: rg
              - code: 'gpu-{1..2}'
                tags: gpu
            quotas:
              disabled: true
            """;
        final EnvParamsYaml env = EnvParamsYamlUtils.BASE_YAML_UTILS.to(yaml);

        assertEquals(List.of("main", "rg-1", "rg-2", "gpu-1", "gpu-2"), codes(env));
        assertEquals(List.of("stat", "rg", "rg", "gpu", "gpu"), tags(env));
    }

    @Test
    public void test_coreGroupWithLeadingZero_keepsCodesOfCoresList() {
        final EnvParamsYaml env = EnvParamsYamlUtils.BASE_YAML_UTILS.to(ENV_YAML_60_CORES.replace("proc-{1..60}", "proc-{01..09}"));

        assertEquals(List.of("proc-01", "proc-02", "proc-03", "proc-04", "proc-05", "proc-06", "proc-07", "proc-08", "proc-09"), codes(env));
    }

    @Test
    public void test_coreGroupWithoutRange_isOneCore() {
        final EnvParamsYaml env = EnvParamsYamlUtils.BASE_YAML_UTILS.to(ENV_YAML_60_CORES.replace("'proc-{1..60}'", "proc-01"));

        assertEquals(List.of("proc-01"), codes(env));
    }

    @Test
    public void test_codeOfCore_isNotExpanded() {
        // only coreGroups are expanded - the code of a core in cores is taken as it is
        final EnvParamsYaml env = EnvParamsYamlUtils.BASE_YAML_UTILS.to(ENV_YAML_WITHOUT_CORE_GROUPS.replace("code: proc-01", "code: 'proc-{1..2}'"));

        assertEquals(List.of("proc-{1..2}", "proc-02", "proc-03"), codes(env));
    }

    @Test
    public void test_withoutCoreGroups_coresAreAsBefore() {
        final EnvParamsYaml env = EnvParamsYamlUtils.BASE_YAML_UTILS.to(ENV_YAML_WITHOUT_CORE_GROUPS);

        assertEquals(List.of("proc-01", "proc-02", "proc-03"), codes(env));
        assertEquals(List.of("rg, nrrvv", "rg, nrrvv", "ai"), tags(env));
        assertTrue(env.coreGroups.isEmpty());
    }

    @Test
    public void test_duplicateCodeOfCoresAndCoreGroups_isRefused() {
        // an overlap of definitions is refused while env.yaml is read, by EnvParamsYaml.checkIntegrity
        final String yaml = """
            version: 5
            cores:
              - code: proc-1
            coreGroups:
              - code: 'proc-{1..2}'
            quotas:
              disabled: true
            """;
        final CheckIntegrityFailedException e = assertThrows(CheckIntegrityFailedException.class, () -> EnvParamsYamlUtils.BASE_YAML_UTILS.to(yaml));
        assertNotNull(e.getMessage());
        assertTrue(e.getMessage().startsWith("01.135.010"), e.getMessage());
        assertTrue(e.getMessage().endsWith(": proc-1"), e.getMessage());
    }

    @Test
    public void test_overlappingDefinitionsOfCores() {
        final String yaml = """
            version: 5
            cores:
              - code: proc-1
            coreGroups:
              - code: 'proc-{1..10}'
                tags: rg, nrrvv
              - code: 'proc-{10}'
                tags: rg, nrrvv
            envs:
              - code: java-25
                exec: java -Dfile.encoding=UTF-8 -jar
                verify:
                  run: true
                  params: --version
            quotas:
              disabled: true
            """;
        final CheckIntegrityFailedException e = assertThrows(CheckIntegrityFailedException.class, () -> EnvParamsYamlUtils.BASE_YAML_UTILS.to(yaml));
        assertNotNull(e.getMessage());
        assertTrue(e.getMessage().startsWith("01.135.010"), e.getMessage());
        assertTrue(e.getMessage().endsWith(": proc-1, proc-10"), e.getMessage());
    }

    @Test
    public void test_duplicateCodeInCores_isRefused() {
        final String yaml = """
            version: 5
            cores:
              - code: proc-01
              - code: proc-02
              - code: proc-01
            quotas:
              disabled: true
            """;
        final CheckIntegrityFailedException e = assertThrows(CheckIntegrityFailedException.class, () -> EnvParamsYamlUtils.BASE_YAML_UTILS.to(yaml));
        assertNotNull(e.getMessage());
        assertTrue(e.getMessage().startsWith("01.135.010"), e.getMessage());
        assertTrue(e.getMessage().endsWith(": proc-01"), e.getMessage());
    }

    @Test
    public void test_partlyOverlappingCoreGroups_areRefused() {
        final String yaml = """
            version: 5
            coreGroups:
              - code: 'proc-{1..5}'
              - code: 'proc-{4..8}'
            quotas:
              disabled: true
            """;
        final CheckIntegrityFailedException e = assertThrows(CheckIntegrityFailedException.class, () -> EnvParamsYamlUtils.BASE_YAML_UTILS.to(yaml));
        assertNotNull(e.getMessage());
        assertTrue(e.getMessage().startsWith("01.135.010"), e.getMessage());
        assertTrue(e.getMessage().endsWith(": proc-4, proc-5"), e.getMessage());
    }

    @Test
    public void test_paddedAndNotPaddedCodes_doNotOverlap() {
        // proc-01 and proc-1 are different codes of cores
        final String yaml = """
            version: 5
            coreGroups:
              - code: 'proc-{01..03}'
              - code: 'proc-{1..3}'
            quotas:
              disabled: true
            """;
        final EnvParamsYaml env = EnvParamsYamlUtils.BASE_YAML_UTILS.to(yaml);

        assertEquals(List.of("proc-01", "proc-02", "proc-03", "proc-1", "proc-2", "proc-3"), codes(env));
    }

    @Test
    public void test_roundTrip_keepsExpandedCores() {
        final EnvParamsYaml env = EnvParamsYamlUtils.BASE_YAML_UTILS.to(ENV_YAML_WITH_CORE_GROUPS);

        final String s = EnvParamsYamlUtils.BASE_YAML_UTILS.toString(env);
        assertFalse(s.contains("{1..10}"), s);
        assertFalse(s.contains("{11}"), s);

        final EnvParamsYaml env1 = EnvParamsYamlUtils.BASE_YAML_UTILS.to(s);
        assertEquals(env, env1);
        assertEquals(codes(env), codes(env1));
        assertEquals(tags(env), tags(env1));
        assertEquals(11, env1.cores.size());
        assertTrue(env1.coreGroups.isEmpty());
    }

    @Test
    public void test_malformedCoreGroup_failsIntegrity() {
        final CheckIntegrityFailedException e = assertThrows(CheckIntegrityFailedException.class,
            () -> EnvParamsYamlUtils.BASE_YAML_UTILS.to(ENV_YAML_WITH_CORE_GROUPS.replace("proc-{1..10}", "proc-{10..1}")));
        assertNotNull(e.getMessage());
        assertTrue(e.getMessage().startsWith("01.133.030"), e.getMessage());
    }

    @Test
    public void test_mistypedKey_isRejected() {
        // a mistyped key isn't skipped silently - YamlUtils.init doesn't skip missing properties
        assertThrows(WrongVersionOfParamsException.class,
            () -> EnvParamsYamlUtils.BASE_YAML_UTILS.to(ENV_YAML_WITH_CORE_GROUPS.replace("coreGroups:", "coreGrups:")));
    }
}
