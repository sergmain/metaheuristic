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

package ai.metaheuristic.threea.emulator.rest;

import ai.metaheuristic.ai.Consts;
import ai.metaheuristic.ai.dispatcher.beans.Account;
import ai.metaheuristic.threea.emulator.EmulatedUsers;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * plan 079, 2026-12-17 - the people of the SSO emulator, managed as MH's SSO is: by the management company only -
 * reading for {@code MAIN_ADMIN}, {@code MAIN_OPERATOR}, {@code MAIN_SUPPORT}, adding for {@code MAIN_ADMIN}, and the
 * principal an account of company 1. A person added here is the identity provider's new user (user, 2026-12-17: "that 3rd
 * user is only for testing MH functionality of adding a new user in SSO deployment scenario"): MH learns of the person
 * at the first sign-in, through the group's mapping. Held in memory - a restart forgets it.
 */
@RestController
public class SsoEmulatorRestController {

    public static final String BASE = "/rest/v1/dispatcher/sso-emulator";

    private static final String READ = "hasAnyRole('MAIN_ADMIN', 'MAIN_OPERATOR', 'MAIN_SUPPORT')";
    private static final String WRITE = "hasAnyRole('MAIN_ADMIN')";

    public record NewUser(@Nullable String username, @Nullable String password, @Nullable String group) {}

    public record UserView(String username, String nameId, String group) {
        static UserView of(EmulatedUsers.User u) {
            return new UserView(u.username(), u.nameId(), u.group());
        }
    }

    private final EmulatedUsers users;

    public SsoEmulatorRestController(EmulatedUsers users) {
        this.users = users;
    }

    @GetMapping(BASE + "/users")
    @PreAuthorize(READ)
    public List<UserView> users(Authentication authentication) {
        managementCompany(authentication);
        return users.all().stream().map(UserView::of).toList();
    }

    @PostMapping(BASE + "/users")
    @PreAuthorize(WRITE)
    public UserView add(Authentication authentication, @RequestBody NewUser user) {
        managementCompany(authentication);
        return UserView.of(users.add(user.username(), user.password(), user.group()));
    }

    @ExceptionHandler(EmulatedUsers.Refused.class)
    public ResponseEntity<Map<String, String>> refused(EmulatedUsers.Refused e) {
        return ResponseEntity.status(e.status).body(Map.of("error", e.error, "message", String.valueOf(e.getMessage())));
    }

    private static void managementCompany(Authentication authentication) {
        if (!(authentication.getPrincipal() instanceof Account account) || !Consts.MANAGEMENT_COMPANY_ID.equals(account.companyId)) {
            throw new EmulatedUsers.Refused(403, "not-management-company", "the SSO emulator is managed by the management company only");
        }
    }
}
