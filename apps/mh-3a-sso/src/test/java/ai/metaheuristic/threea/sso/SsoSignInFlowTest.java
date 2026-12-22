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
import ai.metaheuristic.threea.spi.MhAuditEventType;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpSession;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.saml2.provider.service.authentication.AbstractSaml2AuthenticationRequest;

import java.net.URLDecoder;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 10 - the whole SSO sign-in through the real filters of {@link SsoAuthenticationMechanism}, wired as
 * {@code SsoAutoConfiguration} wires them: the UI's sign-in start with its return URL, the provider's signed response
 * with the person's groups, the browser sent back with a session token, a selection token or an error in the
 * fragment, and REST requests authenticated by the session token with the group's company and roles.
 *
 * <p>No Spring context, no doubles: real SAML responses ({@link TestIdp}), real tokens, the rows in memory
 * ({@link TestDispatcherData}). MH is {@value #MH}, the UI {@value #UI}.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class SsoSignInFlowTest {

    private static final String MH = "https://mh.test";
    private static final String UI = "https://ui.079.test";
    private static final TestIdp IDP = new TestIdp("https://idp-flow.079.test");
    private static final TestIdp OTHER_KEY = new TestIdp("https://idp-flow-other.079.test");

    private static final class Dispatcher {
        final TestDispatcherData data = new TestDispatcherData();
        final BearerTokenService tokens = new BearerTokenService(new TestDispatcherData.MovableClock());
        final SsoSessions sessions = data.sessions(tokens);
        final SsoAuthenticationMechanism mechanism;

        Dispatcher(List<String> corsAllowedOrigins) {
            final DbRelyingPartyRegistrationRepository registrations = new DbRelyingPartyRegistrationRepository(data.enabledProviderById);
            this.mechanism = new SsoAuthenticationMechanism(registrations, data.enabledProviderById,
                    new SsoSuccessHandler(sessions, () -> corsAllowedOrigins, data.audit::add),
                    SsoAuthenticationMechanism.auditingFailureHandler(data.audit::add, () -> corsAllowedOrigins),
                    SsoReturnUrls.captureFilter(registrations, () -> corsAllowedOrigins, data.audit::add),
                    data.bearerFilter(tokens));
            data.provider(41, IDP, "079.test");
        }

        Dispatcher() {
            this(List.of(UI));
        }

        /** Through the mechanism's filters; the authentication the rest of the chain saw, or the chain wasn't reached. */
        Passed run(MockHttpServletRequest request, MockHttpServletResponse response) throws Exception {
            final AtomicReference<@Nullable Authentication> seen = new AtomicReference<>();
            final AtomicReference<Boolean> reached = new AtomicReference<>(false);
            FilterChain chain = (rq, rs) -> {
                reached.set(true);
                seen.set(SecurityContextHolder.getContext().getAuthentication());
            };
            for (Filter filter : mechanism.filters().reversed()) {
                final FilterChain next = chain;
                chain = (rq, rs) -> filter.doFilter(rq, rs, next);
            }
            try {
                chain.doFilter(request, response);
            }
            finally {
                SecurityContextHolder.clearContext();
            }
            return new Passed(reached.get(), seen.get());
        }

        /** The UI sends the browser to the sign-in start; the browser's session. */
        MockHttpSession start(@Nullable String returnUrl) throws Exception {
            final MockHttpServletRequest request = request("GET", "/saml2/authenticate/41");
            final MockHttpSession browser = new MockHttpSession();
            request.setSession(browser);
            if (returnUrl != null) {
                request.addParameter(SsoReturnUrls.PARAMETER, returnUrl);
            }
            final MockHttpServletResponse response = new MockHttpServletResponse();
            run(request, response);
            assertEquals(302, response.getStatus(), "redirected to the provider");
            return browser;
        }

        /** The provider posts its response; where the browser is sent. */
        MockHttpServletResponse respond(String samlResponse, @Nullable HttpSession browser) throws Exception {
            final MockHttpServletRequest request = request("POST", "/login/saml2/sso/41");
            request.addParameter("SAMLResponse", samlResponse);
            if (browser != null) {
                request.setSession(browser);
            }
            final MockHttpServletResponse response = new MockHttpServletResponse();
            assertFalse(run(request, response).reached());
            return response;
        }

        Passed rest(String token) throws Exception {
            final MockHttpServletRequest request = request("GET", "/rest/v1/user");
            request.addHeader("Authorization", "Bearer " + token);
            return run(request, new MockHttpServletResponse());
        }
    }

    private record Passed(boolean reached, @Nullable Authentication authentication) {}

    @Test
    public void test_oneMappedGroupEndsWithATokenThatAuthenticatesRequests() throws Exception {
        final Dispatcher d = new Dispatcher();
        d.data.mapping(41, "mh-data", 2, "ROLE_DATA");
        final MockHttpSession browser = d.start(UI + "/sso");
        final String requestId = sentRequestId(browser);

        final MockHttpServletResponse back = d.respond(
                IDP.signedResponse(acs(), spEntityId(), "ann@079.test", requestId, List.of("mh-data", "everyone")), browser);

        final String token = fragment(back, UI + "/sso", SsoReturnUrls.FRAGMENT_TOKEN);
        assertTrue(browser.isInvalid(), "PHASE #10: the session lived only for the round-trip");

        final Passed rest = d.rest(token);
        assertTrue(rest.reached());
        final SsoAuthentication a = assertInstanceOf(SsoAuthentication.class, rest.authentication());
        assertEquals(2L, a.getPrincipal().companyId, "PHASE #10: requests carry the group's company");
        assertEquals(Set.of("ROLE_DATA"), a.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet()),
                "PHASE #10: and its roles");
        assertEquals("ann@079.test", a.getPrincipal().extSubject);
    }

    @Test
    public void test_twoMappedGroupsEndWithAChoice() throws Exception {
        final Dispatcher d = new Dispatcher();
        final SsoGroupMapping inOne = d.data.mapping(41, "mh-operators", 1, "ROLE_MAIN_OPERATOR");
        final SsoGroupMapping inTwo = d.data.mapping(41, "mh-admins-2", 2, "ROLE_ADMIN");
        final MockHttpSession browser = d.start(UI + "/sso");

        final MockHttpServletResponse back = d.respond(
                IDP.signedResponse(acs(), spEntityId(), "bob@079.test", sentRequestId(browser), List.of("mh-operators", "mh-admins-2")), browser);

        final String selection = fragment(back, UI + "/sso", SsoReturnUrls.FRAGMENT_SELECTION);
        final SsoSelectionController select = new SsoSelectionController(d.sessions);

        final ResponseEntity<SsoSelectionController.SelectResponse> chosen = select.select(new SsoSelectionController.SelectRequest(selection, inTwo.id));
        assertEquals(200, chosen.getStatusCode().value());
        final String token = chosen.getBody().token();
        assertNotNull(token);
        assertEquals(2L, ((SsoAuthentication) d.rest(token).authentication()).getPrincipal().companyId);

        final ResponseEntity<SsoSelectionController.SelectResponse> other = select.select(new SsoSelectionController.SelectRequest(selection, inOne.id));
        assertEquals(1L, ((SsoAuthentication) d.rest(other.getBody().token()).authentication()).getPrincipal().companyId,
                "PHASE #10: switching company = choosing again");

        assertEquals(401, select.select(new SsoSelectionController.SelectRequest("garbage", inOne.id)).getStatusCode().value());
        final ResponseEntity<SsoSelectionController.SelectResponse> foreign = select.select(new SsoSelectionController.SelectRequest(selection, 999L));
        assertEquals(403, foreign.getStatusCode().value());
        assertEquals(SsoSessions.NOT_A_CHOICE, foreign.getBody().error());
    }

    @Test
    public void test_noMappedGroupEndsWithAnError() throws Exception {
        final Dispatcher d = new Dispatcher();
        d.data.mapping(41, "mh-data", 2, "ROLE_DATA");
        final MockHttpSession browser = d.start(UI + "/sso");

        final MockHttpServletResponse back = d.respond(
                IDP.signedResponse(acs(), spEntityId(), "cid@079.test", sentRequestId(browser), List.of("unmapped-1")), browser);

        assertEquals(SsoSessions.NO_MAPPED_GROUP, fragment(back, UI + "/sso", SsoReturnUrls.FRAGMENT_ERROR));
        assertEquals("unmapped-1", d.data.audit(MhAuditEventType.ACCESS_DENIED).getFirst().details().get("groups"));
        assertTrue(d.data.accounts.isEmpty());
    }

    @Test
    public void test_refusedResponseGoesBackWithItsReason() throws Exception {
        final Dispatcher d = new Dispatcher();
        d.data.mapping(41, "mh-data", 2, "ROLE_DATA");
        final MockHttpSession browser = d.start(UI + "/sso");

        final MockHttpServletResponse back = d.respond(
                IDP.responseSignedBy(OTHER_KEY, acs(), spEntityId(), "dee@079.test", sentRequestId(browser), List.of("mh-data")), browser);

        assertEquals("invalid_signature", fragment(back, UI + "/sso", SsoReturnUrls.FRAGMENT_ERROR));
        assertEquals("invalid_signature", d.data.audit(MhAuditEventType.AUTH_FAILURE).getFirst().details().get("reason"));
        assertTrue(d.data.accounts.isEmpty());
    }

    @Test
    public void test_returnUrlOfAnOriginNotListedIsRefused() throws Exception {
        final Dispatcher d = new Dispatcher();
        final MockHttpServletRequest request = request("GET", "/saml2/authenticate/41");
        request.addParameter(SsoReturnUrls.PARAMETER, "https://evil.example/steal");
        final MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(d.run(request, response).reached());

        assertEquals(400, response.getStatus(), "PHASE #10: a return URL outside the allowlist is refused");
        assertNull(response.getRedirectedUrl(), "PHASE #10: and the browser is not sent to the provider");
        assertNull(request.getSession(false));
        assertEquals("return-url-not-allowed", d.data.audit(MhAuditEventType.ACCESS_DENIED).getFirst().details().get("reason"));
    }

    @Test
    public void test_signInStartedByTheProviderReturnsToTheFirstListedOrigin() throws Exception {
        final Dispatcher d = new Dispatcher(List.of(UI, "http://localhost:4200"));
        d.data.mapping(41, "mh-data", 2, "ROLE_DATA");

        final MockHttpServletResponse back = d.respond(IDP.signedResponse(acs(), spEntityId(), "eve@079.test", null, List.of("mh-data")), null);

        assertNotNull(d.tokens.readSession(fragment(back, UI + "/", SsoReturnUrls.FRAGMENT_TOKEN)));
    }

    @Test
    public void test_signInWithNowhereToReturnIsRefused() throws Exception {
        final Dispatcher d = new Dispatcher(List.of("*"));
        d.data.mapping(41, "mh-data", 2, "ROLE_DATA");

        final MockHttpServletResponse back = d.respond(IDP.signedResponse(acs(), spEntityId(), "fay@079.test", null, List.of("mh-data")), null);

        assertEquals(400, back.getStatus());
        assertNull(back.getRedirectedUrl());
        assertEquals(SsoSuccessHandler.NO_RETURN_URL, d.data.audit(MhAuditEventType.ACCESS_DENIED).getFirst().details().get("reason"));
        assertTrue(d.data.accounts.isEmpty(), "PHASE #10: no account for a sign-in that can't return");
    }

    // ---------------------------------------------------------------------------------------------------------

    private static String fragment(MockHttpServletResponse response, String returnUrl, String key) {
        assertEquals(302, response.getStatus());
        final String location = response.getRedirectedUrl();
        assertNotNull(location);
        final String prefix = returnUrl + "#" + key + "=";
        assertTrue(location.startsWith(prefix), () -> "expected " + prefix + "..., got " + location);
        return URLDecoder.decode(location.substring(prefix.length()), UTF_8);
    }

    private static String sentRequestId(HttpSession browser) {
        final AbstractSaml2AuthenticationRequest sent = Collections.list(browser.getAttributeNames()).stream()
                .map(browser::getAttribute)
                .filter(AbstractSaml2AuthenticationRequest.class::isInstance)
                .map(AbstractSaml2AuthenticationRequest.class::cast)
                .findFirst()
                .orElseThrow();
        return java.util.Objects.requireNonNull(sent.getId());
    }

    private static MockHttpServletRequest request(String method, String path) {
        final MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setScheme("https");
        request.setSecure(true);
        request.setServerName("mh.test");
        request.setServerPort(443);
        return request;
    }

    private static String acs() {
        return MH + "/login/saml2/sso/41";
    }

    private static String spEntityId() {
        return MH + "/saml2/service-provider-metadata/41";
    }
}
