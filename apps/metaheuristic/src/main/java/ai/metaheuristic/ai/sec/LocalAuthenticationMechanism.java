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

import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.threea.spi.MhAuthenticationMechanism;
import lombok.RequiredArgsConstructor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;

import static org.springframework.security.config.Customizer.withDefaults;

/**
 * The {@code local} 3A mechanism (plan 079) - HTTP Basic against MH's own accounts: the master admin, the accounts of
 * {@code MH_ACCOUNT}, the standalone REST user ({@link CustomUserDetails}). People sign in with it in a self-hosted MH,
 * and Processors as {@code rest_user} wherever passwords are allowed. The AWS assembly switches it off with
 * {@code mh.3a.local.enabled=false}.
 *
 * <p>Basic authenticates through the global AuthenticationManager that Spring Security builds from the context's one
 * UserDetailsService, {@link CustomUserDetails} - as before plan 079 (pinned by {@code ThreeACharacterizationTest}).
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@RequiredArgsConstructor
public class LocalAuthenticationMechanism implements MhAuthenticationMechanism {

    public static final String CODE = "local";

    private final Globals globals;

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public boolean enabled() {
        return globals.threeALocalEnabled;
    }

    @Override
    public void configure(HttpSecurity http) {
        http.httpBasic(withDefaults());
    }
}
