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
import ai.metaheuristic.threea.spi.MhAuditEventType;
import jakarta.servlet.FilterChain;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 10 - {@link SsoBearerTokenFilter}: a valid session token authenticates the request as the account
 * with its group's company and roles; an expired, foreign or misused token, a disabled account, a deleted mapping, a
 * disabled provider is a 401; a request without a bearer token passes untouched.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class SsoBearerTokenFilterTest {

    private static final TestIdp IDP = new TestIdp("https://idp-bearer.079.test");

    private static final class Fixture {
        final TestDispatcherData data = new TestDispatcherData();
        final TestDispatcherData.MovableClock clock = new TestDispatcherData.MovableClock();
        final BearerTokenService tokens = new BearerTokenService(clock);
        final SsoBearerTokenFilter filter = data.bearerFilter(tokens);
        final SsoSessions sessions = data.sessions(tokens);

        Fixture() {
            data.provider(1, IDP, "079.test");
        }

        String signIn(String subject, String group) {
            return ((SsoSessions.Token) sessions.signedIn(subject, 1, Set.of(group))).token();
        }

        /** Runs the filter; what the rest of the chain saw as the authentication, or null when it wasn't reached. */
        Result run(@Nullable String authorization) throws Exception {
            final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/rest/v1/user");
            if (authorization != null) {
                request.addHeader("Authorization", authorization);
            }
            final MockHttpServletResponse response = new MockHttpServletResponse();
            final AtomicReference<@Nullable Authentication> seen = new AtomicReference<>();
            final AtomicReference<Boolean> reached = new AtomicReference<>(false);
            final FilterChain rest = (rq, rs) -> {
                reached.set(true);
                seen.set(SecurityContextHolder.getContext().getAuthentication());
            };
            try {
                filter.doFilter(request, response, rest);
            }
            finally {
                SecurityContextHolder.clearContext();
            }
            return new Result(response, reached.get(), seen.get());
        }
    }

    private record Result(MockHttpServletResponse response, boolean reached, @Nullable Authentication authentication) {}

    @Test
    public void test_sessionTokenAuthenticatesAsTheAccountWithItsGroupsCompanyAndRoles() throws Exception {
        final Fixture f = new Fixture();
        f.data.mapping(1, "mh-admins-2", 2, "ROLE_ADMIN, ROLE_DATA");

        final Result r = f.run("Bearer " + f.signIn("ann@079.test", "mh-admins-2"));

        assertTrue(r.reached());
        final SsoAuthentication a = assertInstanceOf(SsoAuthentication.class, r.authentication());
        final Account principal = a.getPrincipal();
        assertEquals(2L, principal.companyId, "PHASE #10: the request carries the group's company");
        assertEquals(Set.of("ROLE_ADMIN", "ROLE_DATA"), authorities(a), "PHASE #10: and its roles");
        assertEquals("ann@079.test", principal.extSubject);
        assertNull(principal.password);
        assertEquals("sso", a.mechanism());
        assertTrue(a.isAuthenticated());
    }

    @Test
    public void test_principalIsACopyNotTheRow() throws Exception {
        final Fixture f = new Fixture();
        f.data.mapping(1, "g", 2, "ROLE_DATA");
        final String token = f.signIn("ben@079.test", "g");
        final Account row = f.data.accounts.values().iterator().next();

        final Account principal = ((SsoAuthentication) f.run("Bearer " + token).authentication()).getPrincipal();

        assertNotSame(row, principal);
    }

    @Test
    public void test_serverRestAccessOnlyInTheManagementCompany() throws Exception {
        final Fixture f = new Fixture();
        f.data.mapping(1, "processors-1", 1, "ROLE_SERVER_REST_ACCESS, ROLE_ASSET_REST_ACCESS");
        f.data.mapping(1, "processors-2", 2, "ROLE_SERVER_REST_ACCESS, ROLE_DATA");

        assertEquals(Set.of("ROLE_SERVER_REST_ACCESS", "ROLE_ASSET_REST_ACCESS"),
                authorities(f.run("Bearer " + f.signIn("cid@079.test", "processors-1")).authentication()));
        assertEquals(Set.of("ROLE_DATA"), authorities(f.run("Bearer " + f.signIn("cid@079.test", "processors-2")).authentication()),
                "PHASE #10: the rule a password account follows too");
    }

    @Test
    public void test_requestWithoutABearerTokenPassesUntouched() throws Exception {
        final Fixture f = new Fixture();

        for (String header : new String[]{null, "Basic cmVzdF91c2VyOjEyMw==", "Bearerish x"}) {
            final Result r = f.run(header);
            assertTrue(r.reached(), () -> "passes: " + header);
            assertNull(r.authentication());
            assertEquals(200, r.response().getStatus());
        }
        assertTrue(f.data.audit.isEmpty());
    }

    @Test
    public void test_expiredTokenIsRefused() throws Exception {
        final Fixture f = new Fixture();
        f.data.mapping(1, "g", 2, "ROLE_DATA");
        final String token = f.signIn("dee@079.test", "g");

        f.clock.advance(Duration.ofHours(1).plusSeconds(1));

        assertRefused(f, "Bearer " + token, "invalid-token");
    }

    @Test
    public void test_tokenOfAnotherKeyOrASelectionTokenIsRefused() throws Exception {
        final Fixture f = new Fixture();
        f.data.mapping(1, "g", 2, "ROLE_DATA");
        final String foreign = new BearerTokenService(f.clock).issueSession(new BearerTokenService.Session(1L, 2L, 3L));
        final String selection = f.tokens.issueSelection("eve@079.test", 1L, java.util.List.of(new BearerTokenService.Choice(3L, 2L, "c", "r")));

        assertRefused(f, "Bearer " + foreign, "invalid-token");
        assertRefused(f, "bearer " + selection, "invalid-token");
        assertRefused(f, "Bearer ", "invalid-token");
    }

    @Test
    public void test_whatTheTokenNamesMustStillHold() throws Exception {
        final Fixture f = new Fixture();
        final SsoGroupMapping m = f.data.mapping(1, "g", 2, "ROLE_DATA");

        final String disabledAccount = f.signIn("fay@079.test", "g");
        f.data.accounts.values().stream().filter(a -> "fay@079.test".equals(a.extSubject)).findFirst().orElseThrow().enabled = false;
        assertRefused(f, "Bearer " + disabledAccount, "account-disabled");

        final String deletedAccount = f.signIn("gil@079.test", "g");
        f.data.accounts.values().removeIf(a -> "gil@079.test".equals(a.extSubject));
        assertRefused(f, "Bearer " + deletedAccount, "account-gone");

        final String mappingGone = f.signIn("hal@079.test", "g");
        f.data.mappings.remove(m.id);
        assertRefused(f, "Bearer " + mappingGone, "mapping-gone");

        final SsoGroupMapping again = f.data.mapping(1, "g2", 2, "ROLE_DATA");
        final String providerDisabled = f.signIn("ida@079.test", "g2");
        f.data.providers.get(1L).enabled = false;
        assertRefused(f, "Bearer " + providerDisabled, "provider-disabled");
        f.data.providers.get(1L).enabled = true;

        final String moved = f.signIn("jo@079.test", "g2");
        f.data.accounts.values().stream().filter(a -> "jo@079.test".equals(a.extSubject)).findFirst().orElseThrow().companyId = 3L;
        assertRefused(f, "Bearer " + moved, "account-mismatch");
        assertNotNull(again);
    }

    private static void assertRefused(Fixture f, String authorization, String reason) throws Exception {
        final int before = f.data.audit(MhAuditEventType.AUTH_FAILURE).size();
        final Result r = f.run(authorization);
        assertFalse(r.reached(), () -> "refused, " + reason);
        assertEquals(401, r.response().getStatus());
        assertEquals("Bearer error=\"invalid_token\"", r.response().getHeader("WWW-Authenticate"));
        final var failures = f.data.audit(MhAuditEventType.AUTH_FAILURE);
        assertEquals(before + 1, failures.size());
        assertEquals(reason, failures.getLast().details().get("reason"));
        assertEquals("sso", failures.getLast().mechanism());
    }

    private static Set<String> authorities(@Nullable Authentication a) {
        assertNotNull(a);
        return a.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }
}
