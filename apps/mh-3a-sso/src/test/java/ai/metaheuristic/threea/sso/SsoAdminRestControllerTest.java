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
import ai.metaheuristic.threea.sso.rest.SsoAdminRestController;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/**
 * Plan 079, Phase 12 - the management REST API of SSO through MockMvc: every write refused for a company-2 admin; a
 * management-only role mapped to company 2 refused; the anonymous list shows enabled providers only; reading for
 * MAIN_ADMIN / MAIN_OPERATOR / MAIN_SUPPORT of company 1, writing for its MAIN_ADMIN; the unmapped group values listed
 * and forgotten once mapped.
 *
 * <p>A minimal Spring context - MVC, web security with MH's URL rules for these paths, method security, the
 * controller and {@link SsoAdminService} over MH_SSO_PROVIDER / MH_SSO_GROUP_MAPPING in memory. Not UT harness V3:
 * the harness is {@code srv}'s test code, which this module can't reach; the whole Dispatcher with this module is
 * checked by the smoke start of the self-hosted jar. No doubles.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@SpringJUnitWebConfig(SsoAdminRestControllerTest.Config.class)
@Execution(ExecutionMode.SAME_THREAD)
public class SsoAdminRestControllerTest {

    private static final TestIdp KEYCLOAK = new TestIdp("https://keycloak.079-admin.test/realms/mh");
    private static final TestIdp OTHER = new TestIdp("https://other.079-admin.test");

    /** MH_SSO_PROVIDER and MH_SSO_GROUP_MAPPING in memory. */
    static final class Rows implements SsoAdminService.Store {
        final Map<Long, SsoProvider> providers = new ConcurrentHashMap<>();
        final Map<Long, SsoGroupMapping> mappings = new ConcurrentHashMap<>();
        final AtomicLong ids = new AtomicLong();

        @Override public List<SsoProvider> providers() { return providers.values().stream().sorted(Comparator.comparing(p -> p.id)).toList(); }
        @Override public @Nullable SsoProvider provider(long id) { return providers.get(id); }
        @Override public @Nullable SsoProvider providerByEntityId(String entityId) {
            return providers.values().stream().filter(p -> p.entityId.equals(entityId)).findFirst().orElse(null);
        }
        @Override public SsoProvider createProvider(SsoProvider p) { p.id = ids.incrementAndGet(); providers.put(p.id, p); return p; }
        @Override public SsoProvider saveProvider(SsoProvider p) { providers.put(p.id, p); return p; }
        @Override public List<SsoGroupMapping> mappings(long providerId) {
            return mappings.values().stream().filter(m -> m.providerId == providerId).toList();
        }
        @Override public @Nullable SsoGroupMapping mapping(long id) { return mappings.get(id); }
        @Override public SsoGroupMapping createMapping(SsoGroupMapping m) { m.id = ids.incrementAndGet(); mappings.put(m.id, m); return m; }
        @Override public void deleteMapping(long id) { mappings.remove(id); }
    }

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    static class Config {
        @Bean Rows rows() { return new Rows(); }
        @Bean UnmappedGroups unmappedGroups() { return new UnmappedGroups(); }
        @Bean SsoAdminService ssoAdminService(Rows rows, UnmappedGroups unmappedGroups) {
            return new SsoAdminService(rows, id -> id == 1L || id == 2L, unmappedGroups, () -> {}, () -> true, Clock.systemUTC());
        }
        @Bean SsoAdminRestController ssoAdminRestController(SsoAdminService ssoAdminService) {
            return new SsoAdminRestController(ssoAdminService);
        }
        /** MH's rules for these paths (MultiHttpSecurityConfig): anon permitted, /rest/** authenticated, stateless. */
        @Bean SecurityFilterChain chain(HttpSecurity http) {
            http.csrf(AbstractHttpConfigurer::disable)
                    .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .authorizeHttpRequests(r -> r
                            .requestMatchers("/rest/v1/dispatcher/anon/**").permitAll()
                            .requestMatchers("/rest/**").authenticated()
                            .anyRequest().denyAll());
            return http.build();
        }
    }

    @Autowired private WebApplicationContext context;
    @Autowired private Rows rows;
    @Autowired private UnmappedGroups unmappedGroups;
    private MockMvc mvc;

    @BeforeEach
    public void setUp() {
        mvc = webAppContextSetup(context).apply(springSecurity()).build();
        rows.providers.clear();
        rows.mappings.clear();
    }

    @Test
    public void test_anonymousListShowsEnabledProvidersOnly() throws Exception {
        final SsoProvider on = provider(KEYCLOAK, "Keycloak", true);
        provider(OTHER, "Switched off", false);

        final MockHttpServletResponse r = call(get(SsoAdminRestController.ANON_PROVIDERS), null);

        assertEquals(200, r.getStatus());
        assertEquals("{\"providers\":[{\"id\":" + on.id + ",\"displayName\":\"Keycloak\"}],\"passwordSignIn\":true}", r.getContentAsString(),
                "PHASE #12: enabled providers only - id and display name, nothing of their configuration");
    }

    @Test
    public void test_everyWriteIsRefusedForACompany2Admin() throws Exception {
        final SsoProvider p = provider(KEYCLOAK, "Keycloak", true);
        final SsoGroupMapping m = mapping(p, "g", 2, "ROLE_DATA");
        final Account admin2 = account(2, "ROLE_ADMIN");

        for (MockHttpServletRequestBuilder write : List.of(
                json(post(SsoAdminRestController.BASE + "/providers"), "{\"metadata\":\"" + base64(OTHER.metadataXml()) + "\",\"displayName\":\"X\",\"allowedDomains\":\"x.test\"}"),
                post(SsoAdminRestController.BASE + "/providers/" + p.id + "/disable"),
                post(SsoAdminRestController.BASE + "/providers/" + p.id + "/enable"),
                json(post(SsoAdminRestController.BASE + "/providers/" + p.id + "/mappings"), "{\"groupValue\":\"h\",\"companyUniqueId\":2,\"roles\":\"ROLE_DATA\"}"),
                delete(SsoAdminRestController.BASE + "/mappings/" + m.id))) {
            assertEquals(403, call(write, admin2).getStatus(), "PHASE #12: refused for a company-2 admin");
        }
        assertEquals(403, call(get(SsoAdminRestController.BASE + "/providers"), admin2).getStatus(), "PHASE #12: reading too");
        assertEquals(1, rows.providers.size());
        assertTrue(rows.providers.get(p.id).enabled);
        assertEquals(1, rows.mappings.size());
    }

    @Test
    public void test_managementRolesOutsideTheManagementCompanyAreRefused() throws Exception {
        final MockHttpServletResponse r = call(get(SsoAdminRestController.BASE + "/providers"), account(2, "ROLE_MAIN_ADMIN"));

        assertEquals(403, r.getStatus());
        assertTrue(r.getContentAsString().contains("not-management-company"), r.getContentAsString());
    }

    @Test
    public void test_operatorAndSupportReadButDontWrite() throws Exception {
        final SsoProvider p = provider(KEYCLOAK, "Keycloak", true);

        for (String role : List.of("ROLE_MAIN_OPERATOR", "ROLE_MAIN_SUPPORT")) {
            final Account a = account(1, role);
            assertEquals(200, call(get(SsoAdminRestController.BASE + "/providers"), a).getStatus(), role);
            assertEquals(200, call(get(SsoAdminRestController.BASE + "/providers/" + p.id + "/mappings"), a).getStatus(), role);
            assertEquals(200, call(get(SsoAdminRestController.BASE + "/unmapped-groups"), a).getStatus(), role);
            assertEquals(403, call(post(SsoAdminRestController.BASE + "/providers/" + p.id + "/disable"), a).getStatus(), role);
        }
        assertTrue(rows.providers.get(p.id).enabled);
        assertEquals(403, call(get(SsoAdminRestController.BASE + "/providers"), null).getStatus(), "anonymous");
    }

    @Test
    public void test_managementAdminAddsAProviderFromItsMetadata() throws Exception {
        final Account main = account(1, "ROLE_MAIN_ADMIN");
        final String body = "{\"metadata\":\"" + base64(KEYCLOAK.metadataXml()) + "\",\"displayName\":\"Keycloak\",\"allowedDomains\":\"MH.local\"}";

        final MockHttpServletResponse added = call(json(post(SsoAdminRestController.BASE + "/providers"), body), main);

        assertEquals(200, added.getStatus(), added.getContentAsString());
        assertTrue(added.getContentAsString().contains("\"entityId\":\"" + KEYCLOAK.entityId + "\""), added.getContentAsString());
        final SsoProvider stored = rows.providerByEntityId(KEYCLOAK.entityId);
        assertNotNull(stored);
        assertTrue(stored.enabled);
        assertEquals("mh.local", stored.allowedDomains);

        final MockHttpServletResponse again = call(json(post(SsoAdminRestController.BASE + "/providers"), body), main);
        assertEquals(409, again.getStatus());
        assertTrue(again.getContentAsString().contains("provider-exists"));

        final MockHttpServletResponse invalid = call(json(post(SsoAdminRestController.BASE + "/providers"),
                "{\"metadata\":\"" + base64("<not-metadata/>") + "\",\"displayName\":\"X\",\"allowedDomains\":\"x.test\"}"), main);
        assertEquals(400, invalid.getStatus());
        assertTrue(invalid.getContentAsString().contains("invalid-provider"));
        assertEquals(1, rows.providers.size());
    }

    @Test
    public void test_mappingRolesAreValidatedPerCompany() throws Exception {
        final SsoProvider p = provider(KEYCLOAK, "Keycloak", true);
        final Account main = account(1, "ROLE_MAIN_ADMIN");
        final String url = SsoAdminRestController.BASE + "/providers/" + p.id + "/mappings";

        assertRefused(call(json(post(url), "{\"groupValue\":\"g1\",\"companyUniqueId\":2,\"roles\":\"ROLE_MAIN_OPERATOR\"}"), main),
                400, "role-not-allowed", "PHASE #12: a management-only role for company 2 is refused");
        assertRefused(call(json(post(url), "{\"groupValue\":\"g1\",\"companyUniqueId\":2,\"roles\":\"ROLE_DATA, ROLE_SERVER_REST_ACCESS\"}"), main),
                400, "role-not-allowed", "the Processors' role too");
        assertRefused(call(json(post(url), "{\"groupValue\":\"g1\",\"companyUniqueId\":1,\"roles\":\"ROLE_ADMIN\"}"), main),
                400, "role-not-allowed", "a company role in the management company");
        assertRefused(call(json(post(url), "{\"groupValue\":\"g1\",\"companyUniqueId\":77,\"roles\":\"ROLE_DATA\"}"), main),
                400, "invalid-mapping", "a company MH doesn't have");
        assertTrue(rows.mappings.isEmpty());

        assertEquals(200, call(json(post(url), "{\"groupValue\":\"g1\",\"companyUniqueId\":2,\"roles\":\"ROLE_DATA , ROLE_ADMIN\"}"), main).getStatus());
        assertEquals(200, call(json(post(url), "{\"groupValue\":\"mh-admins\",\"companyUniqueId\":1,\"roles\":\"ROLE_MAIN_ADMIN\"}"), main).getStatus(),
                "PHASE #12: the management company's admins are the group mapped to ROLE_MAIN_ADMIN");
        assertRefused(call(json(post(url), "{\"groupValue\":\"g1\",\"companyUniqueId\":2,\"roles\":\"ROLE_DATA\"}"), main),
                409, "mapping-exists", "one mapping per (provider, group, company)");
        assertEquals("ROLE_DATA, ROLE_ADMIN", rows.mappings.values().stream().filter(m -> m.groupValue.equals("g1")).findFirst().orElseThrow().roles);
    }

    @Test
    public void test_disableAndEnable() throws Exception {
        final SsoProvider p = provider(KEYCLOAK, "Keycloak", true);
        final Account main = account(1, "ROLE_MAIN_ADMIN");

        assertEquals(200, call(post(SsoAdminRestController.BASE + "/providers/" + p.id + "/disable"), main).getStatus());
        assertFalse(rows.providers.get(p.id).enabled);
        assertTrue(call(get(SsoAdminRestController.ANON_PROVIDERS), null).getContentAsString().contains("\"providers\":[]"));

        assertEquals(200, call(post(SsoAdminRestController.BASE + "/providers/" + p.id + "/enable"), main).getStatus());
        assertTrue(rows.providers.get(p.id).enabled, "PHASE #12: disabled, never removed - and back");

        assertRefused(call(post(SsoAdminRestController.BASE + "/providers/999/disable"), main), 404, "no-provider", "unknown provider");
    }

    @Test
    public void test_deleteMapping() throws Exception {
        final SsoProvider p = provider(KEYCLOAK, "Keycloak", true);
        final SsoGroupMapping m = mapping(p, "g", 2, "ROLE_DATA");
        final Account main = account(1, "ROLE_MAIN_ADMIN");

        assertEquals(200, call(delete(SsoAdminRestController.BASE + "/mappings/" + m.id), main).getStatus());
        assertTrue(rows.mappings.isEmpty());
        assertRefused(call(delete(SsoAdminRestController.BASE + "/mappings/" + m.id), main), 404, "no-mapping", "gone");
    }

    @Test
    public void test_unmappedGroupValuesAreListedAndForgottenOnceMapped() throws Exception {
        final SsoProvider p = provider(KEYCLOAK, "Keycloak", true);
        final Account main = account(1, "ROLE_MAIN_ADMIN");
        unmappedGroups.record(new MhAuditEvent(MhAuditEventType.ACCESS_DENIED, Instant.now(), "sso", "ann@079.test", null, null,
                Map.of("provider", String.valueOf(p.id), "reason", SsoSessions.NO_MAPPED_GROUP, "groups", "unmapped-a,unmapped-b")));

        final String listed = call(get(SsoAdminRestController.BASE + "/unmapped-groups"), main).getContentAsString();
        assertTrue(listed.contains("\"value\":\"unmapped-a\"") && listed.contains("\"value\":\"unmapped-b\""), listed);

        call(json(post(SsoAdminRestController.BASE + "/providers/" + p.id + "/mappings"), "{\"groupValue\":\"unmapped-a\",\"companyUniqueId\":2,\"roles\":\"ROLE_DATA\"}"), main);

        final String after = call(get(SsoAdminRestController.BASE + "/unmapped-groups"), main).getContentAsString();
        assertFalse(after.contains("\"value\":\"unmapped-a\""), after);
        assertTrue(after.contains("\"value\":\"unmapped-b\""), after);
    }

    // ---------------------------------------------------------------------------------------------------------

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request, @Nullable Account principal) throws Exception {
        if (principal != null) {
            request.with(authentication(new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())));
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static void assertRefused(MockHttpServletResponse r, int status, String error, String message) throws Exception {
        assertEquals(status, r.getStatus(), message);
        assertTrue(r.getContentAsString().contains("\"error\":\"" + error + "\""), () -> message + ": " + contentOf(r));
    }

    private static String contentOf(MockHttpServletResponse r) {
        try {
            return r.getContentAsString();
        }
        catch (Exception e) {
            return e.toString();
        }
    }

    private SsoProvider provider(TestIdp idp, String displayName, boolean enabled) {
        final SsoProvider p = new SsoProvider();
        p.entityId = idp.entityId;
        p.displayName = displayName;
        p.metadataXml = idp.metadataXml();
        p.allowedDomains = "079-admin.test";
        p.enabled = enabled;
        p.createdOn = 1L;
        p.updatedOn = 1L;
        return rows.createProvider(p);
    }

    private SsoGroupMapping mapping(SsoProvider p, String groupValue, long company, String roles) {
        final SsoGroupMapping m = new SsoGroupMapping();
        m.providerId = p.id;
        m.groupValue = groupValue;
        m.companyId = company;
        m.roles = roles;
        m.createdOn = 1L;
        return rows.createMapping(m);
    }

    private static Account account(long company, String roles) {
        final Account a = new Account();
        a.id = 100L + company;
        a.username = "admin-" + company + "-" + roles;
        a.companyId = company;
        a.roles = roles;
        a.enabled = true;
        a.accountNonExpired = true;
        a.accountNonLocked = true;
        a.credentialsNonExpired = true;
        return a;
    }

    private static String base64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(UTF_8));
    }
}
