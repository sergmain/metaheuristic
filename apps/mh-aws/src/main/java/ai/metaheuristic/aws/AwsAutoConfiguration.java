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

import ai.metaheuristic.aws.storage.S3StorageProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;

/**
 * Auto-configuration for AWS plugin - drop-in plugin architecture (same shape as LegalAutoConfiguration).
 *
 * Registered via META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports
 * so Spring Boot picks it up automatically when the jar is on the classpath.
 *
 * The host MH dispatcher needs NO changes to include this module. The S3 blob storage
 * bean activates only when profiles "dispatcher & external-storage & s3-storage" are all active.
 *
 * Profile registration: the plugin owns the "s3-storage" and "aws-lm" profile names and registers
 * them with MH via SpringHelpersUtils.registerProfile() from AwsProfileRegistrar, so MH's profile
 * validator doesn't reject them as "unknown". MH itself stays unaware of plugin-specific profile
 * names, which is why neither appears in SpringHelpersUtils#POSSIBLE_PROFILES.
 *
 * "aws-lm" selects the AWS licence backend. It is registered here rather than by MH for the same
 * reason as "s3-storage": a profile that only means something when this jar is on the classpath
 * should only be ACCEPTED when this jar is on the classpath. Activating it against a build that
 * excludes this module is a misconfiguration, and MH's validator rejecting it as unknown is the
 * correct answer rather than a false one.
 *
 * @author Sergio Lissner
 */
@AutoConfiguration
@ComponentScan(basePackages = "ai.metaheuristic.aws")
@EnableConfigurationProperties(S3StorageProperties.class)
@Slf4j
public class AwsAutoConfiguration {

    static {
        log.info("AwsAutoConfiguration class loaded");
        // ! Profile registration deliberately does NOT happen here. A static initializer on an
        // auto-config class runs too late: auto-configuration bean definitions are registered after
        // component-scanned ones, so MH's profile check has already run and exited the JVM by then.
        // See AwsProfileRegistrar, an EnvironmentPostProcessor that runs before the context exists.
    }
}
