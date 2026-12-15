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
import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import ai.metaheuristic.threea.spi.MhAuthenticationMechanism;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.saml2.Saml2Exception;
import org.springframework.security.saml2.core.Saml2Error;
import org.springframework.security.saml2.core.Saml2ErrorCodes;
import org.springframework.security.saml2.provider.service.authentication.AbstractSaml2AuthenticationRequest;
import org.springframework.security.saml2.provider.service.authentication.OpenSaml5AuthenticationProvider;
import org.springframework.security.saml2.provider.service.authentication.Saml2AuthenticationException;
import org.springframework.security.saml2.provider.service.metadata.OpenSaml5MetadataResolver;
import org.springframework.security.saml2.provider.service.web.HttpSessionSaml2AuthenticationRequestRepository;
import org.springframework.security.saml2.provider.service.web.OpenSaml5AuthenticationTokenConverter;
import org.springframework.security.saml2.provider.service.web.Saml2AuthenticationRequestRepository;
import org.springframework.security.saml2.provider.service.web.Saml2MetadataFilter;
import org.springframework.security.saml2.provider.service.web.Saml2WebSsoAuthenticationRequestFilter;
import org.springframework.security.saml2.provider.service.web.authentication.OpenSaml5AuthenticationRequestResolver;
import org.springframework.security.saml2.provider.service.web.authentication.Saml2WebSsoAuthenticationFilter;
import org.springframework.security.web.authentication.AuthenticationConverter;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * plan 079: the {@code sso} authentication mechanism - people sign in through a SAML 2.0 identity provider of
 * MH_SSO_PROVIDER. MH is the service provider and keeps Spring Security's endpoints (item 9): the sign-in start
 * {@value #SIGN_IN_START}, the assertion consumer {@value #ASSERTION_CONSUMER}, the entity ID and metadata
 * {@value #SP_METADATA}; the registration id is the provider's row id. The assertion reaches MH through the browser;
 * MH checks its signature with the provider's certificate from the stored metadata and makes no outbound call.
 *
 * <p>The three SAML filters of Spring Security are added to the chain directly, not through
 * {@code HttpSecurity.saml2Login()}. That configurer, given a registration repository that can't list its providers -
 * this one can't, the providers change at run time - registers {@code /login} as the authentication entry point for
 * every request that accepts HTML, XHTML, an image or plain text: the chain's 401 would become a redirect to a page MH
 * doesn't have, and with {@code local} disabled that redirect would be the only entry point. Added directly, the filters
 * answer their own three paths and nothing else; every other answer of the chain stays as it was.
 *
 * <p>Between the sign-in start and the assertion consumer the sent {@code AuthnRequest} is kept in an HTTP session -
 * Spring Security's default repository - so a response that names a request is accepted only from the browser that
 * started the sign-in. That session lives only for the SAML round-trip; the REST API stays stateless.
 *
 * <p>Error code prefix: {@code 01.793.} (unique to this class).
 */
@Slf4j
public class SsoAuthenticationMechanism implements MhAuthenticationMechanism {

    public static final String CODE = "sso";

    public static final String SIGN_IN_START = "/saml2/authenticate/{registrationId}";
    public static final String ASSERTION_CONSUMER = "/login/saml2/sso/{registrationId}";
    public static final String SP_METADATA = "/saml2/service-provider-metadata/{registrationId}";

    private final DbRelyingPartyRegistrationRepository registrations;
    private final Saml2WebSsoAuthenticationRequestFilter signInStartFilter;
    private final Saml2MetadataFilter metadataFilter;
    private final Saml2WebSsoAuthenticationFilter assertionConsumerFilter;
    // plan 079, Phase 10: the UI's return URL kept at the sign-in start; the session token of REST requests
    private final @Nullable Filter returnUrlCaptureFilter;
    private final @Nullable Filter bearerTokenFilter;

    public SsoAuthenticationMechanism(DbRelyingPartyRegistrationRepository registrations,
                                      LongFunction<@Nullable SsoProvider> enabledProviderById,
                                      AuthenticationSuccessHandler successHandler,
                                      AuthenticationFailureHandler failureHandler) {
        this(registrations, enabledProviderById, successHandler, failureHandler, null, null);
    }

    /**
     * @param returnUrlCaptureFilter before the sign-in start - {@link SsoReturnUrls#captureFilter}
     * @param bearerTokenFilter after the SAML filters - {@link SsoBearerTokenFilter}
     */
    public SsoAuthenticationMechanism(DbRelyingPartyRegistrationRepository registrations,
                                      LongFunction<@Nullable SsoProvider> enabledProviderById,
                                      AuthenticationSuccessHandler successHandler,
                                      AuthenticationFailureHandler failureHandler,
                                      @Nullable Filter returnUrlCaptureFilter,
                                      @Nullable Filter bearerTokenFilter) {
        this.registrations = registrations;
        this.returnUrlCaptureFilter = returnUrlCaptureFilter;
        this.bearerTokenFilter = bearerTokenFilter;
        final Saml2AuthenticationRequestRepository<AbstractSaml2AuthenticationRequest> requests = new HttpSessionSaml2AuthenticationRequestRepository();

        final OpenSaml5AuthenticationRequestResolver requestResolver = new OpenSaml5AuthenticationRequestResolver(registrations);
        requestResolver.setRequestMatcher(PathPatternRequestMatcher.withDefaults().matcher(SIGN_IN_START));
        this.signInStartFilter = new Saml2WebSsoAuthenticationRequestFilter(requestResolver);
        this.signInStartFilter.setAuthenticationRequestRepository(requests);

        this.metadataFilter = new Saml2MetadataFilter(registrations, new OpenSaml5MetadataResolver());

        final RequestMatcher assertionConsumer = PathPatternRequestMatcher.withDefaults().matcher(ASSERTION_CONSUMER);
        final OpenSaml5AuthenticationTokenConverter responses = new OpenSaml5AuthenticationTokenConverter(registrations);
        responses.setAuthenticationRequestRepository(requests);
        responses.setRequestMatcher(assertionConsumer);
        // a response carrying an assertion arrives by HTTP-POST; SAML doesn't send it by HTTP-Redirect
        responses.setShouldConvertGetRequests(false);
        this.assertionConsumerFilter = new Saml2WebSsoAuthenticationFilter(refusingUnknownProviders(responses, assertionConsumer, registrations), ASSERTION_CONSUMER);
        this.assertionConsumerFilter.setAuthenticationRequestRepository(requests);
        this.assertionConsumerFilter.setAuthenticationManager(
                new ProviderManager(AllowedDomainsCheck.guard(new OpenSaml5AuthenticationProvider(), enabledProviderById)));
        this.assertionConsumerFilter.setAuthenticationSuccessHandler(successHandler);
        this.assertionConsumerFilter.setAuthenticationFailureHandler(failureHandler);
        // the SAML authentication is never the principal of a REST request: no session keeps it
        this.assertionConsumerFilter.setSecurityContextRepository(new RequestAttributeSecurityContextRepository());
    }

    /**
     * A response posted for a provider that has no registration - unknown, disabled, unusable metadata - is refused
     * unread. Spring's converter would otherwise parse the anonymous payload to look the provider up by its Issuer,
     * and a payload that isn't SAML escapes the filter as a {@link Saml2Exception}, not as a refused sign-in. A
     * {@link Saml2Exception} of the converter is turned into one for the same reason.
     */
    static AuthenticationConverter refusingUnknownProviders(AuthenticationConverter responses, RequestMatcher assertionConsumer,
                                                            DbRelyingPartyRegistrationRepository registrations) {
        return request -> {
            final String registrationId = assertionConsumer.matcher(request).getVariables().get("registrationId");
            if (registrationId == null || registrations.findByRegistrationId(registrationId) == null) {
                throw new Saml2AuthenticationException(new Saml2Error(Saml2ErrorCodes.RELYING_PARTY_REGISTRATION_NOT_FOUND,
                        "01.793.020 no enabled SSO provider #" + registrationId));
            }
            try {
                return responses.convert(request);
            }
            catch (Saml2Exception e) {
                throw new Saml2AuthenticationException(new Saml2Error(Saml2ErrorCodes.MALFORMED_RESPONSE_DATA,
                        "01.793.030 the SAML response to SSO provider #" + registrationId + " can't be read"), e);
            }
        };
    }

    @Override
    public String code() {
        return CODE;
    }

    /** Switched on by data: with no enabled row in MH_SSO_PROVIDER every SAML path refuses. */
    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public void configure(HttpSecurity http) {
        filters().forEach(f -> http.addFilterBefore(f, UsernamePasswordAuthenticationFilter.class));
    }

    /**
     * The sign-in start, the service provider's metadata and the assertion consumer, in the chain's order - with the
     * return-URL capture before them and the bearer token after them, when given.
     */
    public List<Filter> filters() {
        return Stream.of(returnUrlCaptureFilter, signInStartFilter, metadataFilter, assertionConsumerFilter, bearerTokenFilter)
                .filter(Objects::nonNull)
                .map(f -> (Filter) f)
                .toList();
    }

    public DbRelyingPartyRegistrationRepository registrations() {
        return registrations;
    }

    /**
     * A refused SAML response - unknown or disabled provider, wrong signature, expired or foreign assertion, NameID
     * outside the allowed domains - is an {@link MhAuditEventType#AUTH_FAILURE} and a 401.
     */
    public static AuthenticationFailureHandler auditingFailureHandler(Consumer<MhAuditEvent> audit) {
        return auditingFailureHandler(audit, List::of);
    }

    /**
     * plan 079, Phase 10: as {@link #auditingFailureHandler(Consumer)}, and when the sign-in started with a return URL
     * the browser goes back to it with {@code #}{@value SsoReturnUrls#FRAGMENT_ERROR}{@code =<SAML error code>} instead
     * of the 401.
     */
    public static AuthenticationFailureHandler auditingFailureHandler(Consumer<MhAuditEvent> audit, Supplier<List<String>> corsAllowedOrigins) {
        return (request, response, exception) -> {
            final String registrationId = registrationIdOf(request);
            final Map<String, String> details = new LinkedHashMap<>();
            details.put("provider", registrationId);
            details.put("reason", exception instanceof Saml2AuthenticationException e
                    ? e.getSaml2Error().getErrorCode()
                    : exception.getClass().getSimpleName());
            final String subject = exception instanceof AllowedDomainsCheck.NameIdDomainNotAllowedException e ? e.nameId : null;
            audit.accept(new MhAuditEvent(MhAuditEventType.AUTH_FAILURE, Instant.now(), CODE, subject, null, null, details));
            log.info("01.793.010 SSO sign-in through provider #{} refused: {}", registrationId, exception.getMessage());
            final String returnUrl = SsoReturnUrls.takeReturnUrl(request, corsAllowedOrigins.get(), false);
            if (returnUrl != null) {
                response.sendRedirect(SsoReturnUrls.withFragment(returnUrl, SsoReturnUrls.FRAGMENT_ERROR, details.get("reason")));
                return;
            }
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        };
    }

    /**
     * plan 079, Phase 9: no group mapping is consulted yet - the account, the choice of the group and the bearer token
     * come with Phase 10 - so a person whose sign-in is accepted is refused as one with no mapped group (item 15):
     * {@link MhAuditEventType#ACCESS_DENIED} and a 403.
     *
     * <p>Since Phase 10 the Dispatcher wires {@link SsoSuccessHandler} instead.
     */
    public static AuthenticationSuccessHandler refusingSuccessHandler(Consumer<MhAuditEvent> audit) {
        return (request, response, authentication) -> {
            final Map<String, String> details = new LinkedHashMap<>();
            details.put("provider", registrationIdOf(request));
            details.put("reason", "no-mapped-group");
            audit.accept(new MhAuditEvent(MhAuditEventType.ACCESS_DENIED, Instant.now(), CODE, authentication.getName(), null, null, details));
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        };
    }

    /**
     * The {@code {registrationId}} of a SAML path - its last segment, at most 64 characters since it comes from the
     * caller - or an empty string.
     */
    static String registrationIdOf(HttpServletRequest request) {
        final String uri = request.getRequestURI();
        if (uri == null) {
            return "";
        }
        final String last = uri.substring(uri.lastIndexOf('/') + 1);
        return last.length() > 64 ? last.substring(0, 64) : last;
    }
}
