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
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.saml2.core.Saml2Error;
import org.springframework.security.saml2.core.Saml2ErrorCodes;
import org.springframework.security.saml2.provider.service.authentication.Saml2AuthenticationException;
import org.springframework.security.saml2.provider.service.authentication.Saml2AuthenticationToken;

import java.io.Serial;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.function.LongFunction;
import java.util.stream.Collectors;

/**
 * plan 079, item 13: every SSO provider carries a required list of allowed e-mail domains, and a NameID outside it is
 * refused. Accounts are keyed by the e-mail across providers, so a provider must not sign in a person of a domain it
 * doesn't own.
 *
 * <p>The domain is the part of the NameID after its last {@code '@'}, compared case-insensitively and exactly: a
 * subdomain is a domain of its own and must be listed itself.
 *
 * <p>Error code prefix: {@code 01.794.} (unique to this class).
 */
public final class AllowedDomainsCheck {

    /** {@link Saml2Error#getErrorCode()} of a refused NameID. */
    public static final String ERROR_CODE = "nameid_domain_not_allowed";

    private AllowedDomainsCheck() {
    }

    /** The comma-separated ALLOWED_DOMAINS of a provider as a set of lower-case domains; blanks are dropped. */
    public static Set<String> parse(@Nullable String allowedDomains) {
        if (allowedDomains == null) {
            return Set.of();
        }
        return Arrays.stream(allowedDomains.split(","))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .map(s -> s.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The lower-case domain of an e-mail NameID, or {@code null} when it has no local part or no domain. */
    public static @Nullable String domainOf(@Nullable String nameId) {
        if (nameId == null) {
            return null;
        }
        final int at = nameId.lastIndexOf('@');
        if (at < 1) {
            return null;
        }
        final String domain = nameId.substring(at + 1).strip();
        return domain.isEmpty() ? null : domain.toLowerCase(Locale.ROOT);
    }

    public static boolean isAllowed(@Nullable String nameId, @Nullable String allowedDomains) {
        final String domain = domainOf(nameId);
        return domain != null && parse(allowedDomains).contains(domain);
    }

    /**
     * Wraps the SAML authentication provider: an assertion it accepted is refused when its NameID is outside the
     * allowed domains of the provider that signed it, or when that provider is no longer enabled.
     */
    public static AuthenticationProvider guard(AuthenticationProvider samlProvider, LongFunction<@Nullable SsoProvider> enabledProviderById) {
        return new AuthenticationProvider() {
            @Override
            public @Nullable Authentication authenticate(Authentication authentication) throws AuthenticationException {
                final Authentication result = samlProvider.authenticate(authentication);
                if (result == null) {
                    return null;
                }
                final String registrationId = ((Saml2AuthenticationToken) authentication).getRelyingPartyRegistration().getRegistrationId();
                final Long id = DbRelyingPartyRegistrationRepository.parseId(registrationId);
                final SsoProvider provider = id == null ? null : enabledProviderById.apply(id);
                if (provider == null) {
                    throw new Saml2AuthenticationException(new Saml2Error(Saml2ErrorCodes.RELYING_PARTY_REGISTRATION_NOT_FOUND,
                            "01.794.020 SSO provider #" + registrationId + " is no longer enabled"));
                }
                if (!isAllowed(result.getName(), provider.allowedDomains)) {
                    throw new NameIdDomainNotAllowedException(result.getName(), registrationId);
                }
                return result;
            }

            @Override
            public boolean supports(Class<?> authentication) {
                return samlProvider.supports(authentication);
            }
        };
    }

    /** A valid assertion whose NameID is outside the allowed domains of its provider. */
    public static final class NameIdDomainNotAllowedException extends Saml2AuthenticationException {
        @Serial
        private static final long serialVersionUID = -4419867208870135563L;

        public final String nameId;
        public final String registrationId;

        public NameIdDomainNotAllowedException(String nameId, String registrationId) {
            super(new Saml2Error(ERROR_CODE,
                    "01.794.010 the NameID's domain is not among the allowed domains of SSO provider #" + registrationId));
            this.nameId = nameId;
            this.registrationId = registrationId;
        }
    }
}
