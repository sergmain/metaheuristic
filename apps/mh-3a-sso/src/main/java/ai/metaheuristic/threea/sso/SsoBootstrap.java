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

import ai.metaheuristic.ai.dispatcher.beans.SsoGroupMapping;
import ai.metaheuristic.ai.dispatcher.beans.SsoProvider;
import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.security.saml2.core.Saml2X509Credential;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistration;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistrations;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.security.cert.CertificateEncodingException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * plan 079, item 18 - the first SSO configuration. At the Dispatcher's start, every provider named in the bootstrap
 * values ({@link SsoBootstrapProperties}) that MH_SSO_PROVIDER doesn't have - matched by the identity provider's entity
 * ID from its metadata, not by a URL - is inserted with its group mapping in one transaction and recorded as
 * {@link MhAuditEventType#SSO_BOOTSTRAPPED}. So a provider added to the environment later is picked up at the next
 * start.
 *
 * <ul>
 *     <li>A provider already in the database is never changed from the environment - the database is authoritative;
 *     a metadata that differs (a rotated certificate, another sign-in URL) is a log line, nothing more. A provider
 *     disabled in the database stays disabled.</li>
 *     <li>Invalid values - metadata that is neither SAML metadata nor base64 of it, no display name, no allowed domain,
 *     a group without value or roles, a company MH doesn't have - are an error line; nothing is stored for that
 *     provider, the others are bootstrapped, and the Dispatcher starts.</li>
 * </ul>
 * The Dispatcher works without any provider: until one exists, nobody signs in through SSO.
 *
 * <p>Error code prefix: {@code 01.797.} (unique to this class).
 */
@Slf4j
public class SsoBootstrap {

    public enum Outcome { CREATED, EXISTS, INVALID, FAILED }

    /** MH_SSO_PROVIDER as the bootstrap needs it. */
    public interface Store {
        @Nullable SsoProvider findByEntityId(String entityId);

        /** The provider and its mappings in one transaction. */
        SsoProvider create(SsoProvider provider, List<SsoGroupMapping> mappings);
    }

    // the column sizes of MH_SSO_PROVIDER and MH_SSO_GROUP_MAPPING
    static final int ENTITY_ID_LENGTH = 512;
    static final int DISPLAY_NAME_LENGTH = 250;
    static final int ALLOWED_DOMAINS_LENGTH = 1024;
    static final int GROUP_VALUE_LENGTH = 250;
    static final int ROLES_LENGTH = 250;

    private final Supplier<SsoBootstrapProperties> properties;
    private final Store store;
    private final LongPredicate companyExists;
    private final Consumer<MhAuditEvent> audit;
    private final Clock clock;

    public SsoBootstrap(Supplier<SsoBootstrapProperties> properties, Store store, LongPredicate companyExists,
                        Consumer<MhAuditEvent> audit, Clock clock) {
        this.properties = properties;
        this.store = store;
        this.companyExists = companyExists;
        this.audit = audit;
        this.clock = clock;
    }

    /** The bean's initialization - once, at the Dispatcher's start. */
    public void run() {
        runWith(properties.get());
    }

    /** Every provider of the bootstrap values, in the order of their keys. */
    public Map<String, Outcome> runWith(SsoBootstrapProperties values) {
        final Map<String, Outcome> outcomes = new LinkedHashMap<>();
        new TreeMap<>(values.providers() == null ? Map.of() : values.providers())
                .forEach((key, provider) -> outcomes.put(key, bootstrap(key, provider)));
        return outcomes;
    }

    Outcome bootstrap(String key, SsoBootstrapProperties.@Nullable Provider spec) {
        try {
            if (spec == null) {
                throw new IllegalArgumentException("no values");
            }
            final String metadataXml = metadataXmlOf(spec.metadata());
            final RelyingPartyRegistration registration = registrationOf(metadataXml);
            final String entityId = registration.getAssertingPartyMetadata().getEntityId();
            check(entityId.length() <= ENTITY_ID_LENGTH, "the entity ID is longer than " + ENTITY_ID_LENGTH);
            final String displayName = required(spec.displayName(), "display-name", DISPLAY_NAME_LENGTH);
            final Set<String> domains = AllowedDomainsCheck.parse(spec.allowedDomains());
            check(!domains.isEmpty(), "allowed-domains names no domain");
            final String allowedDomains = domains.stream().sorted().collect(Collectors.joining(","));
            check(allowedDomains.length() <= ALLOWED_DOMAINS_LENGTH, "allowed-domains is longer than " + ALLOWED_DOMAINS_LENGTH);
            final List<SsoGroupMapping> mappings = mappingsOf(spec.groups());

            final SsoProvider existing = store.findByEntityId(entityId);
            if (existing != null) {
                final List<String> differences = differences(existing, registration);
                if (!differences.isEmpty()) {
                    log.warn("01.797.030 SSO provider #{} ({}) in the database differs from the bootstrap's '{}': {} - the database is kept",
                            existing.id, entityId, key, String.join("; ", differences));
                }
                log.info("01.797.040 SSO provider '{}' ({}) is in the database as #{}, enabled: {} - left as it is",
                        key, entityId, existing.id, existing.enabled);
                return Outcome.EXISTS;
            }

            final long now = clock.millis();
            final SsoProvider provider = new SsoProvider();
            provider.entityId = entityId;
            provider.displayName = displayName;
            provider.metadataXml = metadataXml;
            provider.allowedDomains = allowedDomains;
            provider.enabled = true;
            provider.createdOn = now;
            provider.updatedOn = now;
            mappings.forEach(m -> m.createdOn = now);
            final SsoProvider created = store.create(provider, mappings);
            audit.accept(new MhAuditEvent(MhAuditEventType.SSO_BOOTSTRAPPED, Instant.now(clock), SsoAuthenticationMechanism.CODE, null, null, null,
                    Map.of("key", key, "entityId", entityId, "provider", String.valueOf(created.id), "mappings", String.valueOf(mappings.size()))));
            log.info("01.797.050 SSO provider '{}' ({}) bootstrapped as #{} with {} group mapping(s)", key, entityId, created.id, mappings.size());
            return Outcome.CREATED;
        }
        catch (IllegalArgumentException e) {
            log.error("01.797.010 the bootstrap's SSO provider '{}' isn't valid, nothing is stored for it: {}", key, e.getMessage());
            return Outcome.INVALID;
        }
        catch (RuntimeException e) {
            log.error("01.797.020 the bootstrap's SSO provider '{}' couldn't be stored: {}", key, e.toString());
            return Outcome.FAILED;
        }
    }

    /** The metadata as XML: given as XML, or as base64 of it (line breaks allowed). */
    static String metadataXmlOf(@Nullable String metadata) {
        check(metadata != null && !metadata.isBlank(), "no metadata");
        final String given = metadata.strip();
        if (given.startsWith("<")) {
            return given;
        }
        final String decoded;
        try {
            decoded = new String(Base64.getMimeDecoder().decode(given), UTF_8).strip();
        }
        catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("the metadata is neither XML nor base64 of XML");
        }
        check(decoded.startsWith("<"), "the metadata is neither XML nor base64 of XML");
        return decoded;
    }

    static RelyingPartyRegistration registrationOf(String metadataXml) {
        try (InputStream in = new ByteArrayInputStream(metadataXml.getBytes(UTF_8))) {
            return RelyingPartyRegistrations.fromMetadata(in).registrationId("bootstrap").build();
        }
        catch (Exception e) {
            throw new IllegalArgumentException("the metadata isn't usable SAML 2.0 metadata of an identity provider: " + e.getMessage());
        }
    }

    /** The groups in the order of their names - 2026-12-17: named entries, see {@link SsoBootstrapProperties}. */
    private List<SsoGroupMapping> mappingsOf(@Nullable Map<String, SsoBootstrapProperties.Group> groups) {
        final List<SsoGroupMapping> mappings = new ArrayList<>();
        for (Map.Entry<String, SsoBootstrapProperties.Group> entry : new TreeMap<>(groups == null ? Map.<String, SsoBootstrapProperties.Group>of() : groups).entrySet()) {
            final SsoBootstrapProperties.@Nullable Group g = entry.getValue();
            check(g != null, "the group '" + entry.getKey() + "' has no values");
            final SsoGroupMapping m = new SsoGroupMapping();
            m.groupValue = required(g.value(), "groups[].value", GROUP_VALUE_LENGTH);
            m.companyId = companyOf(g.company());
            m.roles = rolesOf(g.roles());
            // plan 079, Phase 12: the same roles per company as the management API allows
            final List<String> refused = SsoAdminService.refusedRoles(m.companyId, m.roles);
            check(refused.isEmpty(), "groups[].roles: " + SsoAdminService.refusedRolesMessage(m.companyId, refused));
            mappings.add(m);
        }
        return mappings;
    }

    private long companyOf(@Nullable String company) {
        final long id;
        try {
            id = Long.parseLong(required(company, "groups[].company", 19));
        }
        catch (NumberFormatException e) {
            throw new IllegalArgumentException("groups[].company '" + company + "' isn't a company's UNIQUE_ID");
        }
        check(id > 0 && companyExists.test(id), "groups[].company " + id + " isn't a company of MH - companies are created in MH only");
        return id;
    }

    static String rolesOf(@Nullable String roles) {
        final String normalized = Arrays.stream(required(roles, "groups[].roles", ROLES_LENGTH).split(","))
                .map(String::strip)
                .filter(r -> !r.isEmpty())
                .collect(Collectors.joining(", "));
        check(!normalized.isEmpty(), "groups[].roles names no role");
        return normalized;
    }

    /** What the bootstrap's metadata says differently than the stored one: the signing certificates, the sign-in URL. */
    static List<String> differences(SsoProvider existing, RelyingPartyRegistration bootstrap) {
        final RelyingPartyRegistration stored;
        try {
            stored = registrationOf(existing.metadataXml);
        }
        catch (IllegalArgumentException e) {
            return List.of("the stored metadata can't be parsed");
        }
        final List<String> differences = new ArrayList<>();
        if (!certificatesOf(stored).equals(certificatesOf(bootstrap))) {
            differences.add("other signing certificate(s) - a rotated certificate?");
        }
        if (!stored.getAssertingPartyMetadata().getSingleSignOnServiceLocation()
                .equals(bootstrap.getAssertingPartyMetadata().getSingleSignOnServiceLocation())) {
            differences.add("another sign-in URL " + bootstrap.getAssertingPartyMetadata().getSingleSignOnServiceLocation());
        }
        return differences;
    }

    private static Set<String> certificatesOf(RelyingPartyRegistration registration) {
        return registration.getAssertingPartyMetadata().getVerificationX509Credentials().stream()
                .map(Saml2X509Credential::getCertificate)
                .map(c -> {
                    try {
                        return Base64.getEncoder().encodeToString(c.getEncoded());
                    }
                    catch (CertificateEncodingException e) {
                        throw new IllegalArgumentException("a certificate of the metadata can't be encoded");
                    }
                })
                .collect(Collectors.toSet());
    }

    static String required(@Nullable String value, String name, int maxLength) {
        check(value != null && !value.isBlank(), "no " + name);
        final String stripped = value.strip();
        check(stripped.length() <= maxLength, name + " is longer than " + maxLength);
        return stripped;
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
