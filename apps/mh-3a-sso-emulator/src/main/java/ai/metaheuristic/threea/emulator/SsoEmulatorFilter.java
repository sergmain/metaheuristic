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

package ai.metaheuristic.threea.emulator;

import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.web.util.HtmlUtils;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * plan 079, 2026-12-17 - the two pages of the SSO emulator, answered before the rest of MH's chain - the way Spring
 * Security's SAML filters answer theirs - so no URL rule of the chain applies to them:
 * <ul>
 *     <li>{@code GET} {@value EmulatedIdp#SSO_PATH}{@code ?SAMLRequest=&RelayState=} - where MH's sign-in start sends
 *     the browser: the sign-in form;</li>
 *     <li>{@code POST} {@value EmulatedIdp#LOGIN_PATH} ({@code username}, {@code password}, {@code SAMLRequest},
 *     {@code RelayState}) - a page that posts the signed SAML response to MH's assertion consumer; wrong credentials -
 *     the form again, 401, and an {@code AUTH_FAILURE} of the mechanism {@value SsoEmulatorMechanism#CODE}.</li>
 * </ul>
 * Plain HTML forms, readable by a script as well as by a person: the values travel in hidden inputs.
 *
 * <p>The response goes only to an assertion consumer of this MH - the AuthnRequest's must be on the address the
 * request reached (scheme, host, port) under {@value #ASSERTION_CONSUMER_PREFIX}.
 *
 * <p>Error code prefix: {@code 01.800.} (unique to this class).
 */
@Slf4j
public final class SsoEmulatorFilter implements Filter {

    static final String ASSERTION_CONSUMER_PREFIX = "/login/saml2/sso/";

    private final EmulatedIdp idp;
    private final EmulatedUsers users;
    private final Consumer<MhAuditEvent> audit;
    private final Clock clock;

    public SsoEmulatorFilter(EmulatedIdp idp, EmulatedUsers users, Consumer<MhAuditEvent> audit, Clock clock) {
        this.idp = idp;
        this.users = users;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain chain) throws IOException, ServletException {
        if (!(servletRequest instanceof HttpServletRequest request) || !(servletResponse instanceof HttpServletResponse response)) {
            chain.doFilter(servletRequest, servletResponse);
            return;
        }
        final String path = pathOf(request);
        if ("GET".equals(request.getMethod()) && EmulatedIdp.SSO_PATH.equals(path)) {
            signInForm(request, response);
            return;
        }
        if ("POST".equals(request.getMethod()) && EmulatedIdp.LOGIN_PATH.equals(path)) {
            login(request, response);
            return;
        }
        chain.doFilter(request, response);
    }

    private void signInForm(HttpServletRequest request, HttpServletResponse response) throws IOException {
        final String samlRequest = request.getParameter("SAMLRequest");
        if (requestOf(samlRequest, response) == null) {
            return;
        }
        page(response, HttpServletResponse.SC_OK, form(request.getContextPath(), samlRequest, request.getParameter("RelayState"), null));
    }

    private void login(HttpServletRequest request, HttpServletResponse response) throws IOException {
        final String samlRequest = request.getParameter("SAMLRequest");
        final EmulatedIdp.AuthnRequestInfo authnRequest = requestOf(samlRequest, response);
        if (authnRequest == null) {
            return;
        }
        if (!isOwnAssertionConsumer(authnRequest.assertionConsumer(), request)) {
            log.warn("01.800.020 the SSO emulator refused an AuthnRequest whose assertion consumer {} isn't of this MH", authnRequest.assertionConsumer());
            page(response, HttpServletResponse.SC_BAD_REQUEST, message("The sign-in request names an assertion consumer outside this MH."));
            return;
        }
        final String username = request.getParameter("username");
        final EmulatedUsers.User user = users.authenticate(username, request.getParameter("password"));
        final String relayState = request.getParameter("RelayState");
        if (user == null) {
            audit.accept(new MhAuditEvent(MhAuditEventType.AUTH_FAILURE, Instant.now(clock), SsoEmulatorMechanism.CODE,
                    username == null ? null : (username.length() > 100 ? username.substring(0, 100) : username), null, null,
                    Map.of("reason", "wrong-credentials")));
            page(response, HttpServletResponse.SC_UNAUTHORIZED, form(request.getContextPath(), samlRequest, relayState, "Wrong username or password."));
            return;
        }
        final String samlResponse = idp.signedResponse(authnRequest, user.nameId(), List.of(user.group()));
        page(response, HttpServletResponse.SC_OK, """
                <!DOCTYPE html>
                <html><head><meta charset="utf-8"><title>MH SSO emulator</title></head>
                <body onload="document.forms[0].submit()">
                <form method="post" action="%s">
                <input type="hidden" name="SAMLResponse" value="%s">
                %s<button type="submit">Continue to MH</button>
                </form>
                </body></html>
                """.formatted(escape(authnRequest.assertionConsumer()), escape(samlResponse), relayStateInput(relayState)));
    }

    /** The AuthnRequest, or null when the answer - 400 - has been sent. */
    private static EmulatedIdp.@Nullable AuthnRequestInfo requestOf(@Nullable String samlRequest, HttpServletResponse response) throws IOException {
        try {
            return EmulatedIdp.readRedirectRequest(samlRequest);
        }
        catch (IllegalArgumentException e) {
            log.info("01.800.010 the SSO emulator refused a sign-in request: {}", e.getMessage());
            page(response, HttpServletResponse.SC_BAD_REQUEST, message("This isn't a sign-in request of MH. Start the sign-in on MH's sign-in page."));
            return null;
        }
    }

    /** The assertion consumer is on the address this request reached - the emulator is MH itself. */
    static boolean isOwnAssertionConsumer(String assertionConsumer, HttpServletRequest request) {
        final UriComponents acs;
        try {
            acs = UriComponentsBuilder.fromUriString(assertionConsumer).build();
        }
        catch (IllegalArgumentException e) {
            return false;
        }
        final String scheme = request.getScheme();
        return scheme != null && scheme.equalsIgnoreCase(acs.getScheme())
               && request.getServerName() != null && request.getServerName().equalsIgnoreCase(acs.getHost())
               && portOf(scheme, request.getServerPort()) == portOf(scheme, acs.getPort())
               && acs.getPath() != null && acs.getPath().startsWith(request.getContextPath() + ASSERTION_CONSUMER_PREFIX)
               && acs.getQuery() == null && acs.getFragment() == null;
    }

    private static int portOf(String scheme, int port) {
        if (port != -1) {
            return port;
        }
        return "https".equalsIgnoreCase(scheme) ? 443 : 80;
    }

    private static String pathOf(HttpServletRequest request) {
        final String uri = request.getRequestURI();
        final String context = request.getContextPath();
        return uri == null ? "" : (context != null && !context.isEmpty() && uri.startsWith(context) ? uri.substring(context.length()) : uri);
    }

    private static String form(@Nullable String contextPath, String samlRequest, @Nullable String relayState, @Nullable String error) {
        return """
                <!DOCTYPE html>
                <html><head><meta charset="utf-8"><title>MH SSO emulator</title></head>
                <body>
                <h1>MH SSO emulator</h1>
                <p>For evaluating a deployment only - not an identity provider for production.</p>
                %s<form method="post" action="%s">
                <input type="hidden" name="SAMLRequest" value="%s">
                %s<p><label>Username <input name="username" autocomplete="username"></label></p>
                <p><label>Password <input type="password" name="password" autocomplete="current-password"></label></p>
                <p><button type="submit">Sign in</button></p>
                </form>
                </body></html>
                """.formatted(error == null ? "" : "<p class=\"error\">" + escape(error) + "</p>\n",
                escape((contextPath == null ? "" : contextPath) + EmulatedIdp.LOGIN_PATH), escape(samlRequest), relayStateInput(relayState));
    }

    private static String relayStateInput(@Nullable String relayState) {
        return relayState == null ? "" : "<input type=\"hidden\" name=\"RelayState\" value=\"" + escape(relayState) + "\">\n";
    }

    private static String message(String text) {
        return "<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><title>MH SSO emulator</title></head><body><p>"
               + escape(text) + "</p></body></html>\n";
    }

    private static String escape(String value) {
        return HtmlUtils.htmlEscape(value, "UTF-8");
    }

    private static void page(HttpServletResponse response, int status, String html) throws IOException {
        response.setStatus(status);
        response.setContentType("text/html;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write(html);
        response.getWriter().flush();
    }
}
