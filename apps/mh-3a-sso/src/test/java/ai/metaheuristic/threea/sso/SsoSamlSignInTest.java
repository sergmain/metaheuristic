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

import ai.metaheuristic.ai.dispatcher.beans.SsoProvider;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpSession;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.saml2.core.Saml2ErrorCodes;
import org.springframework.security.saml2.provider.service.authentication.AbstractSaml2AuthenticationRequest;
import org.springframework.security.saml2.provider.service.authentication.Saml2AuthenticationException;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongFunction;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 9 - SAML 2.0 sign-in from the database, through the real filters of {@link SsoAuthenticationMechanism}
 * and real SAML responses signed by a test identity provider ({@link TestIdp}): accepted for an enabled provider;
 * refused for a disabled provider, a wrong signature, a NameID outside the allowed domains, a response that answers a
 * request this browser never sent; a provider row inserted or changed at run time is used without a restart.
 *
 * <p>No Spring context and no doubles (RULE-NO-MOCKITO.md): the rows of MH_SSO_PROVIDER are a map read through the
 * same {@code LongFunction} the Dispatcher reads its repository through; the success and failure handlers record
 * what they got. MH is {@value #MH}.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class SsoSamlSignInTest {

    private static final String MH = "https://mh.test";
    private static final TestIdp IDP_ONE = new TestIdp("https://idp-one.079.test");
    private static final TestIdp IDP_TWO = new TestIdp("https://idp-two.079.test");

    /** One Dispatcher: the rows of MH_SSO_PROVIDER, the mechanism over them, what its handlers got. */
    private static final class Dispatcher {
        final Map<Long, SsoProvider> rows = new ConcurrentHashMap<>();
        final AtomicReference<@Nullable Authentication> accepted = new AtomicReference<>();
        final AtomicReference<@Nullable AuthenticationException> refused = new AtomicReference<>();
        final SsoAuthenticationMechanism mechanism;

        Dispatcher() {
            final LongFunction<@Nullable SsoProvider> enabledProviderById = id -> {
                final SsoProvider p = rows.get(id);
                return p != null && p.enabled ? p : null;
            };
            this.mechanism = new SsoAuthenticationMechanism(new DbRelyingPartyRegistrationRepository(enabledProviderById), enabledProviderById,
                    (request, response, authentication) -> accepted.set(authentication),
                    (request, response, exception) -> refused.set(exception));
        }

        Dispatcher provider(long id, TestIdp idp, String allowedDomains, boolean enabled) {
            rows.put(id, row(id, idp, allowedDomains, enabled, 0));
            return this;
        }

        /** Runs the request through the mechanism's filters; true when it went past them to the rest of the chain. */
        boolean run(MockHttpServletRequest request, MockHttpServletResponse response) throws Exception {
            final AtomicBoolean passedOn = new AtomicBoolean();
            FilterChain chain = (rq, rs) -> passedOn.set(true);
            for (Filter filter : mechanism.filters().reversed()) {
                final FilterChain next = chain;
                chain = (rq, rs) -> filter.doFilter(rq, rs, next);
            }
            chain.doFilter(request, response);
            return passedOn.get();
        }

        /** POSTs a SAML response to the assertion consumer of the provider; the session, when given, is the browser's. */
        MockHttpServletResponse postResponse(long id, String samlResponse, @Nullable HttpSession session) throws Exception {
            final MockHttpServletRequest request = request("POST", "/login/saml2/sso/" + id);
            request.addParameter("SAMLResponse", samlResponse);
            if (session != null) {
                request.setSession(session);
            }
            final MockHttpServletResponse response = new MockHttpServletResponse();
            assertFalse(run(request, response), "the assertion consumer answers itself");
            return response;
        }

        String refusalCode() {
            final AuthenticationException e = refused.get();
            assertNotNull(e, () -> "expected a refusal, got an acceptance of " + accepted.get());
            return ((Saml2AuthenticationException) e).getSaml2Error().getErrorCode();
        }

        Authentication acceptance() {
            assertNull(refused.get(), () -> "expected an acceptance, got a refusal: " + refused.get());
            final Authentication a = accepted.get();
            assertNotNull(a);
            return a;
        }

        void reset() {
            accepted.set(null);
            refused.set(null);
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // sign-in start, metadata, other paths
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void test_signInStartRedirectsToTheProviderAndKeepsTheRequestInASession() throws Exception {
        final Dispatcher d = new Dispatcher().provider(11, IDP_ONE, "079.test", true);
        final MockHttpServletRequest request = request("GET", "/saml2/authenticate/11");
        final MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(d.run(request, response), "PHASE #9: the sign-in start answers itself");

        assertEquals(302, response.getStatus());
        final String location = response.getRedirectedUrl();
        assertNotNull(location);
        assertTrue(location.startsWith(IDP_ONE.ssoServiceLocation() + "?SAMLRequest="), location);
        assertTrue(location.contains("&RelayState="), location);
        assertNotNull(storedRequest(request.getSession(false)), "PHASE #9: the sent AuthnRequest waits in the browser's session");
    }

    /** Phase 13: Keycloak's realm metadata says WantAuthnRequestsSigned="true"; MH holds no signing key of its own. */
    @Test
    public void test_signInStartWhenTheProviderAsksForSignedRequests() throws Exception {
        final Dispatcher d = new Dispatcher().provider(13, IDP_ONE, "079.test", true);
        d.rows.get(13L).metadataXml = IDP_ONE.metadataXml(true);
        final MockHttpServletRequest request = request("GET", "/saml2/authenticate/13");
        final MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(d.run(request, response), "PHASE #13: the sign-in start answers itself");
        assertEquals(302, response.getStatus());
        final String location = response.getRedirectedUrl();
        assertNotNull(location);
        assertTrue(location.startsWith(IDP_ONE.ssoServiceLocation() + "?SAMLRequest="), location);
        assertFalse(location.contains("Signature="), () -> "PHASE #13: MH has no signing key - the request goes unsigned: " + location);
    }

    @Test
    public void test_signInStartOfADisabledOrUnknownProviderIsLeftToTheChain() throws Exception {
        final Dispatcher d = new Dispatcher().provider(12, IDP_ONE, "079.test", false);

        for (String path : List.of("/saml2/authenticate/12", "/saml2/authenticate/999", "/saml2/authenticate/https:idp")) {
            final MockHttpServletRequest request = request("GET", path);
            final MockHttpServletResponse response = new MockHttpServletResponse();
            assertTrue(d.run(request, response), () -> "PHASE #9: no redirect for " + path + ", the chain refuses it");
            assertNull(request.getSession(false), () -> "PHASE #9: no session for " + path);
        }
    }

    @Test
    public void test_serviceProviderMetadataIsPublishedForAnEnabledProvider() throws Exception {
        final Dispatcher d = new Dispatcher().provider(13, IDP_ONE, "079.test", true);
        final MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(d.run(request("GET", "/saml2/service-provider-metadata/13"), response));

        assertEquals(200, response.getStatus());
        final String metadata = response.getContentAsString();
        assertTrue(metadata.contains("entityID=\"" + spEntityId(13) + "\""), metadata);
        assertTrue(metadata.contains("Location=\"" + assertionConsumer(13) + "\""), metadata);
    }

    @Test
    public void test_serviceProviderMetadataOfADisabledProviderIsRefused() throws Exception {
        final Dispatcher d = new Dispatcher().provider(14, IDP_ONE, "079.test", false);
        final MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(d.run(request("GET", "/saml2/service-provider-metadata/14"), response));

        assertEquals(401, response.getStatus());
    }

    @Test
    public void test_otherPathsPassThroughUntouched() throws Exception {
        final Dispatcher d = new Dispatcher().provider(15, IDP_ONE, "079.test", true);

        for (String path : List.of("/rest/v1/dispatcher/anon/sso/providers", "/login", "/saml2/authenticate", "/login/saml2/sso")) {
            final MockHttpServletRequest request = request("GET", path);
            assertTrue(d.run(request, new MockHttpServletResponse()), () -> "PHASE #9: " + path + " is not a SAML path of MH");
            assertNull(request.getSession(false));
        }
        assertNull(d.accepted.get());
        assertNull(d.refused.get());
    }

    // ---------------------------------------------------------------------------------------------------------
    // assertion consumer
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void test_signedResponseOfAnEnabledProviderIsAccepted() throws Exception {
        final Dispatcher d = new Dispatcher().provider(21, IDP_ONE, "079.test", true);

        d.postResponse(21, IDP_ONE.signedResponse(assertionConsumer(21), spEntityId(21), "alice@079.test", null), null);

        assertEquals("alice@079.test", d.acceptance().getName(), "PHASE #9: the principal is the NameID");
    }

    @Test
    public void test_responseToTheRequestThisBrowserSentIsAccepted() throws Exception {
        final Dispatcher d = new Dispatcher().provider(22, IDP_ONE, "079.test", true);
        final MockHttpServletRequest start = request("GET", "/saml2/authenticate/22");
        d.run(start, new MockHttpServletResponse());
        final HttpSession browser = start.getSession(false);
        assertNotNull(browser);
        final AbstractSaml2AuthenticationRequest sent = storedRequest(browser);
        assertNotNull(sent);
        assertNotNull(sent.getId());

        d.postResponse(22, IDP_ONE.signedResponse(assertionConsumer(22), spEntityId(22), "bob@079.test", sent.getId()), browser);

        assertEquals("bob@079.test", d.acceptance().getName());
        assertNull(storedRequest(browser), "PHASE #9: the request is used once");
    }

    @Test
    public void test_responseToARequestThisBrowserNeverSentIsRefused() throws Exception {
        final Dispatcher d = new Dispatcher().provider(23, IDP_ONE, "079.test", true);

        d.postResponse(23, IDP_ONE.signedResponse(assertionConsumer(23), spEntityId(23), "carol@079.test", "_request-of-another-browser"), null);

        assertEquals(Saml2ErrorCodes.INVALID_IN_RESPONSE_TO, d.refusalCode(),
                "PHASE #9: a response is bound to the browser that started the sign-in");
    }

    @Test
    public void test_disabledProviderIsRefused() throws Exception {
        final Dispatcher d = new Dispatcher().provider(24, IDP_ONE, "079.test", false);

        d.postResponse(24, IDP_ONE.signedResponse(assertionConsumer(24), spEntityId(24), "dave@079.test", null), null);

        assertEquals(Saml2ErrorCodes.RELYING_PARTY_REGISTRATION_NOT_FOUND, d.refusalCode(), "PHASE #9: a disabled provider's assertions are refused");
    }

    @Test
    public void test_wrongSignatureIsRefused() throws Exception {
        final Dispatcher d = new Dispatcher().provider(25, IDP_ONE, "079.test", true);

        d.postResponse(25, IDP_ONE.responseSignedBy(IDP_TWO, assertionConsumer(25), spEntityId(25), "erin@079.test", null), null);

        assertEquals(Saml2ErrorCodes.INVALID_SIGNATURE, d.refusalCode(), "PHASE #9: only the provider's own key signs its assertions");
    }

    @Test
    public void test_nameIdOutsideTheAllowedDomainsIsRefused() throws Exception {
        final Dispatcher d = new Dispatcher().provider(26, IDP_ONE, "079.test, other.079.test", true);

        d.postResponse(26, IDP_ONE.signedResponse(assertionConsumer(26), spEntityId(26), "mallory@evil.example", null), null);

        assertEquals(AllowedDomainsCheck.ERROR_CODE, d.refusalCode(), "PHASE #9: a provider signs in only people of its own domains");
        assertEquals("mallory@evil.example", ((AllowedDomainsCheck.NameIdDomainNotAllowedException) d.refused.get()).nameId);

        d.reset();
        d.postResponse(26, IDP_ONE.signedResponse(assertionConsumer(26), spEntityId(26), "Frank@Other.079.TEST", null), null);
        assertEquals("Frank@Other.079.TEST", d.acceptance().getName(), "PHASE #9: the domain is compared case-insensitively");
    }

    @Test
    public void test_responseByHttpRedirectIsNotAccepted() throws Exception {
        final Dispatcher d = new Dispatcher().provider(27, IDP_ONE, "079.test", true);
        final MockHttpServletRequest request = request("GET", "/login/saml2/sso/27");
        request.addParameter("SAMLResponse", IDP_ONE.signedResponse(assertionConsumer(27), spEntityId(27), "gina@079.test", null));

        assertFalse(d.run(request, new MockHttpServletResponse()));

        assertEquals(Saml2ErrorCodes.RELYING_PARTY_REGISTRATION_NOT_FOUND, d.refusalCode());
    }

    @Test
    public void test_malformedResponseToAnUnknownProviderIsRefused() throws Exception {
        final Dispatcher d = new Dispatcher();
        final String garbage = Base64.getEncoder().encodeToString("not-a-saml-response".getBytes(StandardCharsets.UTF_8));

        d.postResponse(98, garbage, null);

        assertEquals(Saml2ErrorCodes.RELYING_PARTY_REGISTRATION_NOT_FOUND, d.refusalCode(),
                "PHASE #9: a response to an unknown provider is refused unread, through the failure handler");
    }

    @Test
    public void test_malformedResponseToAnEnabledProviderIsRefused() throws Exception {
        final Dispatcher d = new Dispatcher().provider(28, IDP_ONE, "079.test", true);
        final String garbage = Base64.getEncoder().encodeToString("not-a-saml-response".getBytes(StandardCharsets.UTF_8));

        d.postResponse(28, garbage, null);

        assertEquals(Saml2ErrorCodes.MALFORMED_RESPONSE_DATA, d.refusalCode(), "PHASE #9: refused through the failure handler");
    }

    // ---------------------------------------------------------------------------------------------------------
    // changes at run time
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void test_providerInsertedAtRunTimeIsUsedWithoutRestart() throws Exception {
        final Dispatcher d = new Dispatcher();

        d.postResponse(31, IDP_ONE.signedResponse(assertionConsumer(31), spEntityId(31), "hank@079.test", null), null);
        assertEquals(Saml2ErrorCodes.RELYING_PARTY_REGISTRATION_NOT_FOUND, d.refusalCode());

        d.reset();
        d.provider(31, IDP_ONE, "079.test", true);
        d.postResponse(31, IDP_ONE.signedResponse(assertionConsumer(31), spEntityId(31), "hank@079.test", null), null);

        assertEquals("hank@079.test", d.acceptance().getName(), "PHASE #9: the new row is used at its first sign-in");
    }

    @Test
    public void test_providerDisabledAtRunTimeIsRefusedAtItsNextSignIn() throws Exception {
        final Dispatcher d = new Dispatcher().provider(32, IDP_ONE, "079.test", true);
        d.postResponse(32, IDP_ONE.signedResponse(assertionConsumer(32), spEntityId(32), "ivy@079.test", null), null);
        d.acceptance();

        d.reset();
        d.rows.get(32L).enabled = false;
        d.postResponse(32, IDP_ONE.signedResponse(assertionConsumer(32), spEntityId(32), "ivy@079.test", null), null);

        assertEquals(Saml2ErrorCodes.RELYING_PARTY_REGISTRATION_NOT_FOUND, d.refusalCode(), "PHASE #9: disabling applies without a restart");
    }

    @Test
    public void test_changedMetadataReplacesTheCachedRegistration() throws Exception {
        final Dispatcher d = new Dispatcher().provider(33, IDP_ONE, "079.test", true);
        d.postResponse(33, IDP_ONE.signedResponse(assertionConsumer(33), spEntityId(33), "jack@079.test", null), null);
        d.acceptance();

        // the provider rotated its key: same entity, the new certificate; the row's VERSION moves on
        final TestIdp rotated = new TestIdp(IDP_ONE.entityId);
        d.rows.put(33L, row(33, rotated, "079.test", true, 1));

        d.reset();
        d.postResponse(33, IDP_ONE.signedResponse(assertionConsumer(33), spEntityId(33), "jack@079.test", null), null);
        assertEquals(Saml2ErrorCodes.INVALID_SIGNATURE, d.refusalCode(), "PHASE #9: the old key is no longer trusted");

        d.reset();
        d.postResponse(33, rotated.signedResponse(assertionConsumer(33), spEntityId(33), "jack@079.test", null), null);
        assertEquals("jack@079.test", d.acceptance().getName(), "PHASE #9: the new key is");
    }

    @Test
    public void test_metadataOfAnotherEntityIsRefused() throws Exception {
        final Dispatcher d = new Dispatcher();
        final SsoProvider row = row(34, IDP_TWO, "079.test", true, 0);
        row.entityId = IDP_ONE.entityId;
        d.rows.put(34L, row);

        d.postResponse(34, IDP_TWO.signedResponse(assertionConsumer(34), spEntityId(34), "kate@079.test", null), null);

        assertEquals(Saml2ErrorCodes.RELYING_PARTY_REGISTRATION_NOT_FOUND, d.refusalCode(),
                "PHASE #9: a row whose metadata names another entity has no registration");
    }

    // ---------------------------------------------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------------------------------------------

    private static SsoProvider row(long id, TestIdp idp, String allowedDomains, boolean enabled, int version) {
        final SsoProvider p = new SsoProvider();
        p.id = id;
        p.version = version;
        p.entityId = idp.entityId;
        p.displayName = "Provider " + id;
        p.metadataXml = idp.metadataXml();
        p.allowedDomains = allowedDomains;
        p.enabled = enabled;
        p.createdOn = 1_765_000_000_000L;
        p.updatedOn = 1_765_000_000_000L + version;
        return p;
    }

    private static MockHttpServletRequest request(String method, String path) {
        final MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setScheme("https");
        request.setSecure(true);
        request.setServerName("mh.test");
        request.setServerPort(443);
        return request;
    }

    private static String assertionConsumer(long id) {
        return MH + "/login/saml2/sso/" + id;
    }

    private static String spEntityId(long id) {
        return MH + "/saml2/service-provider-metadata/" + id;
    }

    private static @Nullable AbstractSaml2AuthenticationRequest storedRequest(@Nullable HttpSession session) {
        if (session == null) {
            return null;
        }
        return Collections.list(session.getAttributeNames()).stream()
                .map(session::getAttribute)
                .filter(AbstractSaml2AuthenticationRequest.class::isInstance)
                .map(AbstractSaml2AuthenticationRequest.class::cast)
                .findFirst()
                .orElse(null);
    }
}
