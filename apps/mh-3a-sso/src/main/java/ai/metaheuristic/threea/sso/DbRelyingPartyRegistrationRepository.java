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
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistration;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistrationRepository;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistrations;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongFunction;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * plan 079, item 10: the relying-party registrations of the SSO providers, read from MH_SSO_PROVIDER - enabled rows
 * only, registration id = the row's id. SSO configuration lives in the database, never in properties.
 *
 * <p>The row is read on every call - one lookup by primary key per sign-in step. Parsing its metadata is the costly
 * part, so the parsed registration is cached per row and rebuilt as soon as the row's VERSION or UPDATED_ON differs
 * from the cached one: a provider added, changed or disabled applies at its next sign-in step, without a restart.
 *
 * <p>A row whose metadata can't be parsed, or names another entity than the row's ENTITY_ID, has no registration:
 * its sign-in is refused and an error line says why.
 *
 * <p>plan 079, Phase 13: MH holds no signing key of a service provider, so its AuthnRequests go unsigned even when the
 * provider's metadata says {@code WantAuthnRequestsSigned="true"} (Keycloak's realm metadata always does, whatever its
 * clients require) - a warning line says so; the provider must accept unsigned requests from MH. The assertions MH
 * accepts are signed by the provider all the same.
 *
 * <p>Error code prefix: {@code 01.792.} (unique to this class).
 */
@Slf4j
public class DbRelyingPartyRegistrationRepository implements RelyingPartyRegistrationRepository {

    private record Cached(@Nullable Integer version, long updatedOn, RelyingPartyRegistration registration) {}

    private final LongFunction<@Nullable SsoProvider> enabledProviderById;
    private final ConcurrentHashMap<Long, Cached> cache = new ConcurrentHashMap<>();

    /**
     * @param enabledProviderById the row of MH_SSO_PROVIDER with the given id when it exists and is enabled, else
     *                            {@code null}
     */
    public DbRelyingPartyRegistrationRepository(LongFunction<@Nullable SsoProvider> enabledProviderById) {
        this.enabledProviderById = enabledProviderById;
    }

    @Override
    public @Nullable RelyingPartyRegistration findByRegistrationId(String registrationId) {
        final Long id = parseId(registrationId);
        if (id == null) {
            return null;
        }
        final SsoProvider provider = enabledProviderById.apply(id);
        if (provider == null) {
            cache.remove(id);
            return null;
        }
        final Cached cached = cache.get(id);
        if (cached != null && Objects.equals(cached.version, provider.version) && cached.updatedOn == provider.updatedOn) {
            return cached.registration;
        }
        final RelyingPartyRegistration registration = toRegistration(provider);
        if (registration == null) {
            cache.remove(id);
            return null;
        }
        cache.put(id, new Cached(provider.version, provider.updatedOn, registration));
        return registration;
    }

    /** Drops every parsed registration; the management of the providers calls it after a write. */
    public void invalidate() {
        cache.clear();
    }

    /**
     * The id of a provider from a registration id - the row's id in its canonical decimal form; anything else (an
     * entity ID, a leading zero, a sign) is no registration id of this repository.
     */
    public static @Nullable Long parseId(@Nullable String registrationId) {
        if (registrationId == null || registrationId.isEmpty() || registrationId.length() > 18
                || !registrationId.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        final long id = Long.parseLong(registrationId);
        return String.valueOf(id).equals(registrationId) ? id : null;
    }

    static @Nullable RelyingPartyRegistration toRegistration(SsoProvider provider) {
        final RelyingPartyRegistration registration;
        try (InputStream metadata = new ByteArrayInputStream(provider.metadataXml.getBytes(UTF_8))) {
            registration = RelyingPartyRegistrations.fromMetadata(metadata)
                    .registrationId(String.valueOf(provider.id))
                    .build();
        }
        catch (Exception e) {
            log.error("01.792.010 the metadata of SSO provider #{} ({}) can't be used, its sign-in is refused: {}",
                    provider.id, provider.entityId, e.getMessage());
            return null;
        }
        final String metadataEntityId = registration.getAssertingPartyMetadata().getEntityId();
        if (!Objects.equals(metadataEntityId, provider.entityId)) {
            log.error("01.792.020 the metadata of SSO provider #{} names the entity {}, the provider is {} - its sign-in is refused",
                    provider.id, metadataEntityId, provider.entityId);
            return null;
        }
        if (!registration.getAssertingPartyMetadata().getWantAuthnRequestsSigned()) {
            return registration;
        }
        log.warn("01.792.030 the metadata of SSO provider #{} ({}) asks for signed AuthnRequests; MH holds no signing key of a "
                 + "service provider and sends them unsigned - the provider must accept unsigned requests from MH "
                 + "(Keycloak: the client's 'Client signature required' off)", provider.id, provider.entityId);
        return registration.mutate()
                .assertingPartyMetadata(a -> a.wantAuthnRequestsSigned(false))
                .build();
    }
}
