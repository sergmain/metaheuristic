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

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.dispatcher.beans.SsoGroupMapping;
import ai.metaheuristic.ai.dispatcher.beans.SsoProvider;
import ai.metaheuristic.ai.sec.SecConsts;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistration;

import java.io.Serial;
import java.time.Clock;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongPredicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * plan 079, items 11-14: the management of SSO - global, one set of providers for every company, managed only by the
 * management company. Providers are listed, added (their metadata uploaded), enabled and disabled - never removed
 * (item 12); their group mappings are listed, added and deleted; the group values seen in refused sign-ins are listed.
 * A change applies at the next sign-in step, without a restart; deleting a mapping or disabling a provider also ends the
 * sessions of the people signed in through it at their next request.
 *
 * <p>Mapping roles are validated per company: company 1 (the management company) -
 * {@code SecConsts.MANAGEMENT_COMPANY_POSSIBLE_ROLES} and {@code ROLE_MAIN_ADMIN}; any other company -
 * {@code SecConsts.POSSIBLE_ROLES}. {@code ROLE_MAIN_ADMIN} is the one addition to the lists of the accounts made by
 * hand: there the master admin comes from the properties, but with SSO only (the AWS assembly) the people managing MH
 * are the identity provider's group mapped to it (items 7, 18, 20) - every management write of MH needs it.
 *
 * <p>Error code prefix: {@code 01.798.} (unique to this class).
 */
@Slf4j
public class SsoAdminService {

    /** MH_SSO_PROVIDER and MH_SSO_GROUP_MAPPING as the management needs them. */
    public interface Store {
        List<SsoProvider> providers();
        @Nullable SsoProvider provider(long id);
        @Nullable SsoProvider providerByEntityId(String entityId);
        SsoProvider createProvider(SsoProvider provider);
        SsoProvider saveProvider(SsoProvider provider);
        List<SsoGroupMapping> mappings(long providerId);
        @Nullable SsoGroupMapping mapping(long id);
        SsoGroupMapping createMapping(SsoGroupMapping mapping);
        void deleteMapping(long id);
    }

    /** A refusal: the HTTP status and a reason the UI can show. */
    public static final class SsoAdminException extends RuntimeException {
        @Serial
        private static final long serialVersionUID = -2289103394512781007L;

        public final int status;
        public final String error;

        public SsoAdminException(int status, String error, String message) {
            super(message);
            this.status = status;
            this.error = error;
        }
    }

    public record ProviderView(long id, String entityId, String displayName, String allowedDomains, boolean enabled, long createdOn, long updatedOn) {
        static ProviderView of(SsoProvider p) {
            return new ProviderView(p.id, p.entityId, p.displayName, p.allowedDomains, p.enabled, p.createdOn, p.updatedOn);
        }
    }

    public record NewProvider(@Nullable String metadata, @Nullable String displayName, @Nullable String allowedDomains) {}

    public record MappingView(long id, long providerId, String groupValue, long companyUniqueId, String roles, long createdOn) {
        static MappingView of(SsoGroupMapping m) {
            return new MappingView(m.id, m.providerId, m.groupValue, m.companyId, m.roles, m.createdOn);
        }
    }

    public record NewMapping(@Nullable String groupValue, @Nullable Long companyUniqueId, @Nullable String roles) {}

    public record AnonProvider(long id, String displayName) {}

    /** What the sign-in page offers: one button per enabled provider, and the password form when it is allowed. */
    public record AnonProviders(List<AnonProvider> providers, boolean passwordSignIn) {}

    private final Store store;
    private final LongPredicate companyExists;
    private final UnmappedGroups unmappedGroups;
    private final Runnable invalidateRegistrations;
    private final BooleanSupplier passwordSignIn;
    private final Clock clock;

