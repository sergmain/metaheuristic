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

package ai.metaheuristic.ai.dispatcher.sso;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.MhSharedItTest;
import ai.metaheuristic.ai.dispatcher.beans.SsoGroupMapping;
import ai.metaheuristic.ai.dispatcher.beans.SsoProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 11 - {@link SsoProviderTxService}: a provider and its group mapping are stored together, or - when a
 * mapping can't be stored - not at all.
 *
 * <p>Real Spring context, real H2 (UT harness V3), no doubles. Each test uses its own entity IDs and companies (the
 * 79_2NN_xxx range) and removes its rows.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class SsoProviderTxServiceTest extends MhSharedItTest {

    @Autowired private SsoProviderTxService ssoProviderTxService;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    public void test_providerAndItsMappingAreStoredTogether() {
        final String entityId = "https://idp.079-tx-1.example";
        try {
            final SsoProvider saved = ssoProviderTxService.createWithMappings(provider(entityId), List.of(
                    mapping("grp-a", 79_201_001L, "ROLE_DATA"),
                    mapping("grp-b", 79_201_002L, "ROLE_ADMIN")));

            assertNotNull(saved.id);
            final SsoProvider found = ssoProviderTxService.findByEntityId(entityId);
            assertNotNull(found);
            assertEquals(saved.id, found.id);
            assertEquals(List.of("grp-a", "grp-b"), jdbcTemplate.queryForList(
                    "select GROUP_VALUE from MH_SSO_GROUP_MAPPING where PROVIDER_ID=? order by GROUP_VALUE", String.class, saved.id),
                    "PHASE #11: the mappings point at the new provider");
        }
        finally {
            cleanUp(entityId);
        }
    }

    @Test
    public void test_mappingThatCantBeStoredRollsTheProviderBack() {
        final String entityId = "https://idp.079-tx-2.example";
        try {
            assertThrows(DataIntegrityViolationException.class, () -> ssoProviderTxService.createWithMappings(provider(entityId), List.of(
                    mapping("grp-a", 79_202_001L, "ROLE_DATA"),
                    mapping("grp-a", 79_202_001L, "ROLE_ADMIN"))));

            assertNull(ssoProviderTxService.findByEntityId(entityId), "PHASE #11: all of it or none");
            assertEquals(0, jdbcTemplate.queryForObject(
                    "select count(*) from MH_SSO_GROUP_MAPPING where COMPANY_ID=?", Integer.class, 79_202_001L));
        }
        finally {
            cleanUp(entityId);
        }
    }

    @Test
    public void test_onlyNewRowsAreCreated() {
        final SsoProvider withId = provider("https://idp.079-tx-3.example");
        withId.id = 1L;
        assertThrows(IllegalArgumentException.class, () -> ssoProviderTxService.createWithMappings(withId, List.of()));

        final SsoGroupMapping mappingWithId = mapping("grp", 79_203_001L, "ROLE_DATA");
        mappingWithId.id = 1L;
        assertThrows(IllegalArgumentException.class,
                () -> ssoProviderTxService.createWithMappings(provider("https://idp.079-tx-3.example"), List.of(mappingWithId)));
        assertNull(ssoProviderTxService.findByEntityId("https://idp.079-tx-3.example"));
    }

    private void cleanUp(String entityId) {
        jdbcTemplate.update("delete from MH_SSO_GROUP_MAPPING where PROVIDER_ID in (select ID from MH_SSO_PROVIDER where ENTITY_ID=?)", entityId);
        jdbcTemplate.update("delete from MH_SSO_PROVIDER where ENTITY_ID=?", entityId);
    }

    private static SsoProvider provider(String entityId) {
        final SsoProvider p = new SsoProvider();
        p.entityId = entityId;
        p.displayName = "Tx " + entityId;
        p.metadataXml = "<md:EntityDescriptor entityID=\"" + entityId + "\"/>";
        p.allowedDomains = "079-tx.example";
        p.enabled = true;
        p.createdOn = 1_765_000_000_000L;
        p.updatedOn = 1_765_000_000_000L;
        return p;
    }

    private static SsoGroupMapping mapping(String groupValue, long companyUniqueId, String roles) {
        final SsoGroupMapping m = new SsoGroupMapping();
        m.groupValue = groupValue;
        m.companyId = companyUniqueId;
        m.roles = roles;
        m.createdOn = 1_765_000_000_000L;
        return m;
    }
}
