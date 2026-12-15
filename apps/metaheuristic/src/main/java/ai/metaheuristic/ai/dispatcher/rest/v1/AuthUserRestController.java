/*
 * Metaheuristic, Copyright (C) 2017-2025, Innovation platforms, LLC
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

package ai.metaheuristic.ai.dispatcher.rest.v1;

import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.dispatcher.account.AccountService;
import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.ai.dispatcher.data.AccountData;
import ai.metaheuristic.ai.sec.ThreeAAuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.ArrayList;
import java.util.Collection;

@RestController
@RequestMapping("/rest/v1")
@Profile("dispatcher")
@CrossOrigin
@RequiredArgsConstructor(onConstructor_={@Autowired})
public class AuthUserRestController {

    private final Globals globals;
    private final AccountService accountService;
    private final ThreeAAuditService threeAAuditService;

    // this end-point is used by angular's part only
    @RequestMapping("/user")
    public AccountData.UserData user(Authentication authentication) {
        // plan 079: the principal of every 3A mechanism's Authentication is an Account - a password, SSO or IAM sign-in alike
        Account acc = (Account) authentication.getPrincipal();
        Collection<GrantedAuthority> authorities = new ArrayList<>(authentication.getAuthorities());
        // PUBLIC_NAME lives on the AccountRevision satellite — pull via the composer.
        AccountData.AccountWithRevision composed = accountService.getCurrent(acc.id);
        String publicName = composed != null ? composed.publicName() : "";
        // plan 079: the UI asks for its user right after a sign-in - that is the LOGIN of the 3A audit
        threeAAuditService.login(authentication, acc);
        return new AccountData.UserData(acc.username, publicName, authorities, acc.companyId, globals.activeProfiles);
    }


}

