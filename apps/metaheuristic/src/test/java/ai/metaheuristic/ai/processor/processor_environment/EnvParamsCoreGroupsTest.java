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

package ai.metaheuristic.ai.processor.processor_environment;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.processor.data.ProcessorData;
import ai.metaheuristic.commons.exceptions.CheckIntegrityFailedException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static ai.metaheuristic.ai.processor.processor_environment.JvmDispatcherLookupExtendedParams.JVM_DISPATCHER;
import static org.junit.jupiter.api.Assertions.*;

/**
 * a Processor whose env.yaml defines its cores with coreGroups only - no 'cores' key at all
 */
@Execution(ExecutionMode.CONCURRENT)
public class EnvParamsCoreGroupsTest {

    private static final String ENV_YAML_ONLY_CORE_GROUPS = """
        version: 5
        coreGroups:
          - code: 'proc-{1..60}'
            tags: rg, nrvv
        envs:
          - code: java-25
            exec: java -Dfile.encoding=UTF-8 -jar
        quotas:
          disabled: true
        """;

    private static EnvParams initEnvParams(Path processorPath, String envYaml) throws IOException {
        Files.writeString(processorPath.resolve(Consts.ENV_YAML_FILE_NAME), envYaml, StandardCharsets.UTF_8);
        final EnvParams envParams = new EnvParams();
        envParams.init(processorPath, null, 100, false);
        return envParams;
    }

    private static List<String> expectedCodes(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> "proc-" + i).toList();
    }

    @Test
    public void test_onlyCoreGroups_envParamsHoldTheirCores(@TempDir Path processorPath) throws IOException {
        assertFalse(ENV_YAML_ONLY_CORE_GROUPS.contains("cores:"), ENV_YAML_ONLY_CORE_GROUPS);

        final EnvParams envParams = initEnvParams(processorPath, ENV_YAML_ONLY_CORE_GROUPS);

        assertEquals(expectedCodes(60), envParams.getEnvParamsYaml().cores.stream().map(o -> o.code).toList());
        assertEquals("rg, nrvv", envParams.getTags("proc-1"));
        assertEquals("rg, nrvv", envParams.getTags("proc-37"));
        assertEquals("rg, nrvv", envParams.getTags("proc-60"));
        assertNull(envParams.getTags("proc-61"));
        assertNull(envParams.getTags("proc-{1..60}"));
    }

    @Test
    public void test_onlyCoreGroups_metadataRegistersEveryCore(@TempDir Path processorPath) throws IOException {
        final String envYaml = ENV_YAML_ONLY_CORE_GROUPS.replace(
            "  - code: 'proc-{1..60}'\n    tags: rg, nrvv\n",
            "  - code: 'proc-{1..10}'\n    tags: rg, nrvv\n  - code: 'proc-{11}'\n    tags: gpu\n");
        assertTrue(envYaml.contains("proc-{11}"), envYaml);
        final EnvParams envParams = initEnvParams(processorPath, envYaml);

        final MetadataParams metadataParams = new MetadataParams(processorPath, envParams, new JvmDispatcherLookupExtendedParams());

        assertEquals(expectedCodes(11), List.copyOf(metadataParams.getProcessorSession(JVM_DISPATCHER).cores.keySet()));

        final Set<String> refCodes = metadataParams.getAllCoresForDispatcherUrl(JVM_DISPATCHER).stream()
            .map(o -> o.coreCode).collect(Collectors.toSet());
        assertEquals(Set.copyOf(expectedCodes(11)), refCodes);

        final ProcessorData.ProcessorCoreAndProcessorIdAndDispatcherUrlRef ref = metadataParams.getCoreRef("proc-11", JVM_DISPATCHER);
        assertNotNull(ref);
        assertEquals("proc-11", ref.coreCode);
        assertNull(ref.coreId, "the core isn't registered at the Dispatcher yet");
        assertEquals("gpu", envParams.getTags("proc-11"));
        assertEquals("rg, nrvv", envParams.getTags("proc-10"));

        assertTrue(Files.exists(processorPath.resolve(Consts.METADATA_YAML_FILE_NAME)));
    }

    @Test
    public void test_duplicateCodeOfCoresAndCoreGroups_isRefused(@TempDir Path processorPath) {
        final String envYaml = """
            version: 5
            cores:
              - code: proc-1
            coreGroups:
              - code: 'proc-{1..2}'
            quotas:
              disabled: true
            """;

        final CheckIntegrityFailedException e = assertThrows(CheckIntegrityFailedException.class, () -> initEnvParams(processorPath, envYaml));
        assertNotNull(e.getMessage());
        assertTrue(e.getMessage().startsWith("01.135.010"), e.getMessage());
        assertTrue(e.getMessage().endsWith(": proc-1"), e.getMessage());
    }
}
