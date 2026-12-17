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
import ai.metaheuristic.threea.emulator.EmulatedIdp;
import ai.metaheuristic.threea.emulator.EmulatedUsers;
import ai.metaheuristic.threea.emulator.SsoEmulatorFilter;
import ai.metaheuristic.threea.emulator.SsoEmulatorMechanism;
import ai.metaheuristic.threea.emulator.SsoEmulatorRegistration;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.util.HtmlUtils;

import java.net.URI;
import java.net.URLDecoder;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, 2026-12-17 - the SSO emulator through MH's real SSO path: MH's sign-in start sends the browser to the
 * emulator's form, the form signs a person in, the emulator's page posts a signed SAML response to MH's assertion
 * consumer, MH returns a session token, and REST requests carry the person's group's company and roles - q: company 1,
 * {@code ROLE_MAIN_ADMIN}; qqq: company 2, {@code ROLE_ADMIN}; a person added at run time: a new account of the group's
 * company.
 *
 * <p>No Spring context, no doubles: the real filters of {@link SsoAuthenticationMechanism} with
 * {@link SsoEmulatorFilter} before them, the emulator's provider row made by {@link SsoEmulatorRegistration} in
 * {@link TestDispatcherData}'s rows, real signatures and tokens. The pages are read as a script would read them - their
 * forms' hidden inputs. In this package for mh-3a-sso's package-private test helpers.
 *
 * @author Sergio Lissner
 * Date: 12/17/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class SsoEmulatorSignInFlowTest {

    private static final String MH_HOST = "mh.test";
    private static final String UI = "https://ui.079.test";
    private static final Pattern FORM_ACTION = Pattern.compile("<form method=\"post\" action=\"([^\"]*)\">");
    private static final Pattern HIDDEN = Pattern.compile("<input type=\"hidden\" name=\"(\\w+)\" value=\"([^\"]*)\">");

    private static final class Dispatcher {
        final TestDispatcherData data = new TestDispatcherData();
        final BearerTokenService tokens = new BearerTokenService(new TestDispatcherData.MovableClock());
        final SsoSessions sessions = data.sessions(tokens);
        final EmulatedUsers users = new EmulatedUsers();
        final List<Filter> filters = new ArrayList<>();
        final long providerId;
        private final AtomicLong ids = new AtomicLong(5000);

        Dispatcher() {
            final DbRelyingPartyRegistrationRepository registrations = new DbRelyingPartyRegistrationRepository(data.enabledProviderById);
            final SsoAuthenticationMechanism mechanism = new SsoAuthenticationMechanism(registrations, data.enabledProviderById,
                    new SsoSuccessHandler(sessions, () -> List.of(UI), data.audit::add),
                    SsoAuthenticationMechanism.auditingFailureHandler(data.audit::add, () -> List.of(UI)),
                    SsoReturnUrls.captureFilter(registrations, () -> List.of(UI), data.audit::add),
                    data.bearerFilter(tokens));
            final EmulatedIdp idp = new EmulatedIdp(Clock.systemUTC());
            filters.add(new SsoEmulatorMechanism(new SsoEmulatorFilter(idp, users, data.audit::add, Clock.systemUTC())).filter());
            filters.addAll(mechanism.filters());
            providerId = new SsoEmulatorRegistration(idp, store(), id -> id == 1L || id == 2L, registrations::invalidate, data.audit::add,
                    Clock.systemUTC()).register().id;
        }

        /** MH_SSO_PROVIDER and MH_SSO_GROUP_MAPPING of {@link TestDispatcherData}, as the registration writes them. */
        private SsoEmulatorRegistration.Store store() {
            return new SsoEmulatorRegistration.Store() {
                @Override
                public @Nullable SsoProvider findByEntityId(String entityId) {
                    return data.providers.values().stream().filter(p -> p.entityId.equals(entityId)).findFirst().orElse(null);
                }

                @Override
                public SsoProvider create(SsoProvider provider, List<SsoGroupMapping> mappings) {
                    provider.id = ids.incrementAndGet();
                    provider.version = 0;
                    data.providers.put(provider.id, provider);
                    mappings.forEach(m -> {
                        m.providerId = provider.id;
                        createMapping(m);
                    });
                    return provider;
                }

                @Override
                public SsoProvider save(SsoProvider provider) {
                    data.providers.put(provider.id, provider);
                    return provider;
                }

                @Override
                public List<SsoGroupMapping> mappings(long providerId) {
                    return data.mappings.values().stream().filter(m -> m.providerId == providerId).toList();
                }

                @Override
                public SsoGroupMapping createMapping(SsoGroupMapping mapping) {
                    mapping.id = ids.incrementAndGet();
                    mapping.version = 0;
                    data.mappings.put(mapping.id, mapping);
                    return mapping;
                }
            };
        }

        /** Through the emulator's filter and the mechanism's; the authentication the rest of the chain saw. */
        Passed run(MockHttpServletRequest request, MockHttpServletResponse response) throws Exception {
            final AtomicReference<@Nullable Authentication> seen = new AtomicReference<>();
            final AtomicReference<Boolean> reached = new AtomicReference<>(false);
            FilterChain chain = (rq, rs) -> {
                reached.set(true);
                seen.set(SecurityContextHolder.getContext().getAuthentication());
            };
            for (Filter filter : filters.reversed()) {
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

        /** MH's sign-in start; the browser's session and where it is sent - the emulator's form. */
        Started start() throws Exception {
            final MockHttpServletRequest request = request("GET", "/saml2/authenticate/" + providerId, MH_HOST);
            final MockHttpSession browser = new MockHttpSession();
            request.setSession(browser);
            request.addParameter(SsoReturnUrls.PARAMETER, UI + "/sso");
            final MockHttpServletResponse response = new MockHttpServletResponse();
            run(request, response);
            assertEquals(302, response.getStatus(), "MH's sign-in start sends the browser to the identity provider");
            final String location = response.getRedirectedUrl();
            assertNotNull(location);
            return new Started(browser, location);
        }

        /** The browser follows the redirect to the emulator's form. */
        MockHttpServletResponse form(Started started) throws Exception {
            assertTrue(started.location().startsWith(EmulatedIdp.SSO_PATH + "?"),
                    () -> "PHASE 079-EMU: the emulator's relative sign-in location, on MH's own address: " + started.location());
            final MockHttpServletRequest request = request("GET", EmulatedIdp.SSO_PATH, MH_HOST);
            queryOf(started.location()).forEach(request::addParameter);
            final MockHttpServletResponse response = new MockHttpServletResponse();
            assertFalse(run(request, response).reached(), "the emulator answers its page itself");
            return response;
        }

        /** The form submitted with these credentials, on the address the form's page was reached at. */
        MockHttpServletResponse login(MockHttpServletResponse form, String username, String password, String host) throws Exception {
            final String html = form.getContentAsString();
            final MockHttpServletRequest request = request("POST", actionOf(html), host);
            hiddenOf(html).forEach(request::addParameter);
            request.addParameter("username", username);
            request.addParameter("password", password);
            final MockHttpServletResponse response = new MockHttpServletResponse();
            assertFalse(run(request, response).reached());
            return response;
        }

        /** The emulator's page posts the response to MH's assertion consumer, in the browser that started. */
        MockHttpServletResponse post(MockHttpServletResponse page, MockHttpSession browser) throws Exception {
            final String html = page.getContentAsString();
            final URI action = URI.create(actionOf(html));
            assertEquals(MH_HOST, action.getHost(), "PHASE 079-EMU: the response goes to this MH's assertion consumer");
            final MockHttpServletRequest request = request("POST", action.getPath(), MH_HOST);
            request.setSession(browser);
            hiddenOf(html).forEach(request::addParameter);
            final MockHttpServletResponse response = new MockHttpServletResponse();
            assertFalse(run(request, response).reached());
            return response;
        }

        /** The whole sign-in of a person; the authentication a REST request with the session token gets. */
        SsoAuthentication signIn(String username, String password) throws Exception {
            final Started started = start();
            final MockHttpServletResponse form = form(started);
            assertEquals(200, form.getStatus());
            final MockHttpServletResponse page = login(form, username, password, MH_HOST);
            assertEquals(200, page.getStatus());
            final String token = tokenOf(post(page, started.browser()));
            final MockHttpServletRequest rest = request("GET", "/rest/v1/user", MH_HOST);
            rest.addHeader("Authorization", "Bearer " + token);
            final Passed passed = run(rest, new MockHttpServletResponse());
            assertTrue(passed.reached());
            return assertInstanceOf(SsoAuthentication.class, passed.authentication());
        }
    }

    private record Started(MockHttpSession browser, String location) {}

    private record Passed(boolean reached, @Nullable Authentication authentication) {}

    @Test
    public void test_qSignsInToTheManagementCompanyAsMainAdmin() throws Exception {
        final SsoAuthentication a = new Dispatcher().signIn("q", "123");

        assertEquals(1L, a.getPrincipal().companyId, "PHASE 079-EMU: q - the management company, as the local q");
        assertEquals(Set.of("ROLE_MAIN_ADMIN"), roles(a), "PHASE 079-EMU: and the local q's role");
        assertEquals("q@" + EmulatedUsers.DOMAIN, a.getPrincipal().extSubject, "PHASE 079-EMU: an external account, not the local q");
    }

    @Test
    public void test_qqqSignsInToCompany2AsAdmin() throws Exception {
        final SsoAuthentication a = new Dispatcher().signIn("qqq", "123");

        assertEquals(2L, a.getPrincipal().companyId);
        assertEquals(Set.of("ROLE_ADMIN"), roles(a));
    }

    @Test
    public void test_aWrongPasswordGetsTheFormAgain() throws Exception {
        final Dispatcher d = new Dispatcher();
        final MockHttpServletResponse form = d.form(d.start());

        final MockHttpServletResponse again = d.login(form, "qqq", "1234", MH_HOST);

        assertEquals(401, again.getStatus());
        final String html = again.getContentAsString();
        assertTrue(html.contains("Wrong username or password."));
        assertFalse(hiddenOf(html).containsKey("SAMLResponse"), "PHASE 079-EMU: nothing signed");
        assertTrue(hiddenOf(html).containsKey("SAMLRequest"), "PHASE 079-EMU: the same sign-in can go on");
        assertEquals(SsoEmulatorMechanism.CODE, d.data.audit(MhAuditEventType.AUTH_FAILURE).getFirst().mechanism());
        assertEquals("qqq", d.data.audit(MhAuditEventType.AUTH_FAILURE).getFirst().subject());
        assertTrue(d.data.accounts.isEmpty());
    }

    @Test
    public void test_aPersonAddedAtRunTimeSignsInAsANewAccountOfTheGroupsCompany() throws Exception {
        final Dispatcher d = new Dispatcher();
        d.signIn("qqq", "123");
        assertEquals(1, d.data.accounts.size());

        d.users.add("user3", "pw-3", EmulatedUsers.COMPANY_2_ADMINS_GROUP);
        final SsoAuthentication a = d.signIn("user3", "pw-3");

        assertEquals(2L, a.getPrincipal().companyId, "PHASE 079-EMU: the group's company");
        assertEquals(Set.of("ROLE_ADMIN"), roles(a));
        assertEquals("user3@" + EmulatedUsers.DOMAIN, a.getPrincipal().extSubject);
        assertEquals(2, d.data.accounts.size(), "PHASE 079-EMU: MH learnt of the new person at the first sign-in");
    }

    @Test
    public void test_aResponseIsSignedOnlyForThisMhsAssertionConsumer() throws Exception {
        final Dispatcher d = new Dispatcher();
        final MockHttpServletResponse form = d.form(d.start());

        final MockHttpServletResponse refused = d.login(form, "q", "123", "evil.test");

        assertEquals(400, refused.getStatus(), "PHASE 079-EMU: MH's AuthnRequest names mh.test, the form was posted to evil.test");
        assertFalse(hiddenOf(refused.getContentAsString()).containsKey("SAMLResponse"));
    }

    @Test
    public void test_aFormWithoutMhsRequestIsRefused() throws Exception {
        final Dispatcher d = new Dispatcher();
        final MockHttpServletRequest request = request("GET", EmulatedIdp.SSO_PATH, MH_HOST);
        request.addParameter("SAMLRequest", "not-a-request");
        final MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(d.run(request, response).reached());

        assertEquals(400, response.getStatus());
    }

    @Test
    public void test_everyOtherRequestGoesOnThroughTheChain() throws Exception {
        final Dispatcher d = new Dispatcher();

        assertTrue(d.run(request("GET", "/rest/v1/user", MH_HOST), new MockHttpServletResponse()).reached());
        assertTrue(d.run(request("POST", EmulatedIdp.SSO_PATH, MH_HOST), new MockHttpServletResponse()).reached(),
                "PHASE 079-EMU: the form is a GET only");
    }

    // ---------------------------------------------------------------------------------------------------------

    private static Set<String> roles(Authentication a) {
        return a.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }

    private static String tokenOf(MockHttpServletResponse response) {
        assertEquals(302, response.getStatus());
        final String location = response.getRedirectedUrl();
        assertNotNull(location);
        final String prefix = UI + "/sso#" + SsoReturnUrls.FRAGMENT_TOKEN + "=";
        assertTrue(location.startsWith(prefix), () -> "expected " + prefix + "..., got " + location);
        return URLDecoder.decode(location.substring(prefix.length()), UTF_8);
    }

    private static String actionOf(String html) {
        final Matcher m = FORM_ACTION.matcher(html);
        assertTrue(m.find(), () -> "no form in " + html);
        return HtmlUtils.htmlUnescape(m.group(1));
    }

    private static Map<String, String> hiddenOf(String html) {
        final Map<String, String> values = new LinkedHashMap<>();
        final Matcher m = HIDDEN.matcher(html);
        while (m.find()) {
            values.put(m.group(1), HtmlUtils.htmlUnescape(m.group(2)));
        }
        return values;
    }

    private static Map<String, String> queryOf(String location) {
        final Map<String, String> values = new LinkedHashMap<>();
        final String query = location.substring(location.indexOf('?') + 1);
        for (String pair : query.split("&")) {
            final int eq = pair.indexOf('=');
            values.put(URLDecoder.decode(pair.substring(0, eq), UTF_8), URLDecoder.decode(pair.substring(eq + 1), UTF_8));
        }
        return values;
    }

    private static MockHttpServletRequest request(String method, String path, String host) {
        final MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setScheme("https");
        request.setSecure(true);
        request.setServerName(host);
        request.setServerPort(443);
        return request;
    }
}