    public SsoAdminService(Store store, LongPredicate companyExists, UnmappedGroups unmappedGroups, Runnable invalidateRegistrations,
                           BooleanSupplier passwordSignIn, Clock clock) {
        this.store = store;
        this.companyExists = companyExists;
        this.unmappedGroups = unmappedGroups;
        this.invalidateRegistrations = invalidateRegistrations;
        this.passwordSignIn = passwordSignIn;
        this.clock = clock;
    }

    public List<ProviderView> providers() {
        return store.providers().stream().sorted(Comparator.comparing(p -> p.id)).map(ProviderView::of).toList();
    }

    /** A new provider from its uploaded metadata - the same checks as the bootstrap's; enabled, with no mapping yet. */
    public ProviderView addProvider(NewProvider values) {
        final SsoProvider provider = new SsoProvider();
        try {
            provider.metadataXml = SsoBootstrap.metadataXmlOf(values.metadata());
            final RelyingPartyRegistration registration = SsoBootstrap.registrationOf(provider.metadataXml);
            provider.entityId = registration.getAssertingPartyMetadata().getEntityId();
            SsoBootstrap.check(provider.entityId.length() <= SsoBootstrap.ENTITY_ID_LENGTH, "the entity ID is longer than " + SsoBootstrap.ENTITY_ID_LENGTH);
            provider.displayName = SsoBootstrap.required(values.displayName(), "displayName", SsoBootstrap.DISPLAY_NAME_LENGTH);
            final Set<String> domains = AllowedDomainsCheck.parse(values.allowedDomains());
            SsoBootstrap.check(!domains.isEmpty(), "allowedDomains names no domain");
            provider.allowedDomains = domains.stream().sorted().collect(Collectors.joining(","));
            SsoBootstrap.check(provider.allowedDomains.length() <= SsoBootstrap.ALLOWED_DOMAINS_LENGTH,
                    "allowedDomains is longer than " + SsoBootstrap.ALLOWED_DOMAINS_LENGTH);
        }
        catch (IllegalArgumentException e) {
            throw new SsoAdminException(400, "invalid-provider", e.getMessage());
        }
        if (store.providerByEntityId(provider.entityId) != null) {
            throw new SsoAdminException(409, "provider-exists", "the provider " + provider.entityId + " is already there - enable it instead");
        }
        provider.enabled = true;
        provider.createdOn = clock.millis();
        provider.updatedOn = provider.createdOn;
        final SsoProvider created;
        try {
            created = store.createProvider(provider);
        }
        catch (DataIntegrityViolationException e) {
            throw new SsoAdminException(409, "provider-exists", "the provider " + provider.entityId + " is already there - enable it instead");
        }
        invalidateRegistrations.run();
        log.info("01.798.010 SSO provider #{} ({}) added", created.id, created.entityId);
        return ProviderView.of(created);
    }

    /** Enables or disables a provider - a provider is never removed (item 12). */
    public ProviderView setEnabled(long providerId, boolean enabled) {
        final SsoProvider provider = existingProvider(providerId);
        if (provider.enabled != enabled) {
            provider.enabled = enabled;
            provider.updatedOn = clock.millis();
            final SsoProvider saved = store.saveProvider(provider);
            invalidateRegistrations.run();
            log.info("01.798.020 SSO provider #{} ({}) {}", saved.id, saved.entityId, enabled ? "enabled" : "disabled");
            return ProviderView.of(saved);
        }
        return ProviderView.of(provider);
    }

    public List<MappingView> mappings(long providerId) {
        existingProvider(providerId);
        return store.mappings(providerId).stream().sorted(Comparator.comparing(m -> m.id)).map(MappingView::of).toList();
    }

