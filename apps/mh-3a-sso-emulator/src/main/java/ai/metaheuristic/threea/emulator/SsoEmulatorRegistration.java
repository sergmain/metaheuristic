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
import ai.metaheuristic.ai.sec.SecConsts;
import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongPredicate;

/**
 * plan 079, 2026-12-17 - the SSO emulator in MH_SSO_PROVIDER, at every Dispatcher start. Unlike a bootstrapped provider
 * (the database authoritative), the emulator's row follows the emulator: its key is new at every start, so the row
 * (matched by {@link EmulatedIdp#ENTITY_ID}) gets this start's metadata. It is created enabled when missing; a row
 * disabled by the management admin stays disabled. Its two group mappings are added when missing - a mapping the
 * management admin deleted comes back at the next start, as a bootstrapped one does while the values name it:
 * <ul>
 *     <li>{@value EmulatedUsers#MAIN_ADMINS_GROUP} -> company 1, {@code ROLE_MAIN_ADMIN} (q)</li>
 *     <li>{@value EmulatedUsers#COMPANY_2_ADMINS_GROUP} -> company 2, {@code ROLE_ADMIN} (qqq)</li>
 * </ul>
 * A company MH doesn't have is an error line; that mapping is not stored, the rest is.
 *
 * <p>Error code prefix: {@code 01.801.} (unique to this class).
 */
@Slf4j
public final class SsoEmulatorRegistration {

    public static final String DISPLAY_NAME = "SSO emulator (evaluation only)";

    /** MH_SSO_PROVIDER and MH_SSO_GROUP_MAPPING as the registration needs them. */
    public interface Store {
        @Nullable SsoProvider findByEntityId(String entityId);

        /** The provider and its mappings in one transaction. */
        SsoProvider create(SsoProvider provider, List<SsoGroupMapping> mappings);

        SsoProvider save(SsoProvider provider);

        List<SsoGroupMapping> mappings(long providerId);

        SsoGroupMapping createMapping(SsoGroupMapping mapping);
    }

    record GroupRoles(String group, long companyUniqueId, String roles) {}

    static final List<GroupRoles> GROUPS = List.of(
            new GroupRoles(EmulatedUsers.MAIN_ADMINS_GROUP, 1L, SecConsts.ROLE_MAIN_ADMIN),
            new GroupRoles(EmulatedUsers.COMPANY_2_ADMINS_GROUP, 2L, SecConsts.ROLE_ADMIN));

    private final EmulatedIdp idp;
    private final Store store;
    private final LongPredicate companyExists;
    private final Runnable invalidateRegistrations;
    private final Consumer<MhAuditEvent> audit;
    private final Clock clock;

    public SsoEmulatorRegistration(EmulatedIdp idp, Store store, LongPredicate companyExists, Runnable invalidateRegistrations,
                                   Consumer<MhAuditEvent> audit, Clock clock) {
        this.idp = idp;
        this.store = store;
        this.companyExists = companyExists;
        this.invalidateRegistrations = invalidateRegistrations;
        this.audit = audit;
        this.clock = clock;
    }

    /** The bean's initialization - once, at the Dispatcher's start. */
    public void run() {
        register();
    }

    /** The emulator's provider row as it stands after this start. */
    public SsoProvider register() {
        final long now = clock.millis();
        final SsoProvider existing = store.findByEntityId(EmulatedIdp.ENTITY_ID);
        final SsoProvider provider;
        if (existing == null) {
            final SsoProvider p = new SsoProvider();
            p.entityId = EmulatedIdp.ENTITY_ID;
            p.displayName = DISPLAY_NAME;
            p.metadataXml = idp.metadataXml();
            p.allowedDomains = EmulatedUsers.DOMAIN;
            p.enabled = true;
            p.createdOn = now;
            p.updatedOn = now;
            provider = store.create(p, mappingsOf(GROUPS, now));
            audit.accept(new MhAuditEvent(MhAuditEventType.SSO_BOOTSTRAPPED, Instant.ofEpochMilli(now), SsoEmulatorMechanism.CODE, null, null, null,
                    Map.of("entityId", EmulatedIdp.ENTITY_ID, "provider", String.valueOf(provider.id))));
            log.info("01.801.010 the SSO emulator is SSO provider #{} - created", provider.id);
        }
        else {
            existing.metadataXml = idp.metadataXml();
            existing.allowedDomains = EmulatedUsers.DOMAIN;
            existing.updatedOn = now;
            provider = store.save(existing);
            final List<SsoGroupMapping> stored = store.mappings(provider.id);
            final List<GroupRoles> missing = GROUPS.stream()
                    .filter(g -> stored.stream().noneMatch(m -> m.groupValue.equals(g.group()) && m.companyId == g.companyUniqueId()))
                    .toList();
            for (SsoGroupMapping m : mappingsOf(missing, now)) {
                m.providerId = provider.id;
                store.createMapping(m);
            }
            log.info("01.801.020 the SSO emulator is SSO provider #{} - this start's certificate stored, enabled: {}, mappings added: {}",
                    provider.id, provider.enabled, missing.size());
        }
        invalidateRegistrations.run();
        return provider;
    }

    private List<SsoGroupMapping> mappingsOf(List<GroupRoles> groups, long now) {
        final List<SsoGroupMapping> mappings = new ArrayList<>();
        for (GroupRoles g : groups) {
            if (!companyExists.test(g.companyUniqueId())) {
                log.error("01.801.030 the SSO emulator's group {} isn't mapped: MH has no company {}", g.group(), g.companyUniqueId());
                continue;
            }
            final List<String> refused = SecConsts.refusedMappableRoles(g.companyUniqueId(), g.roles());
            if (!refused.isEmpty()) {
                log.error("01.801.040 the SSO emulator's group {} isn't mapped: company {} can't be given {}", g.group(), g.companyUniqueId(), refused);
                continue;
            }
            final SsoGroupMapping m = new SsoGroupMapping();
            m.groupValue = g.group();
            m.companyId = g.companyUniqueId();
            m.roles = g.roles();
            m.createdOn = now;
            mappings.add(m);
        }
        return mappings;
    }
}
