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

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.MhSharedItTest;
import ai.metaheuristic.ai.SharedItEnv;
import ai.metaheuristic.ai.dispatcher.account.AccountTxService;
import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.ai.dispatcher.data.AccountData;
import ai.metaheuristic.api.EnumsApi;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DefaultAuthenticationEventPublisher;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/**
 * Plan 079, Phase 7 - the 3A audit of the {@code local} implementation: each event type reaches the {@code mh.audit}
 * log with its subject and company. Real Spring context, real H2 (UT harness V3); the audit is read where it really
 * lands - the log category - through a logback ListAppender, filtered by a subject unique to the {@code @Test}.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ThreeAAuditTest extends MhSharedItTest {

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired private ApplicationContext applicationContext;
    @Autowired private CustomUserDetails customUserDetails;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private AccountTxService accountTxService;

    private MockMvc mockMvc;
    private Logger auditLogger;
    private ListAppender<ILoggingEvent> audit;

    @BeforeEach
    public void setup() {
        mockMvc = webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        auditLogger = (Logger) LoggerFactory.getLogger(LogAuditSink.AUDIT_LOGGER);
        audit = new ListAppender<>();
        audit.start();
        auditLogger.addAppender(audit);
    }

    @AfterEach
    public void detachAudit() {
        auditLogger.detachAppender(audit);
        audit.stop();
    }

    /**
     * Spring Security publishes the failure of the AuthenticationManager it builds for HTTP Basic; here that manager is
     * composed as production composes it over CustomUserDetails, the context's PasswordEncoder and the context as the
     * event publisher (the harness context holds two UserDetailsServices, so its chain has no Basic manager to fail).
     */
    @Test
    public void test_authFailure() {
        final String username = SharedItEnv.uniqueCode("threea-audit-failure");
        final DaoAuthenticationProvider provider = new DaoAuthenticationProvider(customUserDetails);
        provider.setPasswordEncoder(passwordEncoder);
        final ProviderManager manager = new ProviderManager(provider);
        manager.setAuthenticationEventPublisher(new DefaultAuthenticationEventPublisher(applicationContext));

        assertThrows(BadCredentialsException.class,
                () -> manager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(username, "secret-of-the-test-737")));

        final List<String> lines = lines("AUTH_FAILURE", username);
        assertEquals(1, lines.size(), "PHASE #1: one AUTH_FAILURE: " + lines);
        assertTrue(lines.getFirst().contains("mechanism=local"), lines.getFirst());
        assertTrue(lines.getFirst().contains("reason=BadCredentialsException"), lines.getFirst());
        assertFalse(lines.getFirst().contains("secret-of-the-test-737"), "PHASE #2: no credential in the audit: " + lines.getFirst());
    }

    @Test
    public void test_accessDenied() throws Exception {
        final String username = SharedItEnv.uniqueCode("threea-audit-denied");
        final Account principal = principal(username, 2L, "ROLE_DATA");

        final int status = mockMvc.perform(get("/rest/v1/mcp/no-such-endpoint")
                        .with(authentication(new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()))))
                .andReturn().getResponse().getStatus();
        assertEquals(403, status, "PHASE #1: the answer stays 403");

        final List<String> lines = lines("ACCESS_DENIED", username);
        assertEquals(1, lines.size(), "PHASE #2: one ACCESS_DENIED: " + lines);
        assertTrue(lines.getFirst().contains("company=2 "), lines.getFirst());
        assertTrue(lines.getFirst().contains("account=" + principal.id + " "), lines.getFirst());
        assertTrue(lines.getFirst().contains("method=GET"), lines.getFirst());
        assertTrue(lines.getFirst().contains("path=/rest/v1/mcp/no-such-endpoint"), lines.getFirst());
    }

    @Test
    public void test_anonymousIsNotAccessDenied() throws Exception {
        final int before = lines("ACCESS_DENIED", "null").size();
        final int status = mockMvc.perform(get("/rest/v1/mcp/no-such-endpoint")).andReturn().getResponse().getStatus();
        assertEquals(401, status);
        assertEquals(before, lines("ACCESS_DENIED", "null").size(), "an anonymous caller is asked to authenticate, not denied");
    }

    @Test
    public void test_login() throws Exception {
        final Account account = createAccount(SharedItEnv.uniqueCode("threea-audit-login"), SecConsts.ROLE_ADMIN);

        final int status = mockMvc.perform(get("/rest/v1/user")
                        .with(authentication(new UsernamePasswordAuthenticationToken(account, null, account.getAuthorities()))))
                .andReturn().getResponse().getStatus();
        assertEquals(200, status);

        final List<String> lines = lines("LOGIN", account.username);
        assertEquals(1, lines.size(), "PHASE #1: one LOGIN: " + lines);
        assertTrue(lines.getFirst().contains("company=2 "), lines.getFirst());
        assertTrue(lines.getFirst().contains("account=" + account.id + " "), lines.getFirst());
        assertTrue(lines.getFirst().contains("mechanism=local"), lines.getFirst());
    }

    @Test
    public void test_accountChanged() {
        final String username = SharedItEnv.uniqueCode("threea-audit-changed");
        final Account account = createAccount(username, SecConsts.ROLE_ADMIN);

        assertEquals(EnumsApi.OperationStatus.OK, accountTxService.passwordEditFormCommit(account.id, "pwd-2", "pwd-2", 2L).status);
        assertEquals(EnumsApi.OperationStatus.OK, accountTxService.storeRolesForUserById(account.id, "ROLE_OPERATOR", true, 2L).status);
        assertEquals(EnumsApi.OperationStatus.OK, accountTxService.editFormCommit(account.id, "renamed", false, 2L).status);
        assertEquals(EnumsApi.OperationStatus.OK, accountTxService.editFormCommit(account.id, "renamed again", false, 2L).status);

        final List<String> lines = lines("ACCOUNT_CHANGED", username);
        assertEquals(4, lines.size(), "PHASE #1: created, password, roles, disabled - the second edit changes no flag: " + lines);
        assertTrue(lines.get(0).contains("change=created"), lines.get(0));
        assertTrue(lines.get(0).contains("roles=" + SecConsts.ROLE_ADMIN), lines.get(0));
        assertTrue(lines.get(1).contains("change=password"), lines.get(1));
        assertTrue(lines.get(2).contains("change=roles"), lines.get(2));
        assertTrue(lines.get(2).contains("ROLE_OPERATOR"), lines.get(2));
        assertTrue(lines.get(3).contains("change=disabled"), lines.get(3));
        lines.forEach(line -> assertTrue(line.contains("company=2 ") && line.contains("account=" + account.id + " "), line));
        lines.forEach(line -> assertFalse(line.contains("pwd-"), "no password in the audit: " + line));
    }

    // ---------------------------------------------------------------------------------------------------------

    private Account createAccount(String username, String roles) {
        assertEquals(EnumsApi.OperationStatus.OK, accountTxService.addAccount(
                new AccountData.NewAccount(username, "pwd-1", "pwd-1", "3A audit"), 2L, roles).status);
        final Account account = accountTxService.findByUsername(username);
        assertNotNull(account);
        return account;
    }

    private static Account principal(String username, Long companyId, String role) {
        final Account account = new Account();
        account.setId(SharedItEnv.uniqueLong());
        account.setCompanyId(companyId);
        account.setUsername(username);
        account.setPassword("n/a");
        account.setEnabled(true);
        account.setAccountNonExpired(true);
        account.setAccountNonLocked(true);
        account.setCredentialsNonExpired(true);
        account.setRoles(role);
        return account;
    }

    private List<String> lines(String type, String subject) {
        final List<ILoggingEvent> events;
        synchronized (audit) {
            events = List.copyOf(audit.list);
        }
        return events.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.startsWith("type=" + type + " ") && m.contains(" subject=" + subject + " "))
                .toList();
    }
}
