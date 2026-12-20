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

import ai.metaheuristic.commons.yaml.env.EnvParamsYaml;
import ai.metaheuristic.commons.yaml.env.EnvParamsYamlUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 081, Phase 16 - the env.yaml the AWS assemblies' Processor gets from classpath:mh-aws/processor-env.yaml.
 */
@Execution(ExecutionMode.CONCURRENT)
public class MhAwsProcessorEnvYamlTest {

    private static EnvParamsYaml envYaml() throws IOException {
        try (InputStream is = MhAwsProcessorEnvYamlTest.class.getClassLoader().getResourceAsStream("mh-aws/processor-env.yaml")) {
            assertNotNull(is, "mh-aws/processor-env.yaml isn't on the classpath");
            final EnvParamsYaml envYaml = EnvParamsYamlUtils.BASE_YAML_UTILS.to(new String(is.readAllBytes(), StandardCharsets.UTF_8));
            assertNotNull(envYaml);
            return envYaml;
        }
    }

    @Test
    public void test_oneProcessorCore() throws IOException {
        assertEquals(List.of("proc-01"), envYaml().cores.stream().map(o -> o.code).toList());
    }

    @Test
    public void test_java25AndPython3() throws IOException {
        final EnvParamsYaml envYaml = envYaml();
        assertEquals(List.of("java-25", "python-3"), envYaml.envs.stream().map(o -> o.code).toList());
        // amazoncorretto:25 has no other runtime; the Function's JVM fits the CF 13 task beside the Dispatcher
        assertEquals("java -Xms128m -Xmx256m -Dfile.encoding=UTF-8 -jar", envYaml.envs.getFirst().exec);
        // 2026-12-19: CF 13's mh container installs python3.13 (dnf, Amazon Linux 2023) before it starts MH
        assertEquals("python3.13", envYaml.envs.get(1).exec);
    }
}