    public MappingView addMapping(long providerId, NewMapping values) {
        existingProvider(providerId);
        final SsoGroupMapping mapping = new SsoGroupMapping();
        mapping.providerId = providerId;
        try {
            mapping.groupValue = SsoBootstrap.required(values.groupValue(), "groupValue", SsoBootstrap.GROUP_VALUE_LENGTH);
            final Long company = values.companyUniqueId();
            if (company == null || !companyExists.test(company)) {
                throw new IllegalArgumentException("companyUniqueId " + company + " isn't a company of MH");
            }
            mapping.companyId = company;
            mapping.roles = SsoBootstrap.rolesOf(values.roles());
        }
        catch (IllegalArgumentException e) {
            throw new SsoAdminException(400, "invalid-mapping", e.getMessage());
        }
        final List<String> refused = refusedRoles(mapping.companyId, mapping.roles);
        if (!refused.isEmpty()) {
            throw new SsoAdminException(400, "role-not-allowed", refusedRolesMessage(mapping.companyId, refused));
        }
        final boolean exists = store.mappings(providerId).stream()
                .anyMatch(m -> m.groupValue.equals(mapping.groupValue) && m.companyId.equals(mapping.companyId));
        if (exists) {
            throw new SsoAdminException(409, "mapping-exists", "the group " + mapping.groupValue + " is already mapped to company " + mapping.companyId);
        }
        mapping.createdOn = clock.millis();
        final SsoGroupMapping created;
        try {
            created = store.createMapping(mapping);
        }
        catch (DataIntegrityViolationException e) {
            throw new SsoAdminException(409, "mapping-exists", "the group " + mapping.groupValue + " is already mapped to company " + mapping.companyId);
        }
        unmappedGroups.forget(providerId, created.groupValue);
        log.info("01.798.030 SSO group '{}' of provider #{} mapped to company {} as {}", created.groupValue, providerId, created.companyId, created.roles);
        return MappingView.of(created);
    }

    /** Deletes a mapping - the people signed in as that group lose their session at their next request. */
    public void deleteMapping(long mappingId) {
        final SsoGroupMapping mapping = store.mapping(mappingId);
        if (mapping == null) {
            throw new SsoAdminException(404, "no-mapping", "no group mapping #" + mappingId);
        }
        store.deleteMapping(mappingId);
        log.info("01.798.040 SSO group mapping #{} ('{}' of provider #{} -> company {}) deleted",
                mappingId, mapping.groupValue, mapping.providerId, mapping.companyId);
    }

    public List<UnmappedGroups.Seen> unmappedGroups() {
        return unmappedGroups.all();
    }

    public AnonProviders anonProviders() {
        return new AnonProviders(
                store.providers().stream().filter(p -> p.enabled).sorted(Comparator.comparing(p -> p.id))
                        .map(p -> new AnonProvider(p.id, p.displayName)).toList(),
                passwordSignIn.getAsBoolean());
    }

    /** The roles a mapping may give in a company - see the class comment. */
    public static List<String> allowedRoles(long companyUniqueId) {
        return Consts.MANAGEMENT_COMPANY_ID.equals(companyUniqueId)
                ? Stream.concat(Stream.of(SecConsts.ROLE_MAIN_ADMIN), SecConsts.MANAGEMENT_COMPANY_POSSIBLE_ROLES.stream()).toList()
                : SecConsts.POSSIBLE_ROLES;
    }

    /** The roles of a comma-separated list a mapping may not give in the company - empty when all are allowed. */
    static List<String> refusedRoles(long companyUniqueId, String roles) {
        final List<String> allowed = allowedRoles(companyUniqueId);
        return Arrays.stream(roles.split(","))
                .map(String::strip)
                .filter(r -> !r.isEmpty() && !allowed.contains(r))
                .toList();
    }

    static String refusedRolesMessage(long companyUniqueId, List<String> refused) {
        return "not a role of company " + companyUniqueId + ": " + String.join(", ", refused)
               + "; allowed: " + String.join(", ", allowedRoles(companyUniqueId));
    }

    private SsoProvider existingProvider(long providerId) {
        final SsoProvider provider = store.provider(providerId);
        if (provider == null) {
            throw new SsoAdminException(404, "no-provider", "no SSO provider #" + providerId);
        }
        return provider;
    }
}
