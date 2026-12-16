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

import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.threea.spi.MhMechanismAuthentication;
import org.springframework.security.authentication.AbstractAuthenticationToken;

import java.io.Serial;

/**
 * plan 079, item 20: a request a machine signed with its IAM role. The principal is the role's external account in the
 * company of the mapping it signed in through, holding that mapping's roles.
 */
public final class IamAuthentication extends AbstractAuthenticationToken implements MhMechanismAuthentication {

    @Serial
    private static final long serialVersionUID = 6610377458806405239L;

    private final Account principal;

    public IamAuthentication(Account principal) {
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
        return IamAuthenticationMechanism.CODE;
    }
}
