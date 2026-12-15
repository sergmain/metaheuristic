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
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.saml2.provider.service.authentication.Saml2AssertionAuthentication;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;

import java.io.IOException;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * plan 079, items 15-17: after an accepted SAML sign-in, the person's groups decide the outcome ({@link SsoSessions})
 * and the browser goes back to the UI's return URL with it in the fragment:
 * {@code #}{@value SsoReturnUrls#FRAGMENT_TOKEN}{@code =<session token>},
 * {@code #}{@value SsoReturnUrls#FRAGMENT_SELECTION}{@code =<selection token>} or
 * {@code #}{@value SsoReturnUrls#FRAGMENT_ERROR}{@code =<reason>}. A sign-in with nowhere to return to is refused with
 * a 400.
 *
 * <p>The groups are the values of the assertion's group attributes, {@link #GROUP_ATTRIBUTES}: the name Keycloak's
 * group-membership mapper and IAM Identity Center's attribute mapping are given in MH's set-up ({@code groups}), and the
 * names Entra ID and ADFS send.
 */
public final class SsoSuccessHandler implements AuthenticationSuccessHandler {

    public static final List<String> GROUP_ATTRIBUTES = List.of(
            "groups",
            "memberOf",
            "http://schemas.xmlsoap.org/claims/Group",
            "http://schemas.microsoft.com/ws/2008/06/identity/claims/groups");

    public static final String NO_RETURN_URL = "no-return-url";

    private final SsoSessions sessions;
    private final Supplier<List<String>> corsAllowedOrigins;
    private final Consumer<MhAuditEvent> audit;

    public SsoSuccessHandler(SsoSessions sessions, Supplier<List<String>> corsAllowedOrigins, Consumer<MhAuditEvent> audit) {
        this.sessions = sessions;
        this.corsAllowedOrigins = corsAllowedOrigins;
        this.audit = audit;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response, Authentication authentication) throws IOException {
        final Saml2AssertionAuthentication saml = (Saml2AssertionAuthentication) authentication;
        final String registrationId = saml.getRelyingPartyRegistrationId();
        final String returnUrl = SsoReturnUrls.takeReturnUrl(request, corsAllowedOrigins.get(), true);
        if (returnUrl == null) {
            audit.accept(new MhAuditEvent(MhAuditEventType.ACCESS_DENIED, Instant.now(), SsoAuthenticationMechanism.CODE, saml.getName(),
                    null, null, Map.of("provider", registrationId, "reason", NO_RETURN_URL)));
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }
        final Long providerId = DbRelyingPartyRegistrationRepository.parseId(registrationId);
        final SsoSessions.Outcome outcome = providerId == null
                ? new SsoSessions.Refused(SsoSessions.MAPPING_GONE)
                : sessions.signedIn(saml.getName(), providerId, groupsOf(saml));
        response.sendRedirect(switch (outcome) {
            case SsoSessions.Token t -> SsoReturnUrls.withFragment(returnUrl, SsoReturnUrls.FRAGMENT_TOKEN, t.token());
            case SsoSessions.Choose c -> SsoReturnUrls.withFragment(returnUrl, SsoReturnUrls.FRAGMENT_SELECTION, c.selectionToken());
            case SsoSessions.Refused r -> SsoReturnUrls.withFragment(returnUrl, SsoReturnUrls.FRAGMENT_ERROR, r.reason());
        });
    }

    /** The values of the assertion's group attributes, without blanks and repeats. */
    static Set<String> groupsOf(Saml2AssertionAuthentication saml) {
        final Map<String, List<Object>> attributes = saml.getCredentials().getAttributes();
        final Set<String> groups = new LinkedHashSet<>();
        GROUP_ATTRIBUTES.stream()
                .map(attributes::get)
                .filter(Objects::nonNull)
                .flatMap(Collection::stream)
                .filter(Objects::nonNull)
                .map(v -> String.valueOf(v).strip())
                .filter(v -> !v.isEmpty())
                .forEach(groups::add);
        return groups;
    }
}
