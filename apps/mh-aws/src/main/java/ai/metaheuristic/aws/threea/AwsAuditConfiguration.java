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

package ai.metaheuristic.aws.threea;

import ai.metaheuristic.ai.sec.ThreeAConfig;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * plan 079, item 21: the audit sink of the AWS assembly - on with {@code mh.3a.audit.sink=json-stdout}, which also
 * switches {@code srv}'s log sink off ({@link ThreeAConfig#AUDIT_SINK}). A Dispatcher that only has this module on its
 * classpath (S3 storage, the AWS licence) keeps the log sink.
 */
@Configuration(proxyBeanMethods = false)
public class AwsAuditConfiguration {

    @Bean
    @ConditionalOnProperty(name = ThreeAConfig.AUDIT_SINK, havingValue = ThreeAConfig.AUDIT_SINK_JSON_STDOUT)
    public JsonStdoutAuditSink jsonStdoutAuditSink() {
        return new JsonStdoutAuditSink(System.out);
    }
}
