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
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.support.SpringApplicationJsonEnvironmentPostProcessor;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 11 - {@link SsoBootstrap}: a provider from {@code SPRING_APPLICATION_JSON} is inserted once with its
 * mapping and {@code SSO_BOOTSTRAPPED}; the next start inserts nothing; a second provider added to the environment is
 * inserted; a disabled provider still in the environment is left disabled; a changed certificate is logged, not
 * applied; invalid metadata or values store nothing and the bootstrap goes on; environment variables bind too.
 *
 * <p>Spring-less: a real {@code StandardEnvironment} with Spring Boot's own {@code SPRING_APPLICATION_JSON} processing,
 * real metadata ({@link TestIdp}), MH_SSO_PROVIDER as a map. The log is read through a logback ListAppender.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class SsoBootstrapTest {

    private static final TestIdp KEYCLOAK = new TestIdp("https://keycloak.079-boot.test/realms/mh");
    private static final TestIdp IDENTITY_CENTER = new TestIdp("https://portal.sso.079-boot.test/saml/assertion/xyz");
    private static final TestIdp ROLES_A = new TestIdp("https://idp-roles-a.079-boot.test");
    private static final TestIdp ROLES_B = new TestIdp("https://idp-roles-b.079-boot.test");

    /** MH_SSO_PROVIDER and MH_SSO_GROUP_MAPPING of one Dispatcher, and its companies 1 and 2. */
    private static class Database implements SsoBootstrap.Store {
        final Map<String, SsoProvider> providers = new ConcurrentHashMap<>();
        final List<SsoGroupMapping> mappings = new CopyOnWriteArrayList<>();
        final List<MhAuditEvent> audit = new CopyOnWriteArrayList<>();
        private final AtomicLong ids = new AtomicLong();

        @Override
        public @Nullable SsoProvider findByEntityId(String entityId) {
            return providers.get(entityId);
        }

        @Override
        public synchronized SsoProvider create(SsoProvider provider, List<SsoGroupMapping> newMappings) {
            provider.id = ids.incrementAndGet();
            providers.put(provider.entityId, provider);
            newMappings.forEach(m -> {
                m.id = ids.incrementAndGet();
                m.providerId = provider.id;
                mappings.add(m);
            });
            return provider;
        }

        /** One start of the Dispatcher with this environment. */
        Map<String, SsoBootstrap.Outcome> start(StandardEnvironment environment) {
            return new SsoBootstrap(() -> SsoBootstrapProperties.bind(environment), this, id -> id == 1L || id == 2L, audit::add,
                    Clock.systemUTC()).runWith(SsoBootstrapProperties.bind(environment));
        }
    }

    @Test
    public void test_providerFromSpringApplicationJsonIsInsertedOnceWithItsMapping() {
        final Database db = new Database();
        final StandardEnvironment env = json("""
                {"mh":{"3a":{"bootstrap":{"sso":{"providers":{"keycloak":{
                  "metadata":"%s","display-name":"Keycloak","allowed-domains":"MH.local, 079-boot.test",
                  "groups":[{"value":"mh-admins","company":"1","roles":"ROLE_MAIN_OPERATOR"},
                            {"value":"mh-data","company":"2","roles":" ROLE_DATA ,ROLE_OPERATOR "}]}}}}}}}
                """.formatted(base64(KEYCLOAK.metadataXml())));

        assertEquals(Map.of("keycloak", SsoBootstrap.Outcome.CREATED), db.start(env));

        final SsoProvider p = db.providers.get(KEYCLOAK.entityId);
        assertNotNull(p, "PHASE #11: matched and stored by the entity ID of its metadata");
        assertTrue(p.enabled);
        assertEquals("Keycloak", p.displayName);
        assertEquals("079-boot.test,mh.local", p.allowedDomains);
        assertEquals(KEYCLOAK.metadataXml().strip(), p.metadataXml, "PHASE #11: base64 given, XML stored");
        assertEquals(2, db.mappings.size());
        assertEquals(Set.of("mh-admins|1|ROLE_MAIN_OPERATOR", "mh-data|2|ROLE_DATA, ROLE_OPERATOR"),
                Set.copyOf(db.mappings.stream().map(m -> m.groupValue + "|" + m.companyId + "|" + m.roles).toList()));
        assertTrue(db.mappings.stream().allMatch(m -> p.id.equals(m.providerId)));

        final List<MhAuditEvent> bootstrapped = db.audit.stream().filter(e -> e.type() == MhAuditEventType.SSO_BOOTSTRAPPED).toList();
        assertEquals(1, bootstrapped.size());
        assertEquals("keycloak", bootstrapped.getFirst().details().get("key"));
        assertEquals(KEYCLOAK.entityId, bootstrapped.getFirst().details().get("entityId"));
        assertEquals("2", bootstrapped.getFirst().details().get("mappings"));

        assertEquals(Map.of("keycloak", SsoBootstrap.Outcome.EXISTS), db.start(env), "PHASE #11: the next start inserts nothing");
        assertEquals(1, db.providers.size());
        assertEquals(2, db.mappings.size());
        assertEquals(1, db.audit.size());
    }

    @Test
    public void test_secondProviderAddedToTheEnvironmentIsInserted() {
        final Database db = new Database();
        db.start(json(oneProvider("keycloak", base64(KEYCLOAK.metadataXml()))));

        final Map<String, SsoBootstrap.Outcome> second = db.start(json("""
                {"mh":{"3a":{"bootstrap":{"sso":{"providers":{
                  "keycloak":{"metadata":"%s","display-name":"Keycloak","allowed-domains":"079-boot.test","groups":[{"value":"g","company":"2","roles":"ROLE_DATA"}]},
                  "identity-center":{"metadata":"%s","display-name":"IAM Identity Center","allowed-domains":"079-boot.test","groups":[{"value":"abc-123","company":"1","roles":"ROLE_MAIN_OPERATOR"}]}
                }}}}}}
                """.formatted(base64(KEYCLOAK.metadataXml()), base64(IDENTITY_CENTER.metadataXml()))));

        assertEquals(Map.of("identity-center", SsoBootstrap.Outcome.CREATED, "keycloak", SsoBootstrap.Outcome.EXISTS), second);
        assertEquals(2, db.providers.size());
    }

    @Test
    public void test_disabledProviderStillInTheEnvironmentIsLeftDisabled() {
        final Database db = new Database();
        final StandardEnvironment env = json(oneProvider("keycloak", base64(KEYCLOAK.metadataXml())));
        db.start(env);
        db.providers.get(KEYCLOAK.entityId).enabled = false;

        assertEquals(Map.of("keycloak", SsoBootstrap.Outcome.EXISTS), db.start(env));

        assertFalse(db.providers.get(KEYCLOAK.entityId).enabled, "PHASE #11: disable, never re-enabled from the environment");
        assertEquals(1, db.providers.size());
    }

    @Test
    public void test_changedCertificateIsLoggedNotApplied() {
        final Database db = new Database();
        db.start(json(oneProvider("keycloak", base64(KEYCLOAK.metadataXml()))));
        final String stored = db.providers.get(KEYCLOAK.entityId).metadataXml;
        final TestIdp rotated = new TestIdp(KEYCLOAK.entityId);

        final List<String> log = logOf(() -> db.start(json(oneProvider("keycloak", base64(rotated.metadataXml())))));

        assertEquals(stored, db.providers.get(KEYCLOAK.entityId).metadataXml, "PHASE #11: the database is authoritative");
        assertTrue(log.stream().anyMatch(l -> l.startsWith("01.797.030 ") && l.contains("rotated certificate")), () -> String.join("\n", log));
    }

    @Test
    public void test_invalidValuesStoreNothingForThatProviderOnly() {
        final Database db = new Database();
        final StandardEnvironment env = json("""
                {"mh":{"3a":{"bootstrap":{"sso":{"providers":{
                  "a-not-metadata":{"metadata":"%s","display-name":"A","allowed-domains":"079-boot.test"},
                  "b-garbage":{"metadata":"@@not base64@@","display-name":"B","allowed-domains":"079-boot.test"},
                  "c-no-domain":{"metadata":"%s","display-name":"C","allowed-domains":" , "},
                  "d-no-name":{"metadata":"%s","allowed-domains":"079-boot.test"},
                  "e-unknown-company":{"metadata":"%s","display-name":"E","allowed-domains":"079-boot.test","groups":[{"value":"g","company":"77","roles":"ROLE_DATA"}]},
                  "f-company-not-a-number":{"metadata":"%s","display-name":"F","allowed-domains":"079-boot.test","groups":[{"value":"g","company":"two","roles":"ROLE_DATA"}]},
                  "g-no-roles":{"metadata":"%s","display-name":"G","allowed-domains":"079-boot.test","groups":[{"value":"g","company":"2","roles":" , "}]},
                  "z-valid":{"metadata":"%s","display-name":"Z","allowed-domains":"079-boot.test","groups":[{"value":"g","company":"2","roles":"ROLE_DATA"}]}
                }}}}}}
                """.formatted(base64("<not-metadata/>"), base64(KEYCLOAK.metadataXml()), base64(KEYCLOAK.metadataXml()),
                base64(KEYCLOAK.metadataXml()), base64(KEYCLOAK.metadataXml()), base64(KEYCLOAK.metadataXml()), base64(IDENTITY_CENTER.metadataXml())));

        final List<String> log = new ArrayList<>();
        final Map<String, SsoBootstrap.Outcome> outcomes = new java.util.HashMap<>();
        log.addAll(logOf(() -> outcomes.putAll(db.start(env))));

        assertEquals(SsoBootstrap.Outcome.CREATED, outcomes.remove("z-valid"), "PHASE #11: the valid one is bootstrapped all the same");
        assertTrue(outcomes.values().stream().allMatch(o -> o == SsoBootstrap.Outcome.INVALID), outcomes::toString);
        assertEquals(7, outcomes.size());
        assertEquals(Set.of(IDENTITY_CENTER.entityId), db.providers.keySet(), "PHASE #11: nothing stored for an invalid provider");
        assertEquals(7, log.stream().filter(l -> l.startsWith("01.797.010 ")).count(), () -> String.join("\n", log));
    }

    /** Phase 12: the roles of a mapping are checked per company, as the management API checks them. */
    @Test
    public void test_mappingRolesAreValidatedPerCompany() {
        final Database db = new Database();
        final StandardEnvironment env = json("""
                {"mh":{"3a":{"bootstrap":{"sso":{"providers":{
                  "a-management-role-in-company-2":{"metadata":"%s","display-name":"A","allowed-domains":"079-boot.test","groups":[{"value":"g","company":"2","roles":"ROLE_DATA, ROLE_MAIN_OPERATOR"}]},
                  "b-company-role-in-management-company":{"metadata":"%s","display-name":"B","allowed-domains":"079-boot.test","groups":[{"value":"g","company":"1","roles":"ROLE_ADMIN"}]},
                  "z-main-admin":{"metadata":"%s","display-name":"Z","allowed-domains":"079-boot.test","groups":[{"value":"mh-admins","company":"1","roles":"ROLE_MAIN_ADMIN"}]}
                }}}}}}
                """.formatted(base64(ROLES_A.metadataXml()), base64(ROLES_B.metadataXml()), base64(IDENTITY_CENTER.metadataXml())));

        final Map<String, SsoBootstrap.Outcome> outcomes = db.start(env);

        assertEquals(Map.of("a-management-role-in-company-2", SsoBootstrap.Outcome.INVALID,
                "b-company-role-in-management-company", SsoBootstrap.Outcome.INVALID,
                "z-main-admin", SsoBootstrap.Outcome.CREATED), outcomes);
        assertEquals(Set.of(IDENTITY_CENTER.entityId), db.providers.keySet());
    }

    @Test
    public void test_environmentVariablesBindToo() {
        final Database db = new Database();
        final StandardEnvironment env = new StandardEnvironment();
        // Spring Boot maps MH_3A_... names only for a source named systemEnvironment or *-systemEnvironment, as the
        // process's own environment is
        env.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test-systemEnvironment", Map.of(
                "MH_3A_BOOTSTRAP_SSO_PROVIDERS_KEYCLOAK_METADATA", KEYCLOAK.metadataXml(),
                "MH_3A_BOOTSTRAP_SSO_PROVIDERS_KEYCLOAK_DISPLAYNAME", "Keycloak",
                "MH_3A_BOOTSTRAP_SSO_PROVIDERS_KEYCLOAK_ALLOWEDDOMAINS", "079-boot.test",
                "MH_3A_BOOTSTRAP_SSO_PROVIDERS_KEYCLOAK_GROUPS_0_VALUE", "mh-admins",
                "MH_3A_BOOTSTRAP_SSO_PROVIDERS_KEYCLOAK_GROUPS_0_COMPANY", "1",
                "MH_3A_BOOTSTRAP_SSO_PROVIDERS_KEYCLOAK_GROUPS_0_ROLES", "ROLE_MAIN_OPERATOR")));

        assertEquals(Map.of("keycloak", SsoBootstrap.Outcome.CREATED), db.start(env));

        assertEquals("mh-admins", db.mappings.getFirst().groupValue);
        assertEquals(KEYCLOAK.metadataXml().strip(), db.providers.get(KEYCLOAK.entityId).metadataXml, "PHASE #11: XML given inline");
    }

    /**
     * plan 079, 2026-12-17 - a provider's groups are named entries, as the providers themselves are: a deployment template
     * may leave any of them out without leaving a gap. A list with a gap, or an entry under a name, stopped the binding
     * and with it the Dispatcher's start (the template 13 redeploy of 2026-12-17 rolled back on it).
     */
    @Test
    public void test_aNamedGroupFromEnvironmentVariablesIsBootstrapped() {
        final StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test-systemEnvironment", Map.of(
                "MH_3A_BOOTSTRAP_SSO_PROVIDERS_KEYCLOAK_METADATA", KEYCLOAK.metadataXml(),
                "MH_3A_BOOTSTRAP_SSO_PROVIDERS_KEYCLOAK_DISPLAYNAME", "Keycloak",
                "MH_3A_BOOTSTRAP_SSO_PROVIDERS_KEYCLOAK_ALLOWEDDOMAINS", "079-boot.test",
                "MH_3A_BOOTSTRAP_SSO_PROVIDERS_KEYCLOAK_GROUPS_ADMINS_VALUE", "mh-admins",
                "MH_3A_BOOTSTRAP_SSO_PROVIDERS_KEYCLOAK_GROUPS_ADMINS_COMPANY", "1",
                "MH_3A_BOOTSTRAP_SSO_PROVIDERS_KEYCLOAK_GROUPS_ADMINS_ROLES", "ROLE_MAIN_ADMIN")));

        final Database db = new Database();
        assertEquals(Map.of("keycloak", SsoBootstrap.Outcome.CREATED), db.start(env));
        assertEquals(List.of("mh-admins|1|ROLE_MAIN_ADMIN"), db.mappings.stream().map(m -> m.groupValue + "|" + m.companyId + "|" + m.roles).toList(),
                "a group under a name is bootstrapped (CT Green-1 pinned that it was dropped without a word)");
    }

    @Test
    public void test_noBootstrapValuesNoProvider() {
        final Database db = new Database();

        assertEquals(Map.of(), db.start(new StandardEnvironment()), "PHASE #11: the Dispatcher works without any provider");
        assertTrue(db.providers.isEmpty());
    }

    @Test
    public void test_storeFailureIsLoggedAndTheBootstrapGoesOn() {
        final Database broken = new Database() {
            @Override
            public synchronized SsoProvider create(SsoProvider provider, List<SsoGroupMapping> newMappings) {
                throw new IllegalStateException("the database is down");
            }
        };

        final Map<String, SsoBootstrap.Outcome> outcomes = broken.start(json(oneProvider("keycloak", base64(KEYCLOAK.metadataXml()))));

        assertEquals(Map.of("keycloak", SsoBootstrap.Outcome.FAILED), outcomes);
        assertTrue(broken.audit.isEmpty());
    }

    // ---------------------------------------------------------------------------------------------------------

    private static String oneProvider(String key, String metadataBase64) {
        return """
                {"mh":{"3a":{"bootstrap":{"sso":{"providers":{"%s":{"metadata":"%s","display-name":"Keycloak","allowed-domains":"079-boot.test",
                  "groups":[{"value":"g","company":"2","roles":"ROLE_DATA"}]}}}}}}}
                """.formatted(key, metadataBase64);
    }

    /** An environment whose SPRING_APPLICATION_JSON Spring Boot has processed, as at a real start. */
    private static StandardEnvironment json(String json) {
        final StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("test-env", Map.of("SPRING_APPLICATION_JSON", json)));
        new SpringApplicationJsonEnvironmentPostProcessor().postProcessEnvironment(env, new SpringApplication());
        return env;
    }

    private static String base64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(UTF_8));
    }

    /** The messages SsoBootstrap logged while the action ran on this thread. */
    private static List<String> logOf(Runnable action) {
        final Logger logger = (Logger) LoggerFactory.getLogger(SsoBootstrap.class);
        final Thread me = Thread.currentThread();
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        }
        finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        synchronized (appender) {
            return appender.list.stream()
                    .filter(e -> me.getName().equals(e.getThreadName()))
                    .map(ILoggingEvent::getFormattedMessage)
                    .toList();
        }
    }
}
