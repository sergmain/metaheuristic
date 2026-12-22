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

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.MhSharedItTest;
import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.ai.dispatcher.beans.IamRoleMapping;
import ai.metaheuristic.ai.dispatcher.beans.SsoGroupMapping;
import ai.metaheuristic.ai.dispatcher.beans.SsoProvider;
import ai.metaheuristic.ai.dispatcher.repositories.AccountRepository;
import ai.metaheuristic.ai.dispatcher.repositories.IamRoleMappingRepository;
import ai.metaheuristic.ai.dispatcher.repositories.SsoGroupMappingRepository;
import ai.metaheuristic.ai.dispatcher.repositories.SsoProviderRepository;
import ai.metaheuristic.api.EnumsApi;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 8 - the schema of external accounts and SSO: MH_ACCOUNT.PASSWORD nullable, EXT_SUBJECT and
 * EXT_PROVIDER_ID, one external account per (EXT_SUBJECT, COMPANY_ID) while local accounts (no subject) never collide;
 * MH_SSO_PROVIDER with its unique entity ID and the IS_ENABLED default; MH_SSO_GROUP_MAPPING with its unique
 * (provider, group value, company) and the lookup by group values; RoleManager's {@code sso} and {@code iam}.
 *
 * <p>Real Spring context and real H2 of UT harness V3, the 00010 init script as Liquibase runs it. No doubles, per
 * RULE-NO-MOCKITO.md. Every test works on its own usernames, subjects, entity IDs and companies (the 79_0NN_xxx range,
 * which no seed uses) and removes its rows, since the context and the database are shared.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ThreeASchemaTest extends MhSharedItTest {

    @Autowired private AccountRepository accountRepository;
    @Autowired private SsoProviderRepository ssoProviderRepository;
    @Autowired private SsoGroupMappingRepository ssoGroupMappingRepository;
    @Autowired private IamRoleMappingRepository iamRoleMappingRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    // ---------------------------------------------------------------------------------------------------------
    // RoleManager
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void test_ssoAndIamRoleManagersAreMintedByAMechanism() {
        assertEquals(EnumsApi.RoleManager.sso, EnumsApi.RoleManager.valueOf("sso"));
        assertEquals(EnumsApi.RoleManager.iam, EnumsApi.RoleManager.valueOf("iam"));

        assertFalse(EnumsApi.RoleManager.sso.user, "PHASE #8: no person grants the role set of an SSO account");
        assertTrue(EnumsApi.RoleManager.sso.server, "PHASE #8: a mechanism mints it");
        assertFalse(EnumsApi.RoleManager.iam.user, "PHASE #8: no person grants the role set of an IAM account");
        assertTrue(EnumsApi.RoleManager.iam.server, "PHASE #8: a mechanism mints it");
    }

    // ---------------------------------------------------------------------------------------------------------
    // MH_ACCOUNT
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void test_externalAccountHasNoPasswordAndKeepsItsSubject() {
        final List<Long> ids = new ArrayList<>();
        try {
            final Account saved = accountRepository.save(
                    account("079-schema-ext-1", null, 79_001_001L, "alice@079-schema-1.example", 79_001_901L, EnumsApi.RoleManager.sso));
            ids.add(saved.id);

            final Account read = accountRepository.findById(saved.id).orElseThrow();
            assertNull(read.password, "PHASE #8: an external account has no local password");
            assertEquals("alice@079-schema-1.example", read.extSubject);
            assertEquals(79_001_901L, read.extProviderId);
            assertEquals(EnumsApi.RoleManager.sso.name(), read.managedBy);

            final Map<String, Object> row = jdbcTemplate.queryForMap(
                    "select PASSWORD, EXT_SUBJECT, EXT_PROVIDER_ID from MH_ACCOUNT where ID=?", saved.id);
            assertNull(row.get("PASSWORD"), "PHASE #8: the row stores NULL, not an empty or placeholder hash");
            assertEquals("alice@079-schema-1.example", row.get("EXT_SUBJECT"));
            assertEquals(79_001_901L, ((Number) row.get("EXT_PROVIDER_ID")).longValue());
        }
        finally {
            ids.forEach(accountRepository::deleteById);
        }
    }

    @Test
    public void test_localAccountKeepsItsPasswordAndHasNoSubject() {
        final List<Long> ids = new ArrayList<>();
        try {
            final Account saved = accountRepository.save(
                    account("079-schema-local-1", "$2a$10$hash-of-079-schema-local-1", 79_002_001L, null, null, null));
            ids.add(saved.id);

            final Map<String, Object> row = jdbcTemplate.queryForMap(
                    "select PASSWORD, EXT_SUBJECT, EXT_PROVIDER_ID from MH_ACCOUNT where ID=?", saved.id);
            assertEquals("$2a$10$hash-of-079-schema-local-1", row.get("PASSWORD"));
            assertNull(row.get("EXT_SUBJECT"));
            assertNull(row.get("EXT_PROVIDER_ID"));
        }
        finally {
            ids.forEach(accountRepository::deleteById);
        }
    }

    @Test
    public void test_oneExternalAccountPerSubjectAndCompany() {
        final List<Long> ids = new ArrayList<>();
        try {
            ids.add(accountRepository.save(
                    account("079-schema-ext-3a", null, 79_003_001L, "bob@079-schema-3.example", null, EnumsApi.RoleManager.sso)).id);

            assertThrows(DataIntegrityViolationException.class, () -> accountRepository.save(
                    account("079-schema-ext-3b", null, 79_003_001L, "bob@079-schema-3.example", null, EnumsApi.RoleManager.sso)),
                    "PHASE #8: the same subject can't have two accounts in one company");

            ids.add(accountRepository.save(
                    account("079-schema-ext-3c", null, 79_003_002L, "bob@079-schema-3.example", null, EnumsApi.RoleManager.sso)).id);

            final Integer count = jdbcTemplate.queryForObject(
                    "select count(*) from MH_ACCOUNT where EXT_SUBJECT=?", Integer.class, "bob@079-schema-3.example");
            assertEquals(2, count, "PHASE #8: one account in each of the two companies");
        }
        finally {
            ids.forEach(accountRepository::deleteById);
        }
    }

    @Test
    public void test_localAccountsWithoutSubjectNeverCollide() {
        final List<Long> ids = new ArrayList<>();
        try {
            ids.add(accountRepository.save(
                    account("079-schema-local-4a", "$2a$10$hash-4a", 79_004_001L, null, null, null)).id);
            ids.add(accountRepository.save(
                    account("079-schema-local-4b", "$2a$10$hash-4b", 79_004_001L, null, null, null)).id);

            final Integer count = jdbcTemplate.queryForObject(
                    "select count(*) from MH_ACCOUNT where COMPANY_ID=? and EXT_SUBJECT is null", Integer.class, 79_004_001L);
            assertEquals(2, count, "PHASE #8: NULL subjects in one company don't hit the unique index");
        }
        finally {
            ids.forEach(accountRepository::deleteById);
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // MH_SSO_PROVIDER
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void test_ssoProviderRoundTripAndEnabledLookup() {
        final List<Long> ids = new ArrayList<>();
        try {
            final SsoProvider enabled = ssoProviderRepository.save(
                    provider("https://idp.079-schema-5.example/enabled", "Enabled 5", true));
            ids.add(enabled.id);
            final SsoProvider disabled = ssoProviderRepository.save(
                    provider("https://idp.079-schema-5.example/disabled", "Disabled 5", false));
            ids.add(disabled.id);

            final SsoProvider read = ssoProviderRepository.findByEntityId("https://idp.079-schema-5.example/enabled");
            assertNotNull(read);
            assertEquals(enabled.id, read.id);
            assertEquals("Enabled 5", read.displayName);
            assertEquals("<md:EntityDescriptor entityID=\"https://idp.079-schema-5.example/enabled\"/>", read.metadataXml);
            assertEquals("079-schema-5.example,sub.079-schema-5.example", read.allowedDomains);
            assertTrue(read.enabled);
            assertEquals(1_765_000_000_000L, read.createdOn);
            assertEquals(1_765_000_000_001L, read.updatedOn);

            final Set<Long> enabledIds = ssoProviderRepository.findAllEnabled().stream().map(p -> p.id).collect(Collectors.toSet());
            assertTrue(enabledIds.contains(enabled.id), "PHASE #8: an enabled provider is offered");
            assertFalse(enabledIds.contains(disabled.id), "PHASE #8: a disabled provider is not offered");

            final Set<Long> allIds = ssoProviderRepository.findAllOrdered().stream().map(p -> p.id).collect(Collectors.toSet());
            assertTrue(allIds.containsAll(Set.of(enabled.id, disabled.id)), "PHASE #8: a disabled provider stays listed for management");

            assertNull(ssoProviderRepository.findByEntityId("https://idp.079-schema-5.example/absent"));
        }
        finally {
            ids.forEach(ssoProviderRepository::deleteById);
        }
    }

    @Test
    public void test_ssoProviderEntityIdIsUnique() {
        final List<Long> ids = new ArrayList<>();
        try {
            ids.add(ssoProviderRepository.save(provider("https://idp.079-schema-6.example", "First 6", true)).id);

            assertThrows(DataIntegrityViolationException.class,
                    () -> ssoProviderRepository.save(provider("https://idp.079-schema-6.example", "Second 6", true)),
                    "PHASE #8: one provider per entity ID");
        }
        finally {
            ids.forEach(ssoProviderRepository::deleteById);
        }
    }

    @Test
    public void test_ssoProviderIsEnabledByDefault() {
        try {
            jdbcTemplate.update(
                    "insert into MH_SSO_PROVIDER (VERSION, ENTITY_ID, DISPLAY_NAME, METADATA_XML, ALLOWED_DOMAINS, CREATED_ON, UPDATED_ON) " +
                    "values (0, ?, ?, ?, ?, ?, ?)",
                    "https://idp.079-schema-7.example", "Default 7", "<md:EntityDescriptor/>", "079-schema-7.example", 1L, 1L);

            final SsoProvider read = ssoProviderRepository.findByEntityId("https://idp.079-schema-7.example");
            assertNotNull(read);
            assertTrue(read.enabled, "PHASE #8: IS_ENABLED defaults to true");
        }
        finally {
            jdbcTemplate.update("delete from MH_SSO_PROVIDER where ENTITY_ID=?", "https://idp.079-schema-7.example");
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // MH_SSO_GROUP_MAPPING
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void test_groupMappingLookupByGroupValues() {
        final List<Long> providerIds = new ArrayList<>();
        final List<Long> mappingIds = new ArrayList<>();
        try {
            final SsoProvider p = ssoProviderRepository.save(provider("https://idp.079-schema-8.example", "Provider 8", true));
            providerIds.add(p.id);
            final SsoProvider other = ssoProviderRepository.save(provider("https://idp.079-schema-8.example/other", "Other 8", true));
            providerIds.add(other.id);

            final SsoGroupMapping m1 = ssoGroupMappingRepository.save(mapping(p.id, "grp-8-data", 79_008_001L, "ROLE_DATA"));
            mappingIds.add(m1.id);
            final SsoGroupMapping m2 = ssoGroupMappingRepository.save(mapping(p.id, "grp-8-data", 79_008_002L, "ROLE_DATA,ROLE_MANAGER"));
            mappingIds.add(m2.id);
            final SsoGroupMapping m3 = ssoGroupMappingRepository.save(mapping(p.id, "grp-8-admin", 79_008_001L, "ROLE_ADMIN"));
            mappingIds.add(m3.id);
            final SsoGroupMapping m4 = ssoGroupMappingRepository.save(mapping(other.id, "grp-8-data", 79_008_001L, "ROLE_DATA"));
            mappingIds.add(m4.id);

            final List<SsoGroupMapping> found = ssoGroupMappingRepository.findByProviderIdAndGroupValues(p.id, List.of("grp-8-data", "grp-8-unknown"));
            assertEquals(List.of(m1.id, m2.id), found.stream().map(m -> m.id).toList(),
                    "PHASE #8: only the provider's own mappings of the sent groups, in id order");
            assertEquals("ROLE_DATA,ROLE_MANAGER", found.get(1).roles);
            assertEquals(79_008_002L, found.get(1).companyId);

            assertEquals(List.of(m1.id, m2.id, m3.id), ssoGroupMappingRepository.findByProviderId(p.id).stream().map(m -> m.id).toList());
            assertEquals(List.of(), ssoGroupMappingRepository.findByProviderIdAndGroupValues(p.id, List.of("grp-8-unknown")));
        }
        finally {
            mappingIds.forEach(ssoGroupMappingRepository::deleteById);
            providerIds.forEach(ssoProviderRepository::deleteById);
        }
    }

    @Test
    public void test_groupMappingIsUniquePerProviderGroupAndCompany() {
        final List<Long> providerIds = new ArrayList<>();
        final List<Long> mappingIds = new ArrayList<>();
        try {
            final SsoProvider p = ssoProviderRepository.save(provider("https://idp.079-schema-9.example", "Provider 9", true));
            providerIds.add(p.id);
            mappingIds.add(ssoGroupMappingRepository.save(mapping(p.id, "grp-9", 79_009_001L, "ROLE_DATA")).id);

            assertThrows(DataIntegrityViolationException.class,
                    () -> ssoGroupMappingRepository.save(mapping(p.id, "grp-9", 79_009_001L, "ROLE_ADMIN")),
                    "PHASE #8: one mapping per (provider, group value, company)");
        }
        finally {
            mappingIds.forEach(ssoGroupMappingRepository::deleteById);
            providerIds.forEach(ssoProviderRepository::deleteById);
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // MH_IAM_ROLE_MAPPING (Phase 20)
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void test_iamRoleMappingRoundTripAndLookupByRoleArn() {
        final List<Long> ids = new ArrayList<>();
        try {
            final String processors = "arn:aws:iam::079000000020:role/mh-processor-20";
            final IamRoleMapping m1 = iamRoleMappingRepository.save(iamMapping(processors, 79_020_001L, "ROLE_SERVER_REST_ACCESS, ROLE_ASSET_REST_ACCESS"));
            ids.add(m1.id);
            final IamRoleMapping m2 = iamRoleMappingRepository.save(iamMapping(processors, 79_020_002L, "ROLE_DATA"));
            ids.add(m2.id);
            ids.add(iamRoleMappingRepository.save(iamMapping("arn:aws:iam::079000000020:role/mh-admin-20", 79_020_001L, "ROLE_MAIN_ADMIN")).id);

            final List<IamRoleMapping> found = iamRoleMappingRepository.findByRoleArn(processors);
            assertEquals(List.of(m1.id, m2.id), found.stream().map(m -> m.id).toList(), "PHASE #20: every company of the role, in id order");
            assertEquals("ROLE_SERVER_REST_ACCESS, ROLE_ASSET_REST_ACCESS", found.getFirst().roles);
            assertEquals(79_020_001L, found.getFirst().companyId);
            assertTrue(iamRoleMappingRepository.findByRoleArn("arn:aws:iam::079000000020:role/unknown").isEmpty());
        }
        finally {
            ids.forEach(iamRoleMappingRepository::deleteById);
        }
    }

    @Test
    public void test_iamRoleMappingIsUniquePerRoleAndCompany() {
        final List<Long> ids = new ArrayList<>();
        try {
            ids.add(iamRoleMappingRepository.save(iamMapping("arn:aws:iam::079000000021:role/r-21", 79_021_001L, "ROLE_DATA")).id);

            assertThrows(DataIntegrityViolationException.class,
                    () -> iamRoleMappingRepository.save(iamMapping("arn:aws:iam::079000000021:role/r-21", 79_021_001L, "ROLE_ADMIN")),
                    "PHASE #20: one mapping per (role ARN, company)");
        }
        finally {
            ids.forEach(iamRoleMappingRepository::deleteById);
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------------------------------------------

    private static IamRoleMapping iamMapping(String roleArn, long companyUniqueId, String roles) {
        final IamRoleMapping m = new IamRoleMapping();
        m.roleArn = roleArn;
        m.companyId = companyUniqueId;
        m.roles = roles;
        m.createdOn = 1_765_000_000_000L;
        return m;
    }

    private static Account account(String username, @Nullable String password, long companyUniqueId,
                                   @Nullable String extSubject, @Nullable Long extProviderId, EnumsApi.@Nullable RoleManager managedBy) {
        final Account a = new Account();
        a.username = username;
        a.password = password;
        a.companyId = companyUniqueId;
        a.extSubject = extSubject;
        a.extProviderId = extProviderId;
        a.managedBy = managedBy == null ? null : managedBy.name();
        a.roles = "ROLE_DATA";
        a.accountNonExpired = true;
        a.accountNonLocked = true;
        a.credentialsNonExpired = true;
        a.enabled = true;
        a.createdOn = 1_765_000_000_000L;
        return a;
    }

    private static SsoProvider provider(String entityId, String displayName, boolean enabled) {
        final SsoProvider p = new SsoProvider();
        p.entityId = entityId;
        p.displayName = displayName;
        p.metadataXml = "<md:EntityDescriptor entityID=\"" + entityId + "\"/>";
        p.allowedDomains = entityId.contains("079-schema-5") ? "079-schema-5.example,sub.079-schema-5.example" : "example.org";
        p.enabled = enabled;
        p.createdOn = 1_765_000_000_000L;
        p.updatedOn = 1_765_000_000_001L;
        return p;
    }

    private static SsoGroupMapping mapping(long providerId, String groupValue, long companyUniqueId, String roles) {
        final SsoGroupMapping m = new SsoGroupMapping();
        m.providerId = providerId;
        m.groupValue = groupValue;
        m.companyId = companyUniqueId;
        m.roles = roles;
        m.createdOn = 1_765_000_000_000L;
        return m;
    }
}
