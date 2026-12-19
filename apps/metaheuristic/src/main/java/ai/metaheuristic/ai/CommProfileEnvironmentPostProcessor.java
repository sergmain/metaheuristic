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

import ai.metaheuristic.ai.utils.SpringHelpersUtils;
import org.apache.commons.logging.Log;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.Arrays;
import java.util.Set;

/**
 * plan 081: adds the comm profile a launch names none of - comm-jvm when the Processor shares the Dispatcher's JVM
 * (profiles dispatcher and processor), comm-remote for a Processor alone. Runs right after the config data is read, so
 * spring.profiles.active from any source is already resolved, and before any bean definition exists, so every
 * {@code @Profile} sees the added profile.
 *
 * <p>Registered in META-INF/spring.factories.
 *
 * <p>Error code prefix: {@code 01.871.} (unique to this class).
 */
public class CommProfileEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    public static final int ORDER = ConfigDataEnvironmentPostProcessor.ORDER + 1;

    // the logging system isn't initialized yet when environment post-processors run - DeferredLogFactory replays the line
    private final Log log;

    public CommProfileEnvironmentPostProcessor(DeferredLogFactory logFactory) {
        this.log = logFactory.getLog(CommProfileEnvironmentPostProcessor.class);
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        final String profile = SpringHelpersUtils.deriveCommProfile(Set.copyOf(Arrays.asList(environment.getActiveProfiles())));
        if (profile==null) {
            return;
        }
        environment.addActiveProfile(profile);
        log.info("01.871.010 profile " + profile + " was added to the active profiles " + Arrays.toString(environment.getActiveProfiles()));
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
