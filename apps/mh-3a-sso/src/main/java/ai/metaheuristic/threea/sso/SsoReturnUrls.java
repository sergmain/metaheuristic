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

import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.jspecify.annotations.Nullable;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.net.URI;
import java.net.URLEncoder;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * plan 079, item 17: where the browser goes after an SSO sign-in. The bearer token reaches the UI in the URL fragment
 * of a redirect to a return URL, and the return URL must be of an origin listed in {@code mh.cors-allowed-origins} -
 * the origins MH already trusts to call its REST API. An entry {@code *} allows no return URL: a token is never sent to
 * a site nobody named.
 *
 * <p>The UI names its return URL with the parameter {@value #PARAMETER} of the sign-in start; it is checked there and
 * kept in the session of the SAML round-trip. A sign-in without one (started by the identity provider) returns to the
 * first listed origin.
 */
public final class SsoReturnUrls {

    public static final String PARAMETER = "returnUrl";
    public static final String SESSION_ATTRIBUTE = SsoReturnUrls.class.getName() + ".RETURN_URL";

    public static final String FRAGMENT_TOKEN = "sso-token";
    public static final String FRAGMENT_SELECTION = "sso-select";
    public static final String FRAGMENT_ERROR = "sso-error";

    private SsoReturnUrls() {
    }

    /**
     * The return URL itself when it is an absolute http(s) URL, with no user info and no fragment, of an origin listed in
     * {@code corsAllowedOrigins}; otherwise {@code null}.
     */
    public static @Nullable String allowed(@Nullable String returnUrl, List<String> corsAllowedOrigins) {
        if (returnUrl == null || returnUrl.isBlank()) {
            return null;
        }
        final URI uri;
        try {
            uri = new URI(returnUrl);
        }
        catch (Exception e) {
            return null;
        }
        if (uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            return null;
        }
        final String origin = originOf(uri);
        return origin != null && explicitOrigins(corsAllowedOrigins).contains(origin) ? returnUrl : null;
    }

    /** The return URL of a sign-in that named none: the first listed origin, or {@code null} when none is listed. */
    public static @Nullable String fallback(List<String> corsAllowedOrigins) {
        final List<String> origins = explicitOrigins(corsAllowedOrigins);
        return origins.isEmpty() ? null : origins.getFirst() + "/";
    }

    public static String withFragment(String returnUrl, String key, String value) {
        return returnUrl + "#" + key + "=" + URLEncoder.encode(value, UTF_8);
    }

    /** The explicit origins of {@code mh.cors-allowed-origins}, normalized; {@code *} and malformed entries are dropped. */
    static List<String> explicitOrigins(List<String> corsAllowedOrigins) {
        return corsAllowedOrigins.stream()
                .filter(Objects::nonNull)
                .map(String::strip)
                .filter(o -> !o.isEmpty() && !o.contains("*"))
                .map(o -> {
                    try {
                        return originOf(new URI(o));
                    }
                    catch (Exception e) {
                        return null;
                    }
                })
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    /** {@code scheme://host[:port]}, lower-case, the port only when it isn't the scheme's default; {@code null} unless http(s). */
    static @Nullable String originOf(URI uri) {
        final String scheme = uri.getScheme() == null ? null : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            return null;
        }
        final String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            return null;
        }
        final int port = uri.getPort();
        final boolean defaultPort = port == -1 || ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
        return scheme + "://" + host.toLowerCase(Locale.ROOT) + (defaultPort ? "" : ":" + port);
    }

    /**
     * Before the sign-in start: a {@value #PARAMETER} of a provider that can sign in is checked and kept in the session of
     * the round-trip; one of an origin not listed is refused with a 400 ({@link MhAuditEventType#ACCESS_DENIED}).
     */
    static Filter captureFilter(DbRelyingPartyRegistrationRepository registrations, Supplier<List<String>> corsAllowedOrigins,
                                Consumer<MhAuditEvent> audit) {
        final RequestMatcher signInStart = PathPatternRequestMatcher.withDefaults().matcher(SsoAuthenticationMechanism.SIGN_IN_START);
        return (req, resp, chain) -> {
            final HttpServletRequest request = (HttpServletRequest) req;
            final RequestMatcher.MatchResult match = signInStart.matcher(request);
            final String given = request.getParameter(PARAMETER);
            if (match.isMatch() && given != null) {
                final String registrationId = match.getVariables().getOrDefault("registrationId", "");
                if (registrations.findByRegistrationId(registrationId) != null) {
                    final String allowed = allowed(given, corsAllowedOrigins.get());
                    if (allowed == null) {
                        audit.accept(new MhAuditEvent(MhAuditEventType.ACCESS_DENIED, Instant.now(), SsoAuthenticationMechanism.CODE,
                                null, null, null, Map.of("provider", registrationId, "reason", "return-url-not-allowed")));
                        ((HttpServletResponse) resp).setStatus(HttpServletResponse.SC_BAD_REQUEST);
                        return;
                    }
                    request.getSession(true).setAttribute(SESSION_ATTRIBUTE, allowed);
                }
            }
            chain.doFilter(req, resp);
        };
    }

    /**
     * The return URL kept for this round-trip, or the fallback; the session of the round-trip ends here - it was kept
     * only between the sign-in start and the assertion consumer.
     */
    static @Nullable String takeReturnUrl(HttpServletRequest request, List<String> corsAllowedOrigins, boolean fallback) {
        final HttpSession session = request.getSession(false);
        String returnUrl = null;
        if (session != null) {
            // checked again: the allowed origins may have changed since the sign-in start
            returnUrl = session.getAttribute(SESSION_ATTRIBUTE) instanceof String s ? allowed(s, corsAllowedOrigins) : null;
            session.invalidate();
        }
        if (returnUrl == null && fallback) {
            returnUrl = fallback(corsAllowedOrigins);
        }
        return returnUrl;
    }
}
