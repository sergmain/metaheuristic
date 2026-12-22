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

package ai.metaheuristic.aws.threea;

import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.ai.dispatcher.beans.IamRoleMapping;
import ai.metaheuristic.aws.threea.rest.IamAdminRestController;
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
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/**
 * plan 079, Phase 20 - the management REST API of the IAM role mapping through MockMvc: reading for MAIN_ADMIN /
 * MAIN_OPERATOR / MAIN_SUPPORT of company 1, writing for its MAIN_ADMIN, nothing for another company; a mapping is added
 * with its role ARN in MH's form, refused when invalid, when the company can't be given the roles, when it is there
 * already; deleted once.
 *
 * <p>A minimal Spring context - MVC, web security with MH's URL rules for these paths, method security, the controller
 * and {@link IamAdminService} over MH_IAM_ROLE_MAPPING in memory - as {@code SsoAdminRestControllerTest}. No doubles.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@SpringJUnitWebConfig(IamAdminRestControllerTest.Config.class)
@Execution(ExecutionMode.SAME_THREAD)
public class IamAdminRestControllerTest {

    /** MH_IAM_ROLE_MAPPING in memory. */
    static final class Rows implements IamAdminService.Store {
        final Map<Long, IamRoleMapping> rows = new ConcurrentHashMap<>();
        final AtomicLong ids = new AtomicLong();

        @Override public List<IamRoleMapping> all() { return rows.values().stream().sorted(Comparator.comparing(m -> m.id)).toList(); }
        @Override public List<IamRoleMapping> byRoleArn(String roleArn) { return rows.values().stream().filter(m -> m.roleArn.equals(roleArn)).toList(); }
        @Override public @Nullable IamRoleMapping byId(long id) { return rows.get(id); }
        @Override public IamRoleMapping create(IamRoleMapping m) { m.id = ids.incrementAndGet(); rows.put(m.id, m); return m; }
        @Override public void delete(long id) { rows.remove(id); }
    }

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    static class Config {
        @Bean Rows rows() { return new Rows(); }
        @Bean IamAdminService iamAdminService(Rows rows) {
            return new IamAdminService(rows, id -> id == 1L || id == 2L, Clock.fixed(IamTestSigning.T0, ZoneOffset.UTC));
        }
        @Bean IamAdminRestController iamAdminRestController(IamAdminService iamAdminService) {
            return new IamAdminRestController(iamAdminService);
        }
        /** MH's rules for these paths (MultiHttpSecurityConfig): /rest/** authenticated, stateless. */
        @Bean SecurityFilterChain chain(HttpSecurity http) {
            http.csrf(AbstractHttpConfigurer::disable)
                    .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .authorizeHttpRequests(r -> r
                            .requestMatchers("/rest/**").authenticated()
                            .anyRequest().denyAll());
            return http.build();
        }
    }

    private static final String MAPPINGS = IamAdminRestController.BASE + "/mappings";

    @Autowired private WebApplicationContext context;
    @Autowired private Rows rows;
    private MockMvc mvc;

    @BeforeEach
    public void setUp() {
        mvc = webAppContextSetup(context).apply(springSecurity()).build();
        rows.rows.clear();
    }

    @Test
    public void test_aMappingIsAddedListedAndDeleted() throws Exception {
        final Account main = account(1, "ROLE_MAIN_ADMIN");

        final MockHttpServletResponse added = call(json(post(MAPPINGS),
                "{\"roleArn\":\"arn:aws:iam::079000000020:role/service/mh-processor\",\"companyUniqueId\":1,\"roles\":\"ROLE_SERVER_REST_ACCESS,ROLE_ASSET_REST_ACCESS\"}"), main);
        assertEquals(200, added.getStatus(), added.getContentAsString());
        final IamRoleMapping row = rows.all().getFirst();
        assertEquals(IamTestSigning.PROCESSOR_ROLE, row.roleArn, "PHASE #20: the role ARN in MH's form, without its path");
        assertEquals("ROLE_SERVER_REST_ACCESS, ROLE_ASSET_REST_ACCESS", row.roles);
        assertEquals(IamTestSigning.T0.toEpochMilli(), row.createdOn);

        final String listed = call(get(MAPPINGS), main).getContentAsString();
        assertEquals("[{\"id\":" + row.id + ",\"roleArn\":\"" + IamTestSigning.PROCESSOR_ROLE
                     + "\",\"companyUniqueId\":1,\"roles\":\"ROLE_SERVER_REST_ACCESS, ROLE_ASSET_REST_ACCESS\",\"createdOn\":"
                     + IamTestSigning.T0.toEpochMilli() + "}]", listed);

        assertEquals(200, call(delete(MAPPINGS + "/" + row.id), main).getStatus());
        assertTrue(rows.rows.isEmpty());
        assertRefused(call(delete(MAPPINGS + "/" + row.id), main), 404, "no-mapping", "gone");
    }

    @Test
    public void test_invalidMappingsAreRefused() throws Exception {
        final Account main = account(1, "ROLE_MAIN_ADMIN");

        assertRefused(call(json(post(MAPPINGS), "{\"roleArn\":\"arn:aws:iam::079000000020:user/bob\",\"companyUniqueId\":1,\"roles\":\"ROLE_DATA\"}"), main),
                400, "invalid-mapping", "a user is no role");
        assertRefused(call(json(post(MAPPINGS), "{\"roleArn\":\"" + IamTestSigning.PROCESSOR_ROLE + "\",\"companyUniqueId\":9,\"roles\":\"ROLE_DATA\"}"), main),
                400, "invalid-mapping", "a company MH doesn't have");
        assertRefused(call(json(post(MAPPINGS), "{\"roleArn\":\"" + IamTestSigning.PROCESSOR_ROLE + "\",\"companyUniqueId\":2}"), main),
                400, "invalid-mapping", "no roles");
        assertRefused(call(json(post(MAPPINGS), "{\"roleArn\":\"" + IamTestSigning.PROCESSOR_ROLE + "\",\"companyUniqueId\":2,\"roles\":\"ROLE_MAIN_ADMIN\"}"), main),
                400, "role-not-allowed", "a management role outside the management company");
        assertTrue(rows.rows.isEmpty());

        call(json(post(MAPPINGS), "{\"roleArn\":\"" + IamTestSigning.PROCESSOR_ROLE + "\",\"companyUniqueId\":2,\"roles\":\"ROLE_DATA\"}"), main);
        assertRefused(call(json(post(MAPPINGS), "{\"roleArn\":\"" + IamTestSigning.PROCESSOR_ROLE + "\",\"companyUniqueId\":2,\"roles\":\"ROLE_ADMIN\"}"), main),
                409, "mapping-exists", "one mapping per (role ARN, company)");
        assertEquals(1, rows.rows.size());
    }

    @Test
    public void test_operatorAndSupportReadButDontWrite() throws Exception {
        for (String role : List.of("ROLE_MAIN_OPERATOR", "ROLE_MAIN_SUPPORT")) {
            final Account a = account(1, role);
            assertEquals(200, call(get(MAPPINGS), a).getStatus(), role);
            assertEquals(403, call(json(post(MAPPINGS), "{\"roleArn\":\"" + IamTestSigning.PROCESSOR_ROLE + "\",\"companyUniqueId\":2,\"roles\":\"ROLE_DATA\"}"), a).getStatus(), role);
        }
        assertTrue(rows.rows.isEmpty());
        assertEquals(403, call(get(MAPPINGS), null).getStatus(), "anonymous");
    }

    @Test
    public void test_anotherCompanyGetsNothing() throws Exception {
        final IamRoleMapping m = rows.create(mapping());

        for (Account other : List.of(account(2, "ROLE_ADMIN"), account(2, "ROLE_MAIN_ADMIN"))) {
            assertEquals(403, call(get(MAPPINGS), other).getStatus(), other.roles);
            assertEquals(403, call(delete(MAPPINGS + "/" + m.id), other).getStatus(), other.roles);
        }
        assertRefused(call(get(MAPPINGS), account(2, "ROLE_MAIN_ADMIN")), 403, "not-management-company", "a role and a company come in pairs");
        assertEquals(1, rows.rows.size());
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
        final String content = r.getContentAsString();
        assertEquals(status, r.getStatus(), message + ": " + content);
        assertTrue(content.contains("\"error\":\"" + error + "\""), message + ": " + content);
    }

    private static IamRoleMapping mapping() {
        final IamRoleMapping m = new IamRoleMapping();
        m.roleArn = IamTestSigning.PROCESSOR_ROLE;
        m.companyId = 1L;
        m.roles = "ROLE_SERVER_REST_ACCESS";
        m.createdOn = 1L;
        return m;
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
}
