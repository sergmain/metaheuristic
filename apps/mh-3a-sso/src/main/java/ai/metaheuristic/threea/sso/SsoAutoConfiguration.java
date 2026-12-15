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

package ai.metaheuristic.threea.sso;

import ai.metaheuristic.ai.dispatcher.beans.SsoProvider;
import ai.metaheuristic.ai.dispatcher.repositories.SsoProviderRepository;
import ai.metaheuristic.ai.sec.ThreeAAuditService;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;

import java.util.function.LongFunction;

/**
 * plan 079: wires the {@code sso} mechanism into a Dispatcher that has this module on its classpath - the
 * self-hosted assembly and the AWS one. MH's security chain applies every enabled {@code MhAuthenticationMechanism}
 * bean; whether anybody can sign in through SSO is decided by the enabled rows of MH_SSO_PROVIDER, not by a rebuild.
 *
 * <p>The registration repository is held by the mechanism and is no bean of its own, so no auto-configuration of
 * Spring Boot reacts to a {@code RelyingPartyRegistrationRepository} in the context.
 */
@AutoConfiguration
@Profile("dispatcher")
public class SsoAutoConfiguration {

    @Bean
    public SsoAuthenticationMechanism ssoAuthenticationMechanism(SsoProviderRepository ssoProviderRepository, ThreeAAuditService threeAAuditService) {
        final LongFunction<@Nullable SsoProvider> enabledProviderById = enabledProviderById(ssoProviderRepository);
        return new SsoAuthenticationMechanism(
                new DbRelyingPartyRegistrationRepository(enabledProviderById),
                enabledProviderById,
                SsoAuthenticationMechanism.refusingSuccessHandler(threeAAuditService::record),
                SsoAuthenticationMechanism.auditingFailureHandler(threeAAuditService::record));
    }

    static LongFunction<@Nullable SsoProvider> enabledProviderById(SsoProviderRepository ssoProviderRepository) {
        return id -> ssoProviderRepository.findById(id).filter(p -> p.enabled).orElse(null);
    }
}
