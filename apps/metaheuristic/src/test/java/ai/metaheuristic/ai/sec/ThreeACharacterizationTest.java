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

package ai.metaheuristic.ai.sec;

import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.MhSharedItTest;
import ai.metaheuristic.ai.SharedItEnv;
import ai.metaheuristic.ai.dispatcher.account.AccountTxService;
import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.ai.dispatcher.data.AccountData;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.OperationStatusRest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import jakarta.servlet.ServletException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/**
 * Plan 079, Phase 1 - characterization of MH's 3A (authentication, authorization) as it is before any 3A code moves
 * behind the SPI: {@link CustomUserDetails} for the master admin, DB accounts, the standalone REST user and the
 * removal of {@code ROLE_SERVER_REST_ACCESS} outside the management company; HTTP Basic through the real filter
 * chain; every URL rule of {@link MultiHttpSecurityConfig#restFilterChain}; the answer of
 * {@code GET /rest/v1/user}.
 *
 * <p>Real Spring context and real H2 of UT harness V3 - the accounts {@code rest_user} and {@code qqq} come from
 * MH's own Liquibase seed. No doubles, per RULE-NO-MOCKITO.md.
 *
 * <p>Paths a rule lets through are probed where no handler exists, so the answer is the dispatcher's 404 and
 * nothing but the security chain decides it: 404 = let through, 401 = no authentication, 403 = denied.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ThreeACharacterizationTest extends MhSharedItTest {

    private static final String PASSWORD_OF_SEEDED_ACCOUNTS = "123";
    private static final String FACTOR_PASSWORD = "FACTOR_PASSWORD";

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired private CustomUserDetails customUserDetails;
    @Autowired private AdditionalCustomUserDetails additionalCustomUserDetails;
    @Autowired private AccountTxService accountTxService;
    @Autowired private Globals globals;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;

    @BeforeEach
    public void setupMockMvc() {
        mockMvc = webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
    }

    // ---------------------------------------------------------------------------------------------------------
    // CustomUserDetails
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void test_masterAdminIsAVirtualAccountOfTheManagementCompany() {
        final String masterUsername = globals.dispatcher.masterUsername;
        assertNotNull(masterUsername, "PHASE #1: the test configuration names a master admin");

        final Account account = (Account) customUserDetails.loadUserByUsername(masterUsername);

        assertEquals(CustomUserDetails.MAIN_USER_ID, account.id, "PHASE #1: the master admin carries the virtual id");
        assertEquals(1L, account.companyId, "PHASE #1: the master admin belongs to the management company");
        assertEquals(masterUsername, account.username);
        assertEquals(globals.dispatcher.masterPassword, account.password, "PHASE #1: the password is the configured hash");
        assertEquals(Set.of(SecConsts.ROLE_MAIN_ADMIN), authoritiesOf(account), "PHASE #1: ROLE_MAIN_ADMIN only");
        assertTrue(account.enabled && account.accountNonExpired && account.accountNonLocked && account.credentialsNonExpired);
    }

    @Test
    public void test_complexUsernameIsCutAtTheLastEqualsSign() {
        final String masterUsername = globals.dispatcher.masterUsername;
        assertNotNull(masterUsername);

        final Account account = (Account) customUserDetails.loadUserByUsername(masterUsername + "=processor-42");

        assertEquals(CustomUserDetails.MAIN_USER_ID, account.id, "PHASE #1: '<user>=<suffix>' resolves <user>");
    }

    @Test
    public void test_dbAccountOfCompany2() {
        final Account account = (Account) customUserDetails.loadUserByUsername("qqq");

        assertEquals(2L, account.companyId, "PHASE #1: qqq is seeded into company 2");
        assertEquals(Set.of(SecConsts.ROLE_ADMIN), authoritiesOf(account));
        assertNotEquals(CustomUserDetails.MAIN_USER_ID, account.id);
    }

    @Test
    public void test_restUserComesFromTheDbWhenNotStandalone() {
        assertFalse(globals.standalone.active, "PHASE #1: the test context is not standalone");

        final Account account = (Account) customUserDetails.loadUserByUsername("rest_user");

        assertNotSame(additionalCustomUserDetails.restUserAccount, account, "PHASE #1: the DB account, not the virtual one");
        assertEquals(1L, account.companyId);
        assertEquals(Set.of(SecConsts.ROLE_ASSET_REST_ACCESS, SecConsts.ROLE_SERVER_REST_ACCESS), authoritiesOf(account));
    }

    @Test
    public void test_restUserIsTheVirtualAccountWhenStandalone() {
        final boolean before = globals.standalone.active;
        globals.standalone.active = true;
        try {
            final UserDetails account = customUserDetails.loadUserByUsername("rest_user");

            assertSame(additionalCustomUserDetails.restUserAccount, account, "PHASE #1: standalone serves the in-memory account");
            final Account acc = (Account) account;
            assertEquals(Integer.MAX_VALUE - 6L, acc.id);
            assertEquals(1L, acc.companyId);
            assertEquals(Set.of(SecConsts.ROLE_SERVER_REST_ACCESS, SecConsts.ROLE_ASSET_REST_ACCESS), authoritiesOf(acc));
        }
        finally {
            globals.standalone.active = before;
        }
    }

    @Test
    public void test_serverRestAccessIsRemovedOutsideTheManagementCompany() {
        final String username = SharedItEnv.uniqueCode("threea-c2");
        final OperationStatusRest status = accountTxService.addAccount(
                new AccountData.NewAccount(username, "pwd-1", "pwd-1", "3A characterization"), 2L,
                SecConsts.ROLE_ADMIN + ", " + SecConsts.ROLE_SERVER_REST_ACCESS);
        assertEquals(EnumsApi.OperationStatus.OK, status.status, "PHASE #1: fixture account created: " + status.getErrorMessagesAsStr());

        final Account account = (Account) customUserDetails.loadUserByUsername(username);

        assertEquals(2L, account.companyId);
        assertEquals(Set.of(SecConsts.ROLE_ADMIN), authoritiesOf(account), "PHASE #2: ROLE_SERVER_REST_ACCESS removed for company 2");
    }

    @Test
    public void test_unknownAndBlankUsernamesAreNotFound() {
        assertThrows(UsernameNotFoundException.class, () -> customUserDetails.loadUserByUsername(SharedItEnv.uniqueCode("no-such-user")));
        assertThrows(UsernameNotFoundException.class, () -> customUserDetails.loadUserByUsername("  "));
        assertThrows(UsernameNotFoundException.class, () -> customUserDetails.loadUserByUsername("=suffix-only"));
    }

    // ---------------------------------------------------------------------------------------------------------
    // HTTP Basic
    // ---------------------------------------------------------------------------------------------------------

    /**
     * The chain's {@code httpBasic(withDefaults())} authenticates through the global AuthenticationManager, which
     * Spring Security builds from THE UserDetailsService bean. The shared harness context holds two -
     * {@link CustomUserDetails} and {@code SpringSecurityWebAuxTestConfig}'s {@code @Primary} one - and Spring Security
     * then builds none ("Found 2 UserDetailsService beans ... Global Authentication Manager will not use a
     * UserDetailsService for username/password login"), so no Basic credential signs anyone in here. In production
     * {@link CustomUserDetails} is the only one: {@link #test_basicLoginAsProductionComposesIt} covers that path.
     */
    @Test
    public void test_basicLoginThroughTheChainNeedsASingleUserDetailsService() throws Exception {
        status(get("/rest/v1/user").with(httpBasic("qqq", PASSWORD_OF_SEEDED_ACCOUNTS)), 401);
        status(get("/rest/v1/user").with(httpBasic(globals.dispatcher.masterUsername, PASSWORD_OF_SEEDED_ACCOUNTS)), 401);
        status(get("/rest/v1/no-such-endpoint").with(httpBasic("rest_user", PASSWORD_OF_SEEDED_ACCOUNTS)), 401);
        status(get("/rest/v1/user").with(httpBasic("qqq", "wrong-password")), 401);
    }

    /**
     * What Spring Security composes for Basic when {@link CustomUserDetails} is the only UserDetailsService - a
     * {@link DaoAuthenticationProvider} over it and the context's {@link PasswordEncoder}. Spring Security 7.2 adds the
     * authority {@code FACTOR_PASSWORD} to every authentication it makes, beside the account's roles - and
     * {@code GET /rest/v1/user} passes the authentication's authorities to the UI as they are.
     */
    @Test
    public void test_basicLoginAsProductionComposesIt() {
        final DaoAuthenticationProvider provider = new DaoAuthenticationProvider(customUserDetails);
        provider.setPasswordEncoder(passwordEncoder);

        final Authentication qqq = provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("qqq", PASSWORD_OF_SEEDED_ACCOUNTS));
        assertInstanceOf(Account.class, qqq.getPrincipal(), "PHASE #1: the principal is an Account");
        assertEquals(2L, ((Account) qqq.getPrincipal()).companyId);
        assertEquals(Set.of(FACTOR_PASSWORD, SecConsts.ROLE_ADMIN), authoritiesOf(qqq));

        final Authentication master = provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(globals.dispatcher.masterUsername, PASSWORD_OF_SEEDED_ACCOUNTS));
        assertEquals(CustomUserDetails.MAIN_USER_ID, ((Account) master.getPrincipal()).id);
        assertEquals(Set.of(FACTOR_PASSWORD, SecConsts.ROLE_MAIN_ADMIN), authoritiesOf(master));

        final Authentication restUser = provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("rest_user", PASSWORD_OF_SEEDED_ACCOUNTS));
        assertEquals(1L, ((Account) restUser.getPrincipal()).companyId);
        assertEquals(Set.of(FACTOR_PASSWORD, SecConsts.ROLE_ASSET_REST_ACCESS, SecConsts.ROLE_SERVER_REST_ACCESS), authoritiesOf(restUser));

        assertThrows(BadCredentialsException.class,
                () -> provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("qqq", "wrong-password")));
        assertThrows(BadCredentialsException.class,
                () -> provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(SharedItEnv.uniqueCode("no-such-user"), "x")));
    }

    // ---------------------------------------------------------------------------------------------------------
    // URL rules of restFilterChain
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void test_anonymousPathsArePermitted() throws Exception {
        assertEquals("test-index", status(get("/test-index"), 200));
        assertEquals("Metaheuristic", status(get("/rest/v1/dispatcher/anon/ping"), 200));
        status(get("/rest/v1/dispatcher/anon/no-such-endpoint"), 404);
        status(get("/rest/v1/standalone/anon/no-such-endpoint"), 404);
        status(options("/rest/v1/no-such-endpoint"), 404);
    }

    @Test
    public void test_anonymousIsUnauthorizedEverywhereElse() throws Exception {
        status(get("/rest/v1/no-such-endpoint"), 401);
        status(get("/rest/v1/dispatcher/status/no-such-endpoint"), 401);
        status(get("/rest/v1/mcp/no-such-endpoint"), 401);
        status(get("/ws/no-such-endpoint"), 401);
        status(get("/no-such-path"), 401);
    }

    @Test
    public void test_dispatcherStatusIsMainAdminOnly() throws Exception {
        status(get("/rest/v1/dispatcher/status/no-such-endpoint").with(as(1L, SecConsts.ROLE_MAIN_ADMIN)), 404);
        status(get("/rest/v1/dispatcher/status/no-such-endpoint").with(as(2L, SecConsts.ROLE_ADMIN)), 403);
    }

    @Test
    public void test_mcpIsAdminOnly() throws Exception {
        status(get("/rest/v1/mcp/no-such-endpoint").with(as(2L, SecConsts.ROLE_ADMIN)), 404);
        status(get("/rest/v1/mcp/no-such-endpoint").with(as(2L, "ROLE_DATA")), 403);
        status(get("/rest/v1/mcp/no-such-endpoint").with(as(1L, SecConsts.ROLE_MAIN_ADMIN)), 403);
    }

    @Test
    public void test_restIsAnyAuthenticated() throws Exception {
        status(get("/rest/v1/no-such-endpoint").with(as(2L, "ROLE_DATA")), 404);
        status(post("/rest/v1/no-such-endpoint").with(as(2L, "ROLE_DATA")), 404);
    }

    @Test
    public void test_wsIsServerRestAccessOnly() throws Exception {
        status(get("/ws/no-such-endpoint").with(as(1L, SecConsts.ROLE_SERVER_REST_ACCESS)), 404);
        status(get("/ws/no-such-endpoint").with(as(2L, SecConsts.ROLE_ADMIN)), 403);
    }

    @Test
    public void test_everythingElseIsDenied() throws Exception {
        status(get("/no-such-path").with(as(1L, SecConsts.ROLE_MAIN_ADMIN)), 403);
    }

    // ---------------------------------------------------------------------------------------------------------
    // GET /rest/v1/user
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void test_userAnswerNamesAccountCompanyAuthoritiesAndProfiles() throws Exception {
        final Account qqq = accountTxService.findByUsername("qqq");
        assertNotNull(qqq);
        final UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                qqq, null, List.of(new SimpleGrantedAuthority(SecConsts.ROLE_ADMIN)));

        final String answer = status(get("/rest/v1/user").with(authentication(auth)), 200);

        assertEquals("qqq", JsonPath.read(answer, "$.username"));
        assertEquals("admin for company #1", JsonPath.read(answer, "$.publicName"));
        assertEquals(2, ((Number) JsonPath.read(answer, "$.companyId")).intValue());
        final List<String> authorities = JsonPath.read(answer, "$.authorities[*].authority");
        assertEquals(List.of(SecConsts.ROLE_ADMIN), authorities);
        final List<String> profiles = JsonPath.read(answer, "$.profiles");
        assertTrue(profiles.contains("dispatcher"), "profiles: " + profiles);
    }

    /**
     * Plan 079, Phase 4: an Authentication that is not a password one - an SSO or IAM sign-in - whose principal is an
     * Account.
     */
    @Test
    public void test_userAnswerForANonPasswordAuthentication() throws Exception {
        final Account qqq = accountTxService.findByUsername("qqq");
        assertNotNull(qqq);
        final PreAuthenticatedAuthenticationToken auth = new PreAuthenticatedAuthenticationToken(
                qqq, null, List.of(new SimpleGrantedAuthority(SecConsts.ROLE_ADMIN)));

        final String answer = status(get("/rest/v1/user").with(authentication(auth)), 200);

        assertEquals("qqq", JsonPath.read(answer, "$.username"), "PHASE #1: the same answer a password sign-in gets");
        assertEquals("admin for company #1", JsonPath.read(answer, "$.publicName"));
        assertEquals(2, ((Number) JsonPath.read(answer, "$.companyId")).intValue());
        final List<String> authorities = JsonPath.read(answer, "$.authorities[*].authority");
        assertEquals(List.of(SecConsts.ROLE_ADMIN), authorities, "PHASE #2: the authorities of the Authentication");
    }

    /**
     * Plan 079, Phase 6: the password accounts come from the self-hosted DML changelog (srv's tests list a copy of it),
     * which runs after MH's changeset 00010 created the tables - on the harness's empty H2 it really runs, not only
     * marks itself as run.
     */
    @Test
    public void test_selfHostedChangelogSeedsThePasswordAccountsAfterMhsDdl() {
        final List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "select ID, ORDEREXECUTED, EXECTYPE from DATABASECHANGELOG " +
                "where ID in ('00010-init-commit', 'self-hosted-password-accounts-h2') order by ORDEREXECUTED");

        assertEquals(2, rows.size(), "PHASE #1: both changesets recorded: " + rows);
        assertEquals("00010-init-commit", rows.get(0).get("ID"), "PHASE #1: MH's DDL first: " + rows);
        assertEquals("self-hosted-password-accounts-h2", rows.get(1).get("ID"));
        assertEquals("EXECUTED", rows.get(1).get("EXECTYPE"), "PHASE #2: an empty database runs the seeds: " + rows);

        final Account restUser = accountTxService.findByUsername("rest_user");
        assertNotNull(restUser, "PHASE #3: rest_user seeded");
        assertEquals(1L, restUser.companyId);
        final Account qqq = accountTxService.findByUsername("qqq");
        assertNotNull(qqq, "PHASE #3: qqq seeded");
        assertEquals(2L, qqq.companyId);
    }

    // ---------------------------------------------------------------------------------------------------------

    private String status(MockHttpServletRequestBuilder request, int expected) throws Exception {
        final MvcResult result = mockMvc.perform(request).andReturn();
        assertEquals(expected, result.getResponse().getStatus(),
                "status of " + result.getRequest().getMethod() + " " + result.getRequest().getRequestURI());
        return result.getResponse().getContentAsString();
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor as(Long companyId, String role) {
        final Account account = new Account();
        account.setId(SharedItEnv.uniqueLong());
        account.setCompanyId(companyId);
        account.setUsername(SharedItEnv.uniqueCode("threea-principal"));
        account.setPassword("n/a");
        account.setEnabled(true);
        account.setAccountNonExpired(true);
        account.setAccountNonLocked(true);
        account.setCredentialsNonExpired(true);
        account.setRoles(role);
        return authentication(new UsernamePasswordAuthenticationToken(account, null, account.getAuthorities()));
    }

    private static Set<String> authoritiesOf(Account account) {
        return account.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }

    private static Set<String> authoritiesOf(Authentication authentication) {
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }
}
