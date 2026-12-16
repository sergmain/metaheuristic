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
import org.springframework.boot.SpringApplication;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Registers this module's profile names with MH's profile validator, before the application context
 * exists.
 *
 * <p>❗ This used to live in {@link AwsAutoConfiguration}'s static initializer and could not work.
 * Spring registers auto-configuration bean definitions AFTER component-scanned ones, so that static
 * initializer runs in a strictly later phase than any ordinary bean — and MH's profile check is an
 * ordinary bean. It therefore ran first, found "s3-storage" unknown, and killed the JVM with exit
 * -501. No bean ordering can fix that, because the two events are not in the same phase.
 *
 * <p>The bug had never been observed only because nothing activated these profiles in a context that
 * also ran the check: the test suites use "disk-storage", and the AWS licence backend is not wired.
 * The first real S3 deployment would have hit it.
 *
 * <p>An {@code EnvironmentPostProcessor} runs while the environment is being prepared, before a
 * single bean definition is registered, which makes registration unconditionally earlier than
 * validation instead of merely likely to be.
 *
 * @author Sergio Lissner
 */
public class AwsProfileRegistrar implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        SpringHelpersUtils.registerProfile("s3-storage");
        SpringHelpersUtils.registerProfile("aws-lm");
    }
}
