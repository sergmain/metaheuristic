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

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.ai.dispatcher.beans.SsoGroupMapping;
import ai.metaheuristic.ai.dispatcher.beans.SsoProvider;
import ai.metaheuristic.ai.sec.SecConsts;
import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongFunction;

/**
 * plan 079, item 17: authenticates a REST request that carries {@code Authorization: Bearer <session token>}. The token
 * is only the start: on every request the account must still exist, be enabled and belong to the token's company, the
 * group mapping must still exist in that company and its provider still be enabled - disabling the account, deleting
 * the mapping or disabling the provider revokes the token at once. The principal is the account holding the roles of
 * the mapping, under the rule a password account follows too: {@code ROLE_SERVER_REST_ACCESS} only in the management
 * company.
 *
 * <p>A request without a bearer token passes untouched. A bearer token that doesn't hold is a 401
 * ({@link MhAuditEventType#AUTH_FAILURE}); the request goes no further.
 */
public final class SsoBearerTokenFilter extends OncePerRequestFilter {

    static final String BEARER = "Bearer ";

    private final BearerTokenService tokens;
    private final LongFunction<@Nullable Account> accountById;
    private final LongFunction<@Nullable SsoGroupMapping> mappingById;
    private final LongFunction<@Nullable SsoProvider> enabledProviderById;
    private final Consumer<MhAuditEvent> audit;

    public SsoBearerTokenFilter(BearerTokenService tokens, LongFunction<@Nullable Account> accountById,
                                LongFunction<@Nullable SsoGroupMapping> mappingById,
                                LongFunction<@Nullable SsoProvider> enabledProviderById, Consumer<MhAuditEvent> audit) {
        this.tokens = tokens;
        this.accountById = accountById;
        this.mappingById = mappingById;
        this.enabledProviderById = enabledProviderById;
        this.audit = audit;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        final String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            chain.doFilter(request, response);
            return;
        }
        final BearerTokenService.Session session = tokens.readSession(header.substring(BEARER.length()).strip());
        final Account account = session == null ? null : accountById.apply(session.accountId());
        final SsoGroupMapping mapping = session == null ? null : mappingById.apply(session.mappingId());
        final String refusal = refusal(session, account, mapping);
        if (refusal != null) {
            audit.accept(new MhAuditEvent(MhAuditEventType.AUTH_FAILURE, Instant.now(), SsoAuthenticationMechanism.CODE,
                    account == null ? null : account.username, session == null ? null : session.companyUniqueId(),
                    session == null ? null : session.accountId(), Map.of("reason", refusal)));
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\"");
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        final SecurityContext context = SecurityContextHolder.getContextHolderStrategy().createEmptyContext();
        context.setAuthentication(new SsoAuthentication(principalOf(Objects.requireNonNull(account), Objects.requireNonNull(mapping).roles)));
        SecurityContextHolder.getContextHolderStrategy().setContext(context);
        chain.doFilter(request, response);
    }

    /** Why the token doesn't hold, or {@code null} when it does. */
    private @Nullable String refusal(BearerTokenService.@Nullable Session session, @Nullable Account account, @Nullable SsoGroupMapping mapping) {
        if (session == null) {
            return "invalid-token";
        }
        if (account == null) {
            return "account-gone";
        }
        if (!account.enabled || account.deleted) {
            return "account-disabled";
        }
        if (!SsoAuthenticationMechanism.CODE.equals(account.managedBy) || !Objects.equals(account.companyId, session.companyUniqueId())) {
            return "account-mismatch";
        }
        if (mapping == null || !Objects.equals(mapping.companyId, session.companyUniqueId())) {
            return "mapping-gone";
        }
        if (mapping.providerId == null || enabledProviderById.apply(mapping.providerId) == null) {
            return "provider-disabled";
        }
        return null;
    }

    /** A copy of the account row - never the cached entity - holding the roles of the group the person signed in as. */
    static Account principalOf(Account row, String roles) {
        final Account p = new Account();
        p.id = row.id;
        p.version = row.version;
        p.companyId = row.companyId;
        p.username = row.username;
        p.password = null;
        p.accountNonExpired = row.accountNonExpired;
        p.accountNonLocked = row.accountNonLocked;
        p.credentialsNonExpired = row.credentialsNonExpired;
        p.enabled = row.enabled;
        p.createdOn = row.createdOn;
        p.roles = roles;
        p.managedBy = row.managedBy;
        p.extSubject = row.extSubject;
        p.extProviderId = row.extProviderId;
        p.deleted = row.deleted;
        p.headRevisionId = row.headRevisionId;
        if (!Consts.MANAGEMENT_COMPANY_ID.equals(p.companyId) && p.accountRoles.hasRole(SecConsts.ROLE_SERVER_REST_ACCESS)) {
            p.accountRoles.removeRole(SecConsts.ROLE_SERVER_REST_ACCESS);
        }
        return p;
    }
}
