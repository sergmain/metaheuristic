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

import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.dispatcher.account.ExternalAccountService;
import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.ai.dispatcher.beans.SsoGroupMapping;
import ai.metaheuristic.ai.dispatcher.beans.SsoProvider;
import ai.metaheuristic.ai.dispatcher.company.CompanyService;
import ai.metaheuristic.ai.dispatcher.data.CompanyData;
import ai.metaheuristic.ai.dispatcher.repositories.AccountRepository;
import ai.metaheuristic.ai.dispatcher.repositories.SsoGroupMappingRepository;
import ai.metaheuristic.ai.dispatcher.repositories.SsoProviderRepository;
import ai.metaheuristic.ai.dispatcher.sso.SsoProviderTxService;
import ai.metaheuristic.ai.sec.ThreeAAuditService;
import ai.metaheuristic.threea.sso.rest.SsoAdminRestController;
import ai.metaheuristic.api.EnumsApi;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Clock;
import java.util.List;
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

    /** plan 079, item 17: the key is made here, at the Dispatcher's start, and lives in memory only. */
    @Bean
    public BearerTokenService ssoBearerTokenService() {
        return new BearerTokenService(Clock.systemUTC());
    }

    @Bean
    public SsoSessions ssoSessions(SsoProviderRepository ssoProviderRepository, SsoGroupMappingRepository ssoGroupMappingRepository,
                                   ExternalAccountService externalAccountService, CompanyService companyService,
                                   BearerTokenService ssoBearerTokenService, ThreeAAuditService threeAAuditService) {
        return new SsoSessions(
                ssoGroupMappingRepository::findByProviderIdAndGroupValues,
                mappingById(ssoGroupMappingRepository),
                enabledProviderById(ssoProviderRepository),
                externalAccounts(externalAccountService),
                companyUniqueId -> {
                    final CompanyData.CompanyWithRevision c = companyService.getCurrentByUniqueId(companyUniqueId);
                    return c == null ? "#" + companyUniqueId : c.name();
                },
                ssoBearerTokenService,
                threeAAuditService::record);
    }

    @Bean
    public SsoAuthenticationMechanism ssoAuthenticationMechanism(SsoProviderRepository ssoProviderRepository, SsoGroupMappingRepository ssoGroupMappingRepository,
                                                                 AccountRepository accountRepository, Globals globals, SsoSessions ssoSessions,
                                                                 BearerTokenService ssoBearerTokenService, ThreeAAuditService threeAAuditService) {
        final LongFunction<@Nullable SsoProvider> enabledProviderById = enabledProviderById(ssoProviderRepository);
        final DbRelyingPartyRegistrationRepository registrations = new DbRelyingPartyRegistrationRepository(enabledProviderById);
        return new SsoAuthenticationMechanism(
                registrations,
                enabledProviderById,
                new SsoSuccessHandler(ssoSessions, () -> globals.corsAllowedOrigins, threeAAuditService::record),
                SsoAuthenticationMechanism.auditingFailureHandler(threeAAuditService::record, () -> globals.corsAllowedOrigins),
                SsoReturnUrls.captureFilter(registrations, () -> globals.corsAllowedOrigins, threeAAuditService::record),
                new SsoBearerTokenFilter(ssoBearerTokenService,
                        id -> accountRepository.findById(id).orElse(null),
                        mappingById(ssoGroupMappingRepository),
                        enabledProviderById,
                        threeAAuditService::record));
    }

    @Bean
    public SsoSelectionController ssoSelectionController(SsoSessions ssoSessions) {
        return new SsoSelectionController(ssoSessions);
    }

    /** plan 079, item 14: an audit sink - it sees the refused sign-ins' group values. */
    @Bean
    public UnmappedGroups ssoUnmappedGroups() {
        return new UnmappedGroups();
    }

    @Bean
    public SsoAdminService ssoAdminService(SsoProviderRepository ssoProviderRepository, SsoGroupMappingRepository ssoGroupMappingRepository,
                                           SsoProviderTxService ssoProviderTxService, CompanyService companyService,
                                           UnmappedGroups ssoUnmappedGroups, SsoAuthenticationMechanism ssoAuthenticationMechanism, Globals globals) {
        return new SsoAdminService(
                new SsoAdminService.Store() {
                    @Override
                    public List<SsoProvider> providers() {
                        return ssoProviderRepository.findAllOrdered();
                    }

                    @Override
                    public @Nullable SsoProvider provider(long id) {
                        return ssoProviderRepository.findById(id).orElse(null);
                    }

                    @Override
                    public @Nullable SsoProvider providerByEntityId(String entityId) {
                        return ssoProviderTxService.findByEntityId(entityId);
                    }

                    @Override
                    public SsoProvider createProvider(SsoProvider provider) {
                        return ssoProviderTxService.createWithMappings(provider, List.of());
                    }

                    @Override
                    public SsoProvider saveProvider(SsoProvider provider) {
                        return ssoProviderRepository.save(provider);
                    }

                    @Override
                    public List<SsoGroupMapping> mappings(long providerId) {
                        return ssoGroupMappingRepository.findByProviderId(providerId);
                    }

                    @Override
                    public @Nullable SsoGroupMapping mapping(long id) {
                        return ssoGroupMappingRepository.findById(id).orElse(null);
                    }

                    @Override
                    public SsoGroupMapping createMapping(SsoGroupMapping mapping) {
                        return ssoGroupMappingRepository.save(mapping);
                    }

                    @Override
                    public void deleteMapping(long id) {
                        ssoGroupMappingRepository.deleteById(id);
                    }
                },
                companyUniqueId -> companyService.getCurrentByUniqueId(companyUniqueId) != null,
                ssoUnmappedGroups,
                ssoAuthenticationMechanism.registrations()::invalidate,
                () -> globals.threeALocalEnabled,
                Clock.systemUTC());
    }

    @Bean
    public SsoAdminRestController ssoAdminRestController(SsoAdminService ssoAdminService) {
        return new SsoAdminRestController(ssoAdminService);
    }

    /** plan 079, item 18: an ordinary bean initialization - the bootstrap runs once, at the Dispatcher's start. */
    @Bean(initMethod = "run")
    public SsoBootstrap ssoBootstrap(Environment environment, SsoProviderTxService ssoProviderTxService, CompanyService companyService,
                                     ThreeAAuditService threeAAuditService) {
        return new SsoBootstrap(
                () -> SsoBootstrapProperties.bind(environment),
                new SsoBootstrap.Store() {
                    @Override
                    public @Nullable SsoProvider findByEntityId(String entityId) {
                        return ssoProviderTxService.findByEntityId(entityId);
                    }

                    @Override
                    public SsoProvider create(SsoProvider provider, List<SsoGroupMapping> mappings) {
                        return ssoProviderTxService.createWithMappings(provider, mappings);
                    }
                },
                companyUniqueId -> companyService.getCurrentByUniqueId(companyUniqueId) != null,
                threeAAuditService::record,
                Clock.systemUTC());
    }

    static LongFunction<@Nullable SsoProvider> enabledProviderById(SsoProviderRepository ssoProviderRepository) {
        return id -> ssoProviderRepository.findById(id).filter(p -> p.enabled).orElse(null);
    }

    static LongFunction<@Nullable SsoGroupMapping> mappingById(SsoGroupMappingRepository ssoGroupMappingRepository) {
        return id -> ssoGroupMappingRepository.findById(id).orElse(null);
    }

    /**
     * Two first sign-ins of one person into one company at the same moment: the second breaks the unique key
     * (EXT_SUBJECT, COMPANY_ID), its transaction rolls back, and the account the first one created is used.
     */
    static SsoSessions.ExternalAccounts externalAccounts(ExternalAccountService externalAccountService) {
        return (subject, companyUniqueId, providerId, roles) -> {
            try {
                return externalAccountService.findOrCreate(subject, companyUniqueId, EnumsApi.RoleManager.sso, providerId, roles);
            }
            catch (DataIntegrityViolationException e) {
                final Account account = externalAccountService.find(subject, companyUniqueId);
                if (account == null) {
                    throw e;
                }
                return account;
            }
        };
    }
}
