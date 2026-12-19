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

import lombok.SneakyThrows;
import org.springframework.core.io.Resource;

import java.io.InputStream;

/**
 * plan 081: the default env.yaml from a Spring Resource - classpath: (an assembly ships its env.yaml in its jar) or file:.
 */
public class ResourceEnvYamlProvider implements EnvYamlProvider {
    public final Resource resource;

    public ResourceEnvYamlProvider(Resource resource) {
        this.resource = resource;
    }

    @SneakyThrows
    @Override
    public InputStream provide() {
        return resource.getInputStream();
    }
}
