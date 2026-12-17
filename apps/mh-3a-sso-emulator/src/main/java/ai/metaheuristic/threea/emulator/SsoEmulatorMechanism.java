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

package ai.metaheuristic.threea.emulator;

import ai.metaheuristic.threea.spi.MhAuthenticationMechanism;
import jakarta.servlet.Filter;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * plan 079, 2026-12-17 - the SSO emulator as one more mechanism of the 3A SPI: it adds the emulator's pages
 * ({@link SsoEmulatorFilter}) to MH's chain. It authenticates nobody itself - the people it signs in reach MH as
 * any provider's people do, through the {@code sso} mechanism. The bean exists only with
 * {@code mh.3a.sso-emulator.enabled=true} ({@link SsoEmulatorAutoConfiguration}).
 */
public final class SsoEmulatorMechanism implements MhAuthenticationMechanism {

    public static final String CODE = "sso-emulator";

    private final Filter filter;

    public SsoEmulatorMechanism(Filter filter) {
        this.filter = filter;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public void configure(HttpSecurity http) {
        http.addFilterBefore(filter, UsernamePasswordAuthenticationFilter.class);
    }

    public Filter filter() {
        return filter;
    }
}
