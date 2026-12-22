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

package ai.metaheuristic.threea.emulator.rest;

import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.threea.emulator.EmulatedUsers;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/**
 * plan 079, 2026-12-17 - the emulator's people through MockMvc: the management company's MAIN_ADMIN adds a person and
 * reads the list; MAIN_OPERATOR reads only; an admin of company 2 is refused; a duplicate or invalid person is refused.
 *
 * <p>A minimal Spring context - MVC, web security with MH's rule for {@code /rest/**}, method security, the controller
 * over a real {@link EmulatedUsers}. As {@code SsoAdminRestControllerTest} of mh-3a-sso.
 *
 * @author Sergio Lissner
 * Date: 12/17/2026
 */
@SpringJUnitWebConfig(SsoEmulatorRestControllerTest.Config.class)
@Execution(ExecutionMode.SAME_THREAD)
public class SsoEmulatorRestControllerTest {

    private static final String USERS = SsoEmulatorRestController.BASE + "/users";

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    static class Config {
        @Bean EmulatedUsers emulatedUsers() { return new EmulatedUsers(); }
        @Bean SsoEmulatorRestController ssoEmulatorRestController(EmulatedUsers emulatedUsers) {
            return new SsoEmulatorRestController(emulatedUsers);
        }
        /**
         * MH's rules for these paths (MultiHttpSecurityConfig): /rest/** authenticated, stateless; and its entry point
         * with password sign-in off, as in the AWS assemblies - 401.
         */
        @Bean SecurityFilterChain chain(HttpSecurity http) {
            http.csrf(AbstractHttpConfigurer::disable)
                    .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                    .authorizeHttpRequests(r -> r
                            .requestMatchers("/rest/**").authenticated()
                            .anyRequest().denyAll());
            return http.build();
        }
    }

    @Autowired private WebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    public void setUp() {
        mvc = webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    public void test_theManagementAdminAddsAPersonAndReadsThemAll() throws Exception {
        final MockHttpServletResponse added = call(json(post(USERS),
                "{\"username\":\"user3a\",\"password\":\"pw-3\",\"group\":\"" + EmulatedUsers.COMPANY_2_ADMINS_GROUP + "\"}"), account(1, "ROLE_MAIN_ADMIN"));

        final String body = added.getContentAsString();
        assertEquals(200, added.getStatus(), body);
        assertEquals("{\"username\":\"user3a\",\"nameId\":\"user3a@mh-emulator.local\",\"group\":\"mh-emulator-company-2-admins\"}",
                body, "PHASE 079-EMU: never the password");

        final MockHttpServletResponse list = call(get(USERS), account(1, "ROLE_MAIN_OPERATOR"));
        assertEquals(200, list.getStatus());
        assertTrue(list.getContentAsString().contains("\"username\":\"user3a\""));
        assertTrue(list.getContentAsString().contains("\"username\":\"qqq\""));
        assertFalse(list.getContentAsString().contains("123"), "PHASE 079-EMU: no password listed");
    }

    @Test
    public void test_aCompany2AdminIsRefused() throws Exception {
        final Account admin2 = account(2, "ROLE_ADMIN");

        assertEquals(403, call(get(USERS), admin2).getStatus());
        assertEquals(403, call(json(post(USERS), "{\"username\":\"user3b\",\"password\":\"pw\",\"group\":\"g\"}"), admin2).getStatus());
        assertEquals(401, call(get(USERS), null).getStatus());
    }

    @Test
    public void test_anOperatorReadsButDoesntAdd() throws Exception {
        assertEquals(403, call(json(post(USERS), "{\"username\":\"user3c\",\"password\":\"pw\",\"group\":\"g\"}"),
                account(1, "ROLE_MAIN_OPERATOR")).getStatus());
    }

    @Test
    public void test_aDuplicateOrInvalidPersonIsRefused() throws Exception {
        final Account main = account(1, "ROLE_MAIN_ADMIN");

        final MockHttpServletResponse duplicate = call(json(post(USERS), "{\"username\":\"qqq\",\"password\":\"pw\",\"group\":\"g\"}"), main);
        assertEquals(409, duplicate.getStatus());
        assertTrue(duplicate.getContentAsString().contains("\"error\":\"user-exists\""));

        final MockHttpServletResponse invalid = call(json(post(USERS), "{\"username\":\"User 3\",\"password\":\"pw\",\"group\":\"g\"}"), main);
        assertEquals(400, invalid.getStatus());
        assertTrue(invalid.getContentAsString().contains("\"error\":\"invalid-user\""));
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
