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

package ai.metaheuristic.aws.threea;

import ai.metaheuristic.ai.dispatcher.account.ExternalAccountService;
import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.ai.dispatcher.beans.IamRoleMapping;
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
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * plan 079, item 20: authenticates a request that carries {@code Authorization: MH-AWS-IAM <signed request>} - a
 * Processor's REST call, its websocket handshake, an MCP client's call. {@link IamRequestVerifier} tells which IAM role
 * signed it; the role's mapping in MH_IAM_ROLE_MAPPING gives the company and the roles; the role's external account in
 * that company ({@code MANAGED_BY} = {@code iam}) is the principal, created at the role's first request.
 *
 * <p>A role mapped to one company signs in to it. A role mapped to several names the company in {@value #COMPANY_HEADER}
 * (its UNIQUE_ID) - a machine has nobody to choose for it.
 *
 * <p>A request without this scheme passes untouched. One that doesn't hold is a 401
 * ({@link MhAuditEventType#AUTH_FAILURE}, the reason in its details); the request goes no further.
 */
public final class IamAuthenticationFilter extends OncePerRequestFilter {

    /** The company a role mapped to several companies signs in to. */
    public static final String COMPANY_HEADER = "X-MH-Company";

    static final String PREFIX = IamSignedRequest.SCHEME + " ";

    /** The role's external account in a company, created when it doesn't exist yet. */
    @FunctionalInterface
    public interface ExternalAccounts {
        Account findOrCreate(String roleArn, long companyUniqueId, String roles);
    }

    private final IamRequestVerifier verifier;
    private final Function<String, List<IamRoleMapping>> mappingsByRoleArn;
    private final ExternalAccounts accounts;
    private final Consumer<MhAuditEvent> audit;
    private final Clock clock;

    public IamAuthenticationFilter(IamRequestVerifier verifier, Function<String, List<IamRoleMapping>> mappingsByRoleArn,
                                   ExternalAccounts accounts, Consumer<MhAuditEvent> audit, Clock clock) {
        this.verifier = verifier;
        this.mappingsByRoleArn = mappingsByRoleArn;
        this.accounts = accounts;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        final String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            chain.doFilter(request, response);
            return;
        }
        final IamRequestVerifier.Outcome outcome = verifier.verify(header.substring(PREFIX.length()));
        if (outcome instanceof IamRequestVerifier.Refused(String reason, String callerArn)) {
            refuse(response, reason, callerArn, null, null);
            return;
        }
        final String roleArn = ((IamRequestVerifier.Accepted) outcome).roleArn();

        final List<IamRoleMapping> mappings = mappingsByRoleArn.apply(roleArn);
        final String company = request.getHeader(COMPANY_HEADER);
        final IamRoleMapping mapping;
        if (company != null) {
            final long companyUniqueId;
            try {
                companyUniqueId = Long.parseLong(company.strip());
            }
            catch (NumberFormatException e) {
                refuse(response, "malformed-company", roleArn, null, null);
                return;
            }
            mapping = mappings.stream().filter(m -> Objects.equals(m.companyId, companyUniqueId)).findFirst().orElse(null);
            if (mapping == null) {
                refuse(response, "no-mapping", roleArn, companyUniqueId, null);
                return;
            }
        }
        else if (mappings.size() == 1) {
            mapping = mappings.getFirst();
        }
        else {
            refuse(response, mappings.isEmpty() ? "no-mapping" : "ambiguous-mapping", roleArn, null, null);
            return;
        }

        final Account account = accounts.findOrCreate(roleArn, mapping.companyId, mapping.roles);
        if (!account.enabled || account.deleted) {
            refuse(response, "account-disabled", roleArn, mapping.companyId, account.id);
            return;
        }
        final SecurityContext context = SecurityContextHolder.getContextHolderStrategy().createEmptyContext();
        context.setAuthentication(new IamAuthentication(ExternalAccountService.principalOf(account, mapping.roles)));
        SecurityContextHolder.getContextHolderStrategy().setContext(context);
        chain.doFilter(request, response);
    }

    private void refuse(HttpServletResponse response, String reason, @Nullable String roleArn, @Nullable Long companyUniqueId,
                        @Nullable Long accountId) {
        audit.accept(new MhAuditEvent(MhAuditEventType.AUTH_FAILURE, Instant.now(clock), IamAuthenticationMechanism.CODE, roleArn,
                companyUniqueId, accountId, Map.of("reason", reason)));
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, IamSignedRequest.SCHEME);
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }
}
