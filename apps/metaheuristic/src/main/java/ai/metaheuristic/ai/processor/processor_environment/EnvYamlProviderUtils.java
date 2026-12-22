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

import ai.metaheuristic.commons.S;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.util.ResourceUtils;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * plan 081: where the default env.yaml (mh.processor.default-env-yaml-file) comes from. A location with the prefix
 * classpath: or file: is resolved by Spring's ResourceLoader; a location without a prefix is a file path, as before -
 * in a web application context Spring would resolve an unprefixed location as a servlet-context resource.
 */
public class EnvYamlProviderUtils {

    /**
     * @return null - no location given, or nothing at it; otherwise the provider of its content
     */
    public static @Nullable EnvYamlProvider provider(@Nullable String location, ResourceLoader resourceLoader) {
        if (S.b(location)) {
            return null;
        }
        if (location.startsWith(ResourceUtils.CLASSPATH_URL_PREFIX) || location.startsWith(ResourceUtils.FILE_URL_PREFIX)) {
            final Resource resource = resourceLoader.getResource(location);
            return resource.exists() ? new ResourceEnvYamlProvider(resource) : null;
        }
        final Path path = Path.of(location);
        return Files.exists(path) ? new FileEnvYamlProvider(path) : null;
    }

    /**
     * @param envYamlFileExists ${processorPath}/env.yaml exists - EnvParams uses the provider only when it doesn't
     * @return true - startup can't get an env.yaml
     */
    public static boolean envYamlMissing(boolean envYamlFileExists, @Nullable EnvYamlProvider provider) {
        return !envYamlFileExists && provider==null;
    }
}
