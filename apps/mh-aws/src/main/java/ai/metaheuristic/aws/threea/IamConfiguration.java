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

import ai.metaheuristic.ai.dispatcher.account.ExternalAccountService;
import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.ai.dispatcher.beans.IamRoleMapping;
import ai.metaheuristic.ai.dispatcher.company.CompanyService;
import ai.metaheuristic.ai.dispatcher.repositories.IamRoleMappingRepository;
import ai.metaheuristic.ai.sec.ThreeAAuditService;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.aws.threea.rest.IamAdminRestController;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.regions.providers.DefaultAwsRegionProviderChain;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * plan 079, item 20: wires the {@code iam} mechanism. Found by {@code AwsAutoConfiguration}'s component scan, so it is
 * there whenever this module is on the classpath - the AWS assembly.
 *
 * <ul>
 *     <li>Processor side, every profile: {@link IamDispatcherCredentialProvider} serves {@code authType: iam} of a
 *     dispatcher lookup; a lookup of another auth type never touches it.</li>
 *     <li>Dispatcher side: {@link IamAuthenticationMechanism}, on with {@code mh.3a.iam.enabled}; the bootstrap of
 *     {@code mh.3a.bootstrap.iam.roles[i]}; the management API.</li>
 * </ul>
 *
 * <p>Error code prefix: {@code 05.106.} (unique to this class).
 */
@Configuration(proxyBeanMethods = false)
@Slf4j
public class IamConfiguration {

    /** How long the Dispatcher waits for STS. */
    static final Duration STS_TIMEOUT = Duration.ofSeconds(10);

    @Bean
    public IamDispatcherCredentialProvider iamDispatcherCredentialProvider(Environment environment) {
        final DefaultCredentialsProvider credentials = DefaultCredentialsProvider.create();
        return new IamDispatcherCredentialProvider(credentials::resolveCredentials,
                () -> IamProperties.bind(environment).sts(IamConfiguration::awsRegion), Clock.systemUTC());
    }

    @Bean
    @Profile("dispatcher")
    public IamAuthenticationMechanism iamAuthenticationMechanism(Environment environment, IamRoleMappingRepository iamRoleMappingRepository,
                                                                 ExternalAccountService externalAccountService, ThreeAAuditService threeAAuditService) {
        final IamProperties properties = IamProperties.bind(environment);
        if (!properties.enabled()) {
            return new IamAuthenticationMechanism(false, null);
        }
        final IamProperties.Sts sts = properties.sts(IamConfiguration::awsRegion);
        final String serverId = properties.requiredServerId();
        log.info("05.106.010 the iam mechanism is on: STS {} ({}), server ID {}", sts.endpoint(), sts.region(), serverId);
        final IamRequestVerifier verifier = new IamRequestVerifier(sts.endpoint(), serverId, new StsHttpGateway(STS_TIMEOUT), Clock.systemUTC());
        return new IamAuthenticationMechanism(true, new IamAuthenticationFilter(
                verifier, iamRoleMappingRepository::findByRoleArn, externalAccounts(externalAccountService),
                threeAAuditService::record, Clock.systemUTC()));
    }

    @Bean
    @Profile("dispatcher")
    public IamAdminService iamAdminService(IamRoleMappingRepository iamRoleMappingRepository, CompanyService companyService) {
        return new IamAdminService(
                new IamAdminService.Store() {
                    @Override
                    public List<IamRoleMapping> all() {
                        return iamRoleMappingRepository.findAllOrdered();
                    }

                    @Override
                    public List<IamRoleMapping> byRoleArn(String roleArn) {
                        return iamRoleMappingRepository.findByRoleArn(roleArn);
                    }

                    @Override
                    public @Nullable IamRoleMapping byId(long id) {
                        return iamRoleMappingRepository.findById(id).orElse(null);
                    }

                    @Override
                    public IamRoleMapping create(IamRoleMapping mapping) {
                        return iamRoleMappingRepository.save(mapping);
                    }

                    @Override
                    public void delete(long id) {
                        iamRoleMappingRepository.deleteById(id);
                    }
                },
                companyUniqueId -> companyService.getCurrentByUniqueId(companyUniqueId) != null,
                Clock.systemUTC());
    }

    @Bean
    @Profile("dispatcher")
    public IamAdminRestController iamAdminRestController(IamAdminService iamAdminService) {
        return new IamAdminRestController(iamAdminService);
    }

    /** An ordinary bean initialization - the bootstrap runs once, at the Dispatcher's start. */
    @Bean(initMethod = "run")
    @Profile("dispatcher")
    public IamBootstrap iamBootstrap(Environment environment, IamRoleMappingRepository iamRoleMappingRepository, CompanyService companyService,
                                     ThreeAAuditService threeAAuditService) {
        return new IamBootstrap(
                () -> IamBootstrapProperties.bind(environment),
                new IamBootstrap.Store() {
                    @Override
                    public List<IamRoleMapping> findByRoleArn(String roleArn) {
                        return iamRoleMappingRepository.findByRoleArn(roleArn);
                    }

                    @Override
                    public IamRoleMapping create(IamRoleMapping mapping) {
                        return iamRoleMappingRepository.save(mapping);
                    }
                },
                companyUniqueId -> companyService.getCurrentByUniqueId(companyUniqueId) != null,
                threeAAuditService::record,
                Clock.systemUTC());
    }

    /** The region of the AWS region chain (AWS_REGION, the profile, the instance metadata) - {@code null} without one. */
    static @Nullable String awsRegion() {
        try {
            return new DefaultAwsRegionProviderChain().getRegion().id();
        }
        catch (SdkClientException e) {
            return null;
        }
    }

    /**
     * Two first requests of one role into one company at the same moment: the second breaks the unique key
     * (EXT_SUBJECT, COMPANY_ID), its transaction rolls back, and the account the first one created is used.
     */
    static IamAuthenticationFilter.ExternalAccounts externalAccounts(ExternalAccountService externalAccountService) {
        return (roleArn, companyUniqueId, roles) -> {
            try {
                return externalAccountService.findOrCreate(roleArn, companyUniqueId, EnumsApi.RoleManager.iam, null, roles);
            }
            catch (DataIntegrityViolationException e) {
                final Account account = externalAccountService.find(roleArn, companyUniqueId);
                if (account == null) {
                    throw e;
                }
                return account;
            }
        };
    }
}
