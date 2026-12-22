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

import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.threea.spi.MhMechanismAuthentication;
import org.springframework.security.authentication.AbstractAuthenticationToken;

import java.io.Serial;

/**
 * plan 079: the Authentication of a REST request that carries an SSO session token. Its principal is an
 * {@link Account} - as every authentication's in MH - holding the roles of the group the person signed in as.
 */
public final class SsoAuthentication extends AbstractAuthenticationToken implements MhMechanismAuthentication {

    @Serial
    private static final long serialVersionUID = 5583926181350291417L;

    private final Account principal;

    public SsoAuthentication(Account principal) {
        super(principal.getAuthorities());
        this.principal = principal;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return "";
    }

    @Override
    public Account getPrincipal() {
        return principal;
    }

    @Override
    public String mechanism() {
        return SsoAuthenticationMechanism.CODE;
    }
}
