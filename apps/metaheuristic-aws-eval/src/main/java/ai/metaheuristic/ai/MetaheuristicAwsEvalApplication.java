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

import ai.metaheuristic.standalone.StatusFileUtils;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.Strings;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.time.LocalDateTime;

import static ai.metaheuristic.ai.MetaheuristicStatus.APP_UUID;
import static ai.metaheuristic.ai.MetaheuristicStatus.initAppStatus;

/**
 * plan 079, 2026-12-17 - the evaluation assembly's entry point, the AWS assembly's ({@code MetaheuristicAwsApplication})
 * start. {@code mh-3a-sso-emulator} comes in as an auto-configuration, switched on by this assembly's
 * {@code classpath:/config/application.properties}. ❗ Evaluation only - it holds the emulator's passwords.
 */
@SpringBootApplication
@Slf4j
public class MetaheuristicAwsEvalApplication {

    static void main(String[] args) {
        initAppStatus(args);
        System.out.println("Metaheuristic for AWS (evaluation, SSO emulator) was started at " + LocalDateTime.now() + ", uuid: " + APP_UUID);
        final String encoding = System.getProperty("file.encoding");
        if (!Strings.CI.equalsAny(encoding, "utf8", "utf-8")) {
            System.out.println("Must be run with -Dfile.encoding=UTF-8, actual file.encoding: " + encoding);
            System.exit(-1);
        }
        try {
            SpringApplication.run(MetaheuristicAwsEvalApplication.class, args);
        } catch (Throwable th) {
            log.error("error", th);
            if (MetaheuristicStatus.metaheuristicStatusFilePath != null) {
                StatusFileUtils.appendError(MetaheuristicStatus.metaheuristicStatusFilePath, th);
            }
            System.exit(-2);
        }
    }
}
