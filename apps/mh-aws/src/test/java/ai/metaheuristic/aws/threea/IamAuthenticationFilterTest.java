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
import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 20 - the {@code iam} filter: a mapped role gets its company and roles, as its external account
 * ({@code MANAGED_BY} = {@code iam}) created at its first request; an unmapped role, a refused signature, a disabled
 * account are a 401 with an {@code AUTH_FAILURE}; a role of several companies names one in {@code X-MH-Company};
 * {@code ROLE_SERVER_REST_ACCESS} stays in the management company; any other scheme passes untouched.
 *
 * <p>The real verifier over a fake STS, the mappings and accounts in memory. No doubles.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class IamAuthenticationFilterTest {

    /** The role's external accounts in memory, as ExternalAccountService keeps them. */
    static final class Accounts implements IamAuthenticationFilter.ExternalAccounts {
        final Map<String, Account> bySubjectAndCompany = new ConcurrentHashMap<>();
        final AtomicLong ids = new AtomicLong(700);

        @Override
        public Account findOrCreate(String roleArn, long companyUniqueId, String roles) {
            return bySubjectAndCompany.computeIfAbsent(roleArn + "|" + companyUniqueId, k -> {
                final Account a = new Account();
                a.id = ids.incrementAndGet();
                a.username = "iam-" + companyUniqueId + "-" + a.id;
                a.companyId = companyUniqueId;
                a.roles = roles;
                a.managedBy = "iam";
                a.extSubject = roleArn;
                a.enabled = true;
                a.accountNonExpired = true;
                a.accountNonLocked = true;
                a.credentialsNonExpired = true;
                return a;
            });
        }
    }

    private record Run(MockHttpServletResponse response, @Nullable Authentication authentication, boolean passed) {}

    private final IamTestSigning.MovableClock clock = new IamTestSigning.MovableClock(IamTestSigning.T0);
    private final IamTestSigning.FakeSts sts = new IamTestSigning.FakeSts();
    private final List<IamRoleMapping> mappings = new CopyOnWriteArrayList<>();
    private final Accounts accounts = new Accounts();
    private final List<MhAuditEvent> audit = new CopyOnWriteArrayList<>();
    private final IamAuthenticationFilter filter = new IamAuthenticationFilter(
            new IamRequestVerifier(IamTestSigning.STS, IamTestSigning.DISPATCHER, sts, clock),
            roleArn -> mappings.stream().filter(m -> m.roleArn.equals(roleArn)).toList(),
            accounts, audit::add, clock);

    @Test
    public void test_aMappedRoleGetsItsCompanyAndRoles() throws Exception {
        mapping(1, "ROLE_SERVER_REST_ACCESS, ROLE_ASSET_REST_ACCESS");

        final Run run = run(signedHeader(), null);

        assertTrue(run.passed(), "PHASE #20: authenticated, the request goes on");
        assertEquals(200, run.response().getStatus());
        final IamAuthentication authentication = assertInstanceOf(IamAuthentication.class, run.authentication());
        assertEquals("iam", authentication.mechanism());
        final Account principal = authentication.getPrincipal();
        assertEquals(1L, principal.companyId);
        assertEquals(IamTestSigning.PROCESSOR_ROLE, principal.extSubject, "PHASE #20: the role ARN is the subject");
        assertEquals("iam", principal.managedBy);
        assertNull(principal.password);
        assertEquals(Set.of("ROLE_SERVER_REST_ACCESS", "ROLE_ASSET_REST_ACCESS"), authorities(authentication), "PHASE #20: as rest_user today");
        assertEquals(1, accounts.bySubjectAndCompany.size(), "PHASE #20: one external account per (role ARN, company)");
        assertTrue(audit.isEmpty(), "a successful authentication of an ordinary request is not an event");
    }

    @Test
    public void test_anUnmappedRoleIsRefused() throws Exception {
        final Run run = run(signedHeader(), null);

        assertRefused(run, "no-mapping", IamTestSigning.PROCESSOR_ROLE);
        assertTrue(accounts.bySubjectAndCompany.isEmpty(), "no account for a role MH doesn't know");
    }

    @Test
    public void test_aRefusedSignatureIsRefused() throws Exception {
        mapping(1, "ROLE_SERVER_REST_ACCESS");
        final String forOther = IamTestSigning.header(IamTestSigning.provider(clock), "https://other.079-iam.test");

        assertRefused(run(forOther, null), "other-server-id", null);
        sts.status = 403;
        assertRefused(run(signedHeader(), null), "sts-refused", null);
        assertRefused(run("MH-AWS-IAM not-base64", null), "malformed", null);
    }

    @Test
    public void test_aRoleOfSeveralCompaniesNamesOne() throws Exception {
        mapping(1, "ROLE_SERVER_REST_ACCESS");
        mapping(2, "ROLE_DATA");

        assertRefused(run(signedHeader(), null), "ambiguous-mapping", IamTestSigning.PROCESSOR_ROLE);

        final Run two = run(signedHeader(), "2");
        assertTrue(two.passed());
        assertEquals(2L, assertInstanceOf(IamAuthentication.class, two.authentication()).getPrincipal().companyId);
        assertEquals(Set.of("ROLE_DATA"), authorities(two.authentication()));

        assertRefused(run(signedHeader(), "3"), "no-mapping", IamTestSigning.PROCESSOR_ROLE);
        assertRefused(run(signedHeader(), "two"), "malformed-company", IamTestSigning.PROCESSOR_ROLE);
    }

    @Test
    public void test_serverRestAccessStaysInTheManagementCompany() throws Exception {
        mapping(2, "ROLE_SERVER_REST_ACCESS, ROLE_DATA");

        final Run run = run(signedHeader(), null);

        assertTrue(run.passed());
        assertEquals(Set.of("ROLE_DATA"), authorities(run.authentication()), "the rule of a password account too");
    }

    @Test
    public void test_aDisabledAccountIsRefused() throws Exception {
        mapping(1, "ROLE_SERVER_REST_ACCESS");
        accounts.findOrCreate(IamTestSigning.PROCESSOR_ROLE, 1, "ROLE_SERVER_REST_ACCESS").enabled = false;

        assertRefused(run(signedHeader(), null), "account-disabled", IamTestSigning.PROCESSOR_ROLE);
        assertEquals(1L, audit.getFirst().companyUniqueId());
        assertNotNull(audit.getFirst().accountId());
    }

    @Test
    public void test_otherSchemesPassUntouched() throws Exception {
        for (String header : List.of("Basic cmVzdF91c2VyOnF3ZQ==", "Bearer x.y.z")) {
            final Run run = run(header, null);
            assertTrue(run.passed(), header);
            assertNull(run.authentication(), header);
        }
        final Run none = run(null, null);
        assertTrue(none.passed());
        assertTrue(audit.isEmpty());
        assertTrue(sts.received.isEmpty());
    }

    // ---------------------------------------------------------------------------------------------------------

    private String signedHeader() {
        return IamTestSigning.header(IamTestSigning.provider(clock), IamTestSigning.DISPATCHER);
    }

    private void mapping(long company, String roles) {
        final IamRoleMapping m = new IamRoleMapping();
        m.id = (long) mappings.size() + 1;
        m.roleArn = IamTestSigning.PROCESSOR_ROLE;
        m.companyId = company;
        m.roles = roles;
        m.createdOn = 1L;
        mappings.add(m);
    }

    private Run run(@Nullable String authorization, @Nullable String company) throws Exception {
        final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/rest/v1/srv-v2/x");
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        if (company != null) {
            request.addHeader(IamAuthenticationFilter.COMPANY_HEADER, company);
        }
        final MockHttpServletResponse response = new MockHttpServletResponse();
        final AtomicReference<@Nullable Authentication> seen = new AtomicReference<>();
        final AtomicReference<Boolean> passed = new AtomicReference<>(false);
        try {
            filter.doFilter(request, response, (req, res) -> {
                passed.set(true);
                seen.set(SecurityContextHolder.getContext().getAuthentication());
            });
        }
        finally {
            SecurityContextHolder.clearContext();
        }
        return new Run(response, seen.get(), passed.get());
    }

    private void assertRefused(Run run, String reason, @Nullable String subject) {
        assertFalse(run.passed(), reason + ": the request goes no further");
        assertEquals(401, run.response().getStatus(), reason);
        assertEquals("MH-AWS-IAM", run.response().getHeader("WWW-Authenticate"), reason);
        final MhAuditEvent event = audit.getLast();
        assertEquals(MhAuditEventType.AUTH_FAILURE, event.type());
        assertEquals("iam", event.mechanism());
        assertEquals(reason, event.details().get("reason"));
        assertEquals(subject, event.subject());
    }

    private static Set<String> authorities(@Nullable Authentication authentication) {
        assertNotNull(authentication);
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }
}
