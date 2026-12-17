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

package ai.metaheuristic.threea.emulator;

import ai.metaheuristic.ai.dispatcher.beans.SsoGroupMapping;
import ai.metaheuristic.ai.dispatcher.beans.SsoProvider;
import ai.metaheuristic.ai.dispatcher.company.CompanyService;
import ai.metaheuristic.ai.dispatcher.repositories.SsoGroupMappingRepository;
import ai.metaheuristic.ai.dispatcher.repositories.SsoProviderRepository;
import ai.metaheuristic.ai.dispatcher.sso.SsoProviderTxService;
import ai.metaheuristic.ai.sec.ThreeAAuditService;
import ai.metaheuristic.threea.emulator.rest.SsoEmulatorRestController;
import ai.metaheuristic.threea.sso.SsoAuthenticationMechanism;
import ai.metaheuristic.threea.sso.SsoAutoConfiguration;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;

import java.time.Clock;
import java.util.List;

/**
 * plan 079, 2026-12-17 - wires the SSO emulator into a Dispatcher that has this module on its classpath and
 * {@code mh.3a.sso-emulator.enabled=true} - the evaluation assembly ({@code apps/metaheuristic-aws-eval}). Without the
 * property nothing of this module is created.
 */
@AutoConfiguration(after = SsoAutoConfiguration.class)
@Profile("dispatcher")
@ConditionalOnProperty(prefix = "mh.3a.sso-emulator", name = "enabled", havingValue = "true")
public class SsoEmulatorAutoConfiguration {

    /** The key is made here, at the Dispatcher's start, and lives in memory only. */
    @Bean
    public EmulatedIdp ssoEmulatedIdp() {
        return new EmulatedIdp(Clock.systemUTC());
    }

    @Bean
    public EmulatedUsers ssoEmulatedUsers() {
        return new EmulatedUsers();
    }

    @Bean
    public SsoEmulatorMechanism ssoEmulatorMechanism(EmulatedIdp ssoEmulatedIdp, EmulatedUsers ssoEmulatedUsers, ThreeAAuditService threeAAuditService) {
        return new SsoEmulatorMechanism(new SsoEmulatorFilter(ssoEmulatedIdp, ssoEmulatedUsers, threeAAuditService::record, Clock.systemUTC()));
    }

    /** Once, at the Dispatcher's start: the emulator's provider row with this start's certificate. */
    @Bean(initMethod = "run")
    public SsoEmulatorRegistration ssoEmulatorRegistration(EmulatedIdp ssoEmulatedIdp, SsoProviderTxService ssoProviderTxService,
                                                           SsoProviderRepository ssoProviderRepository, SsoGroupMappingRepository ssoGroupMappingRepository,
                                                           CompanyService companyService, ThreeAAuditService threeAAuditService,
                                                           SsoAuthenticationMechanism ssoAuthenticationMechanism) {
        return new SsoEmulatorRegistration(
                ssoEmulatedIdp,
                new SsoEmulatorRegistration.Store() {
                    @Override
                    public @Nullable SsoProvider findByEntityId(String entityId) {
                        return ssoProviderTxService.findByEntityId(entityId);
                    }

                    @Override
                    public SsoProvider create(SsoProvider provider, List<SsoGroupMapping> mappings) {
                        return ssoProviderTxService.createWithMappings(provider, mappings);
                    }

                    @Override
                    public SsoProvider save(SsoProvider provider) {
                        return ssoProviderRepository.save(provider);
                    }

                    @Override
                    public List<SsoGroupMapping> mappings(long providerId) {
                        return ssoGroupMappingRepository.findByProviderId(providerId);
                    }

                    @Override
                    public SsoGroupMapping createMapping(SsoGroupMapping mapping) {
                        return ssoGroupMappingRepository.save(mapping);
                    }
                },
                companyUniqueId -> companyService.getCurrentByUniqueId(companyUniqueId) != null,
                ssoAuthenticationMechanism.registrations()::invalidate,
                threeAAuditService::record,
                Clock.systemUTC());
    }

    @Bean
    public SsoEmulatorRestController ssoEmulatorRestController(EmulatedUsers ssoEmulatedUsers) {
        return new SsoEmulatorRestController(ssoEmulatedUsers);
    }
}
