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

import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.ai.dispatcher.beans.SsoGroupMapping;
import ai.metaheuristic.ai.dispatcher.beans.SsoProvider;
import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.LongFunction;

/**
 * The rows of one Dispatcher for Spring-less tests of the {@code sso} module - MH_SSO_PROVIDER, MH_SSO_GROUP_MAPPING,
 * MH_ACCOUNT as maps - read and written through the same functions the Dispatcher passes in from its repositories, and
 * the audit events it got. Real implementations over in-memory data, no doubles of a framework.
 */
final class TestDispatcherData {

    /** A clock the test moves. */
    static final class MovableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-12-15T12:00:00Z");

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }

        void advance(Duration duration) {
            now = now.plus(duration);
        }
    }

    final Map<Long, SsoProvider> providers = new ConcurrentHashMap<>();
    final Map<Long, SsoGroupMapping> mappings = new ConcurrentHashMap<>();
    final Map<Long, Account> accounts = new ConcurrentHashMap<>();
    final List<MhAuditEvent> audit = new CopyOnWriteArrayList<>();
    private final AtomicLong ids = new AtomicLong(1000);

    final LongFunction<@Nullable SsoProvider> enabledProviderById = id -> {
        final SsoProvider p = providers.get(id);
        return p != null && p.enabled ? p : null;
    };
    final LongFunction<@Nullable SsoGroupMapping> mappingById = mappings::get;
    final LongFunction<@Nullable Account> accountById = accounts::get;
    final BiFunction<Long, Collection<String>, List<SsoGroupMapping>> mappingsOfGroups = (providerId, groups) -> mappings.values().stream()
            .filter(m -> providerId.equals(m.providerId) && groups.contains(m.groupValue))
            .sorted(Comparator.comparing(m -> m.id))
            .toList();
    final SsoSessions.ExternalAccounts externalAccounts = this::findOrCreate;

    SsoProvider provider(long id, TestIdp idp, String allowedDomains) {
        final SsoProvider p = new SsoProvider();
        p.id = id;
        p.version = 0;
        p.entityId = idp.entityId;
        p.displayName = "Provider " + id;
        p.metadataXml = idp.metadataXml();
        p.allowedDomains = allowedDomains;
        p.enabled = true;
        p.createdOn = 1L;
        p.updatedOn = 1L;
        providers.put(id, p);
        return p;
    }

    SsoGroupMapping mapping(long providerId, String groupValue, long companyUniqueId, String roles) {
        final SsoGroupMapping m = new SsoGroupMapping();
        m.id = ids.incrementAndGet();
        m.version = 0;
        m.providerId = providerId;
        m.groupValue = groupValue;
        m.companyId = companyUniqueId;
        m.roles = roles;
        m.createdOn = 1L;
        mappings.put(m.id, m);
        return m;
    }

    SsoSessions sessions(BearerTokenService tokens) {
        return new SsoSessions(mappingsOfGroups, mappingById, enabledProviderById, externalAccounts,
                company -> "Company " + company, tokens, audit::add);
    }

    SsoBearerTokenFilter bearerFilter(BearerTokenService tokens) {
        return new SsoBearerTokenFilter(tokens, accountById, mappingById, enabledProviderById, audit::add);
    }

    List<MhAuditEvent> audit(MhAuditEventType type) {
        return audit.stream().filter(e -> e.type() == type).toList();
    }

    /** As ExternalAccountService: one account per (subject, company), MANAGED_BY sso, no password. */
    private synchronized Account findOrCreate(String subject, long companyUniqueId, long providerId, String roles) {
        return accounts.values().stream()
                .filter(a -> subject.equals(a.extSubject) && a.companyId == companyUniqueId)
                .findFirst()
                .orElseGet(() -> {
                    final Account a = new Account();
                    a.id = ids.incrementAndGet();
                    a.version = 0;
                    a.username = "sso-" + companyUniqueId + "-" + a.id;
                    a.companyId = companyUniqueId;
                    a.roles = roles;
                    a.managedBy = SsoAuthenticationMechanism.CODE;
                    a.extSubject = subject;
                    a.extProviderId = providerId;
                    a.accountNonExpired = true;
                    a.accountNonLocked = true;
                    a.credentialsNonExpired = true;
                    a.enabled = true;
                    a.createdOn = 1L;
                    accounts.put(a.id, a);
                    return a;
                });
    }
}
