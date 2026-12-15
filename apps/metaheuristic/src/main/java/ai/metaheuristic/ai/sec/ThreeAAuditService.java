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

package ai.metaheuristic.ai.sec;

import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.threea.spi.MhAuditEvent;
import ai.metaheuristic.threea.spi.MhAuditEventType;
import ai.metaheuristic.threea.spi.MhAuditSink;
import ai.metaheuristic.threea.spi.MhMechanismAuthentication;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * The Dispatcher's 3A audit (plan 079): builds the {@link MhAuditEvent}s and hands each one to every {@link MhAuditSink}
 * bean. A credential never reaches an event.
 *
 * <p>Where the events come from: {@code AUTH_FAILURE} - Spring Security's authentication failure events, whichever
 * mechanism failed; {@code ACCESS_DENIED} - the security chain's AccessDeniedHandler (an authenticated caller refused);
 * {@code LOGIN} - {@code GET /rest/v1/user}, which the UI calls after a sign-in; {@code ACCOUNT_CHANGED} -
 * {@code AccountTxService}.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Service
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class ThreeAAuditService {

    private final ObjectProvider<MhAuditSink> sinks;

    public void record(MhAuditEvent event) {
        sinks.orderedStream().forEach(sink -> sink.record(event));
    }

    @EventListener
    public void onAuthenticationFailure(AbstractAuthenticationFailureEvent event) {
        final Authentication authentication = event.getAuthentication();
        record(new MhAuditEvent(MhAuditEventType.AUTH_FAILURE, Instant.now(), mechanismOf(authentication), authentication.getName(),
                null, null, Map.of("reason", event.getException().getClass().getSimpleName())));
    }

    public void accessDenied(@Nullable Authentication authentication, String method, String path) {
        final Account account = authentication != null && authentication.getPrincipal() instanceof Account a ? a : null;
        record(new MhAuditEvent(MhAuditEventType.ACCESS_DENIED, Instant.now(), mechanismOf(authentication),
                authentication == null ? null : authentication.getName(),
                account == null ? null : account.companyId, account == null ? null : account.id,
                Map.of("method", method, "path", path)));
    }

    public void login(Authentication authentication, Account account) {
        record(new MhAuditEvent(MhAuditEventType.LOGIN, Instant.now(), mechanismOf(authentication), account.username,
                account.companyId, account.id, Map.of()));
    }

    /**
     * @param change {@code created}, {@code enabled}, {@code disabled}, {@code roles}, {@code password}
     */
    public void accountChanged(String username, @Nullable Long companyUniqueId, @Nullable Long accountId, String change, Map<String, String> details) {
        final Map<String, String> all = new HashMap<>(details);
        all.put("change", change);
        record(new MhAuditEvent(MhAuditEventType.ACCOUNT_CHANGED, Instant.now(), null, username, companyUniqueId, accountId, all));
    }

    /** The code of the mechanism an Authentication comes from, when it can be told from its type. */
    public static @Nullable String mechanismOf(@Nullable Authentication authentication) {
        if (authentication instanceof MhMechanismAuthentication m) {
            return m.mechanism();
        }
        return authentication instanceof UsernamePasswordAuthenticationToken ? LocalAuthenticationMechanism.CODE : null;
    }
}
