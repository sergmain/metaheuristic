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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistration;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 9 - {@link DbRelyingPartyRegistrationRepository}: registration ids, the per-row cache and its
 * replacement on a changed row, rows that have no registration.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class DbRelyingPartyRegistrationRepositoryTest {

    private static final TestIdp IDP = new TestIdp("https://idp-repo.079.test");

    private static final class Rows {
        final Map<Long, SsoProvider> rows = new ConcurrentHashMap<>();
        final AtomicInteger reads = new AtomicInteger();
        final DbRelyingPartyRegistrationRepository repository = new DbRelyingPartyRegistrationRepository(id -> {
            reads.incrementAndGet();
            final SsoProvider p = rows.get(id);
            return p != null && p.enabled ? p : null;
        });

        Rows put(SsoProvider p) {
            rows.put(p.id, p);
            return this;
        }
    }

    @Test
    public void test_parseIdAcceptsOnlyACanonicalRowId() {
        assertEquals(7L, DbRelyingPartyRegistrationRepository.parseId("7"));
        assertEquals(123456789012345678L, DbRelyingPartyRegistrationRepository.parseId("123456789012345678"));
        assertNull(DbRelyingPartyRegistrationRepository.parseId(null));
        assertNull(DbRelyingPartyRegistrationRepository.parseId(""));
        assertNull(DbRelyingPartyRegistrationRepository.parseId("007"), "a leading zero is another string than the id");
        assertNull(DbRelyingPartyRegistrationRepository.parseId("-7"));
        assertNull(DbRelyingPartyRegistrationRepository.parseId("+7"));
        assertNull(DbRelyingPartyRegistrationRepository.parseId("7a"));
        assertNull(DbRelyingPartyRegistrationRepository.parseId("1234567890123456789"), "longer than 18 digits");
        assertNull(DbRelyingPartyRegistrationRepository.parseId("https://idp-repo.079.test"), "an entity ID is no registration id");
    }

    @Test
    public void test_registrationOfAnEnabledRow() {
        final Rows r = new Rows().put(row(41, IDP.metadataXml(), IDP.entityId, true, 0));

        final RelyingPartyRegistration registration = r.repository.findByRegistrationId("41");

        assertNotNull(registration);
        assertEquals("41", registration.getRegistrationId());
        assertEquals(IDP.entityId, registration.getAssertingPartyMetadata().getEntityId());
        assertEquals(IDP.ssoServiceLocation(), registration.getAssertingPartyMetadata().getSingleSignOnServiceLocation());
        assertEquals("{baseUrl}/saml2/service-provider-metadata/{registrationId}", registration.getEntityId());
        assertEquals("{baseUrl}/login/saml2/sso/{registrationId}", registration.getAssertionConsumerServiceLocation());
    }

    @Test
    public void test_unchangedRowIsParsedOnceAndReadEveryTime() {
        final Rows r = new Rows().put(row(42, IDP.metadataXml(), IDP.entityId, true, 0));

        final RelyingPartyRegistration first = r.repository.findByRegistrationId("42");
        final RelyingPartyRegistration second = r.repository.findByRegistrationId("42");

        assertNotNull(first);
        assertSame(first, second, "the parsed registration is cached");
        assertEquals(2, r.reads.get(), "the row is read on every call");
    }

    @Test
    public void test_changedRowIsParsedAgain() {
        final Rows r = new Rows().put(row(43, IDP.metadataXml(), IDP.entityId, true, 0));
        final RelyingPartyRegistration first = r.repository.findByRegistrationId("43");

        r.put(row(43, IDP.metadataXml(), IDP.entityId, true, 1));
        final RelyingPartyRegistration afterVersion = r.repository.findByRegistrationId("43");

        final SsoProvider touched = row(43, IDP.metadataXml(), IDP.entityId, true, 1);
        touched.updatedOn += 1000;
        r.put(touched);
        final RelyingPartyRegistration afterUpdatedOn = r.repository.findByRegistrationId("43");

        assertNotNull(afterVersion);
        assertNotSame(first, afterVersion, "a new VERSION rebuilds the registration");
        assertNotSame(afterVersion, afterUpdatedOn, "a new UPDATED_ON rebuilds the registration");
    }

    @Test
    public void test_invalidateDropsTheParsedRegistrations() {
        final Rows r = new Rows().put(row(44, IDP.metadataXml(), IDP.entityId, true, 0));
        final RelyingPartyRegistration first = r.repository.findByRegistrationId("44");

        r.repository.invalidate();

        assertNotSame(first, r.repository.findByRegistrationId("44"));
    }

    @Test
    public void test_disabledOrMissingRowHasNoRegistration() {
        final Rows r = new Rows().put(row(45, IDP.metadataXml(), IDP.entityId, false, 0));

        assertNull(r.repository.findByRegistrationId("45"));
        assertNull(r.repository.findByRegistrationId("46"));
        assertNull(r.repository.findByRegistrationId(IDP.entityId), "the default lookup by entity ID finds nothing either");
        assertNull(r.repository.findUniqueByAssertingPartyEntityId(IDP.entityId));
    }

    @Test
    public void test_rowDisabledAfterUseLosesItsRegistration() {
        final Rows r = new Rows().put(row(47, IDP.metadataXml(), IDP.entityId, true, 0));
        assertNotNull(r.repository.findByRegistrationId("47"));

        r.rows.get(47L).enabled = false;

        assertNull(r.repository.findByRegistrationId("47"));
    }

    @Test
    public void test_rowWithUnusableMetadataHasNoRegistration() {
        final Rows r = new Rows()
                .put(row(48, "<not-metadata/>", IDP.entityId, true, 0))
                .put(row(49, "", IDP.entityId, true, 0))
                .put(row(50, IDP.metadataXml(), "https://another-entity.079.test", true, 0));

        assertNull(r.repository.findByRegistrationId("48"), "not SAML metadata");
        assertNull(r.repository.findByRegistrationId("49"), "empty metadata");
        assertNull(r.repository.findByRegistrationId("50"), "metadata of another entity than the row's");
    }

    private static SsoProvider row(long id, String metadataXml, String entityId, boolean enabled, int version) {
        final SsoProvider p = new SsoProvider();
        p.id = id;
        p.version = version;
        p.entityId = entityId;
        p.displayName = "Provider " + id;
        p.metadataXml = metadataXml;
        p.allowedDomains = "079.test";
        p.enabled = enabled;
        p.createdOn = 1_765_000_000_000L;
        p.updatedOn = 1_765_000_000_000L + version;
        return p;
    }
}
