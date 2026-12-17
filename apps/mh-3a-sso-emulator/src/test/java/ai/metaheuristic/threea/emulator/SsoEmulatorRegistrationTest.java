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
import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistration;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistrations;

import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongPredicate;
import java.util.stream.Collectors;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, 2026-12-17 - {@link SsoEmulatorRegistration}: the emulator's provider row is created enabled with q's and
 * qqq's group mappings; at the next start it gets that start's certificate, stays disabled when the management admin
 * disabled it, and gets back a deleted mapping without doubling the others; a company MH doesn't have leaves its
 * mapping out. And {@link EmulatedIdp}'s metadata is metadata MH can use - with its relative sign-in location.
 *
 * <p>Spring-less; MH_SSO_PROVIDER and MH_SSO_GROUP_MAPPING as maps behind the registration's own {@code Store}.
 *
 * @author Sergio Lissner
 * Date: 12/17/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class SsoEmulatorRegistrationTest {

    private static final class Rows implements SsoEmulatorRegistration.Store {
        final Map<Long, SsoProvider> providers = new ConcurrentHashMap<>();
        final Map<Long, SsoGroupMapping> mappings = new ConcurrentHashMap<>();
        final List<MhAuditEvent> audit = new CopyOnWriteArrayList<>();
        final AtomicInteger invalidated = new AtomicInteger();
        private final AtomicLong ids = new AtomicLong();

        @Override
        public @Nullable SsoProvider findByEntityId(String entityId) {
            return providers.values().stream().filter(p -> p.entityId.equals(entityId)).findFirst().orElse(null);
        }

        @Override
        public SsoProvider create(SsoProvider provider, List<SsoGroupMapping> newMappings) {
            provider.id = ids.incrementAndGet();
            providers.put(provider.id, provider);
            newMappings.forEach(m -> {
                m.providerId = provider.id;
                createMapping(m);
            });
            return provider;
        }

        @Override
        public SsoProvider save(SsoProvider provider) {
            providers.put(provider.id, provider);
            return provider;
        }

        @Override
        public List<SsoGroupMapping> mappings(long providerId) {
            return mappings.values().stream().filter(m -> m.providerId == providerId).toList();
        }

        @Override
        public SsoGroupMapping createMapping(SsoGroupMapping mapping) {
            mapping.id = ids.incrementAndGet();
            mappings.put(mapping.id, mapping);
            return mapping;
        }

        /** One Dispatcher start: a new emulator key. */
        SsoProvider start(EmulatedIdp idp, LongPredicate companyExists) {
            return new SsoEmulatorRegistration(idp, this, companyExists, invalidated::incrementAndGet, audit::add, Clock.systemUTC()).register();
        }

        Set<String> mappingSet() {
            return mappings.values().stream().map(m -> m.groupValue + "|" + m.companyId + "|" + m.roles).collect(Collectors.toSet());
        }
    }

    private static final LongPredicate COMPANIES_1_AND_2 = id -> id == 1L || id == 2L;

    @Test
    public void test_theFirstStartCreatesTheProviderWithQsAndQqqsGroups() {
        final Rows rows = new Rows();
        final EmulatedIdp idp = new EmulatedIdp(Clock.systemUTC());

        final SsoProvider p = rows.start(idp, COMPANIES_1_AND_2);

        assertTrue(p.enabled);
        assertEquals(EmulatedIdp.ENTITY_ID, p.entityId);
        assertEquals(SsoEmulatorRegistration.DISPLAY_NAME, p.displayName);
        assertEquals(EmulatedUsers.DOMAIN, p.allowedDomains);
        assertEquals(idp.metadataXml(), p.metadataXml);
        assertEquals(Set.of(EmulatedUsers.MAIN_ADMINS_GROUP + "|1|ROLE_MAIN_ADMIN", EmulatedUsers.COMPANY_2_ADMINS_GROUP + "|2|ROLE_ADMIN"),
                rows.mappingSet(), "PHASE 079-EMU: q and qqq get the roles of the local implementation");
        assertEquals(MhAuditEventType.SSO_BOOTSTRAPPED, rows.audit.getFirst().type());
        assertEquals(SsoEmulatorMechanism.CODE, rows.audit.getFirst().mechanism());
        assertEquals(1, rows.invalidated.get());
    }

    @Test
    public void test_theNextStartStoresItsCertificateAndKeepsTheRest() {
        final Rows rows = new Rows();
        final SsoProvider first = rows.start(new EmulatedIdp(Clock.systemUTC()), COMPANIES_1_AND_2);
        first.enabled = false;
        final Long deleted = rows.mappings.values().stream()
                .filter(m -> m.groupValue.equals(EmulatedUsers.COMPANY_2_ADMINS_GROUP)).findFirst().orElseThrow().id;
        rows.mappings.remove(deleted);

        final EmulatedIdp second = new EmulatedIdp(Clock.systemUTC());
        final SsoProvider p = rows.start(second, COMPANIES_1_AND_2);

        assertEquals(1, rows.providers.size());
        assertEquals(first.id, p.id);
        assertEquals(second.metadataXml(), p.metadataXml, "PHASE 079-EMU: a new key at every start - the row follows it");
        assertFalse(p.enabled, "PHASE 079-EMU: disabled by the management admin - stays disabled");
        assertEquals(2, rows.mappings.size(), "PHASE 079-EMU: the deleted mapping is back, the other isn't doubled");
        assertEquals(1, rows.audit.size(), "PHASE 079-EMU: created once");
        assertEquals(2, rows.invalidated.get());
    }

    @Test
    public void test_aCompanyMhDoesntHaveLeavesItsMappingOut() {
        final Rows rows = new Rows();

        rows.start(new EmulatedIdp(Clock.systemUTC()), id -> id == 1L);

        assertEquals(Set.of(EmulatedUsers.MAIN_ADMINS_GROUP + "|1|ROLE_MAIN_ADMIN"), rows.mappingSet());
    }

    @Test
    public void test_theMetadataIsUsableAndItsSignInLocationRelative() throws Exception {
        final RelyingPartyRegistration registration = RelyingPartyRegistrations
                .fromMetadata(new ByteArrayInputStream(new EmulatedIdp(Clock.systemUTC()).metadataXml().getBytes(UTF_8)))
                .registrationId("emulator").build();

        assertEquals(EmulatedIdp.ENTITY_ID, registration.getAssertingPartyMetadata().getEntityId());
        assertEquals(EmulatedIdp.SSO_PATH, registration.getAssertingPartyMetadata().getSingleSignOnServiceLocation(),
                "PHASE 079-EMU: on whatever address MH was reached at");
        assertFalse(registration.getAssertingPartyMetadata().getWantAuthnRequestsSigned());
        assertEquals(1, registration.getAssertingPartyMetadata().getVerificationX509Credentials().size());
    }

    @Test
    public void test_onlyAnAuthnRequestIsRead() {
        for (String value : java.util.Arrays.asList(null, " ", "%%%", "bm90LWRlZmxhdGVk")) {
            assertThrows(IllegalArgumentException.class, () -> EmulatedIdp.readRedirectRequest(value), String.valueOf(value));
        }
    }
}
