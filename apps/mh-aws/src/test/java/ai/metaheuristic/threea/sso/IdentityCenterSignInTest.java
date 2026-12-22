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

import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, Phase 19 - people on AWS sign in through IAM Identity Center with {@code mh-3a-sso} unchanged: an
 * Identity Center style response (its entity ID, the {@code groups} attribute mapped to {@code ${user:groups}} carrying
 * Identity Store group IDs, the NameID an e-mail address) through the real filters, wired as
 * {@code SsoAutoConfiguration} wires them. And {@code mh-3a-sso} names no AWS anything.
 *
 * <p>In this module because Identity Center is the AWS case; in {@code mh-3a-sso}'s package for its test helpers
 * ({@link TestIdp}, {@link TestDispatcherData} - its test-jar). No Spring context, no doubles.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class IdentityCenterSignInTest {

    private static final String MH = "https://mh.example-customer.com";
    private static final String UI = "https://mh.example-customer.com";
    /** the entity ID Identity Center's metadata of an application names */
    private static final TestIdp IDENTITY_CENTER =
            new TestIdp("https://portal.sso.us-east-1.amazonaws.com/saml/assertion/MTIzNDU2Nzg5MDEyX2lucy0wMTIzNDU2Nzg5YWJjZGVm");
    /** Identity Store group IDs - what ${user:groups} sends, never the groups' names */
    private static final String ENGINEERS = "9067c4e8-2041-70c5-6d1b-3c2f4b5a6e71";
    private static final String MH_ADMINS = "f4a8d2c1-50b1-7017-2c6e-8e9a0b1c2d3e";
    private static final String CONTRACTORS = "1c3e5a7b-90d1-70f2-4a6b-8c0d2e4f6a8b";

    private static final class Dispatcher {
        final TestDispatcherData data = new TestDispatcherData();
        final BearerTokenService tokens = new BearerTokenService(new TestDispatcherData.MovableClock());
        final SsoSessions sessions = data.sessions(tokens);
        final UnmappedGroups unmapped = new UnmappedGroups();
        final SsoAuthenticationMechanism mechanism;

        Dispatcher() {
            final List<String> origins = List.of(UI);
            final DbRelyingPartyRegistrationRepository registrations = new DbRelyingPartyRegistrationRepository(data.enabledProviderById);
            this.mechanism = new SsoAuthenticationMechanism(registrations, data.enabledProviderById,
                    new SsoSuccessHandler(sessions, () -> origins, data.audit::add),
                    SsoAuthenticationMechanism.auditingFailureHandler(data.audit::add, () -> origins),
                    SsoReturnUrls.captureFilter(registrations, () -> origins, data.audit::add),
                    data.bearerFilter(tokens));
            data.provider(7, IDENTITY_CENTER, "example-customer.com");
        }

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

        MockHttpSession start() throws Exception {
            final MockHttpServletRequest request = request("GET", "/saml2/authenticate/7");
            final MockHttpSession browser = new MockHttpSession();
            request.setSession(browser);
            request.addParameter(SsoReturnUrls.PARAMETER, UI + "/");
            final MockHttpServletResponse response = new MockHttpServletResponse();
            run(request, response);
            assertEquals(302, response.getStatus(), "redirected to Identity Center");
            assertTrue(response.getRedirectedUrl().startsWith(IDENTITY_CENTER.ssoServiceLocation() + "?SAMLRequest="));
            return browser;
        }

        MockHttpServletResponse respond(String samlResponse, @Nullable HttpSession browser) throws Exception {
            final MockHttpServletRequest request = request("POST", "/login/saml2/sso/7");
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
    public void test_anIdentityStoreGroupIdMapsLikeAnyGroupValue() throws Exception {
        final Dispatcher d = new Dispatcher();
        d.data.mapping(7, ENGINEERS, 2, "ROLE_OPERATOR, ROLE_DATA");
        final MockHttpSession browser = d.start();

        final MockHttpServletResponse back = d.respond(IDENTITY_CENTER.signedResponse(acs(), spEntityId(), "ann@example-customer.com",
                sentRequestId(browser), List.of(ENGINEERS, CONTRACTORS)), browser);

        final SsoAuthentication a = assertInstanceOf(SsoAuthentication.class, d.rest(fragment(back, SsoReturnUrls.FRAGMENT_TOKEN)).authentication());
        assertEquals(2L, a.getPrincipal().companyId);
        assertEquals(Set.of("ROLE_OPERATOR", "ROLE_DATA"), a.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet()));
        assertEquals("ann@example-customer.com", a.getPrincipal().extSubject, "PHASE #19: the e-mail NameID is the account's subject");
    }

    @Test
    public void test_aPersonInTwoMappedGroupsChooses() throws Exception {
        final Dispatcher d = new Dispatcher();
        final SsoGroupMapping admins = d.data.mapping(7, MH_ADMINS, 1, "ROLE_MAIN_ADMIN");
        d.data.mapping(7, ENGINEERS, 2, "ROLE_OPERATOR");
        final MockHttpSession browser = d.start();

        final MockHttpServletResponse back = d.respond(IDENTITY_CENTER.signedResponse(acs(), spEntityId(), "bob@example-customer.com",
                sentRequestId(browser), List.of(ENGINEERS, MH_ADMINS)), browser);

        final ResponseEntity<SsoSelectionController.SelectResponse> chosen = new SsoSelectionController(d.sessions)
                .select(new SsoSelectionController.SelectRequest(fragment(back, SsoReturnUrls.FRAGMENT_SELECTION), admins.id));
        final SsoAuthentication a = (SsoAuthentication) d.rest(chosen.getBody().token()).authentication();
        assertEquals(1L, a.getPrincipal().companyId, "PHASE #19: the management company's admins - an Identity Center group too");
    }

    @Test
    public void test_unmappedGroupIdsAreOfferedToTheAdmin() throws Exception {
        final Dispatcher d = new Dispatcher();
        final MockHttpSession browser = d.start();

        final MockHttpServletResponse back = d.respond(IDENTITY_CENTER.signedResponse(acs(), spEntityId(), "cid@example-customer.com",
                sentRequestId(browser), List.of(MH_ADMINS, ENGINEERS)), browser);

        assertEquals(SsoSessions.NO_MAPPED_GROUP, fragment(back, SsoReturnUrls.FRAGMENT_ERROR));
        // the Dispatcher's audit hands every event to every sink - UnmappedGroups is one
        d.data.audit.forEach(d.unmapped::record);
        // the IDs are what the admin maps - picked from the refused sign-ins, not copied from the Identity Center console
        assertEquals(Set.of(MH_ADMINS, ENGINEERS), d.unmapped.all().stream().map(UnmappedGroups.Seen::value).collect(Collectors.toSet()));
        assertTrue(d.data.accounts.isEmpty());
    }

    @Test
    public void test_aNameIdOutsideTheAllowedDomainsIsRefused() throws Exception {
        final Dispatcher d = new Dispatcher();
        d.data.mapping(7, ENGINEERS, 2, "ROLE_OPERATOR");
        final MockHttpSession browser = d.start();

        final MockHttpServletResponse back = d.respond(IDENTITY_CENTER.signedResponse(acs(), spEntityId(), "eve@elsewhere.com",
                sentRequestId(browser), List.of(ENGINEERS)), browser);

        assertEquals(AllowedDomainsCheck.ERROR_CODE, fragment(back, SsoReturnUrls.FRAGMENT_ERROR));
        assertEquals(1, d.data.audit(MhAuditEventType.AUTH_FAILURE).size());
        assertTrue(d.data.accounts.isEmpty());
    }

    /** "nothing Identity-Center-specific in mh-3a-sso" - no AWS host, product or service name in its classes */
    @Test
    public void test_mh3aSsoNamesNoAws() throws Exception {
        final Path location = Path.of(SsoAuthenticationMechanism.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        final List<String> found = new ArrayList<>();
        int classes = 0;
        if (Files.isDirectory(location)) {
            try (Stream<Path> files = Files.walk(location)) {
                for (Path p : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                    classes++;
                    awsNamesIn(location.relativize(p).toString(), Files.readAllBytes(p), found);
                }
            }
        }
        else {
            try (JarFile jar = new JarFile(location.toFile())) {
                for (JarEntry e : Collections.list(jar.entries())) {
                    if (e.getName().endsWith(".class")) {
                        classes++;
                        try (InputStream is = jar.getInputStream(e)) {
                            awsNamesIn(e.getName(), is.readAllBytes(), found);
                        }
                    }
                }
            }
        }
        assertTrue(classes > 10, () -> "mh-3a-sso's classes not found at " + location);
        assertEquals(List.of(), found);
    }

    // ---------------------------------------------------------------------------------------------------------

    private static void awsNamesIn(String name, byte[] bytes, List<String> found) {
        final String text = new String(bytes, ISO_8859_1).toLowerCase();
        for (String aws : List.of("amazonaws", "identity center", "identitycenter", "awssdk", "aws-")) {
            if (text.contains(aws)) {
                found.add(name + ": " + aws);
            }
        }
    }

    private static String fragment(MockHttpServletResponse response, String key) {
        assertEquals(302, response.getStatus());
        final String location = response.getRedirectedUrl();
        assertNotNull(location);
        final String prefix = UI + "/#" + key + "=";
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
        request.setServerName("mh.example-customer.com");
        request.setServerPort(443);
        return request;
    }

    private static String acs() {
        return MH + "/login/saml2/sso/7";
    }

    private static String spEntityId() {
        return MH + "/saml2/service-provider-metadata/7";
    }
}
