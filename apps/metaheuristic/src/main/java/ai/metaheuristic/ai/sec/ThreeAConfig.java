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

package ai.metaheuristic.ai.sec;

import ai.metaheuristic.ai.Globals;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The beans of the {@code local} 3A implementation (plan 079) - the password/DB one that lives in {@code srv}. The
 * other implementations bring their own beans from their own modules ({@code mh-3a-sso}, {@code mh-aws}).
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Configuration
public class ThreeAConfig {

    /**
     * plan 079, Phase 21: the audit sink of an assembly - {@value #AUDIT_SINK_LOG} (the default: the log category
     * {@code mh.audit}) or {@value #AUDIT_SINK_JSON_STDOUT} (one JSON line per event on stdout, {@code mh-aws}; the AWS
     * assembly's). One sink, so an event is never recorded twice.
     */
    public static final String AUDIT_SINK = "mh.3a.audit.sink";
    public static final String AUDIT_SINK_LOG = "log";
    public static final String AUDIT_SINK_JSON_STDOUT = "json-stdout";

    @Bean
    public LocalAuthenticationMechanism localAuthenticationMechanism(Globals globals) {
        return new LocalAuthenticationMechanism(globals);
    }

    @Bean
    public PasswordDispatcherCredentialProvider passwordDispatcherCredentialProvider() {
        return new PasswordDispatcherCredentialProvider();
    }

    /** The audit sink of the local and sso implementations - the log category {@code mh.audit}. */
    @Bean
    @ConditionalOnProperty(name = AUDIT_SINK, havingValue = AUDIT_SINK_LOG, matchIfMissing = true)
    public LogAuditSink logAuditSink() {
        return new LogAuditSink();
    }
}
