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

import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.threea.spi.MhAuthenticationMechanism;
import org.jspecify.annotations.Nullable;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * plan 079, item 20: the {@code iam} mechanism - machines on AWS (Processors, MCP clients, {@code /ws/**}) sign in with
 * their IAM role, no secret. On when {@code mh.3a.iam.enabled} is true ({@link IamProperties}); the role mapping and its
 * management exist either way.
 *
 * <p>Error code prefix: {@code 05.108.} (unique to this class).
 */
public final class IamAuthenticationMechanism implements MhAuthenticationMechanism {

    public static final String CODE = EnumsApi.RoleManager.iam.name();

    private final boolean enabled;
    private final @Nullable IamAuthenticationFilter filter;

    /** @param filter the request filter - {@code null} only for a mechanism that isn't enabled */
    public IamAuthenticationMechanism(boolean enabled, @Nullable IamAuthenticationFilter filter) {
        this.enabled = enabled;
        this.filter = filter;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public boolean enabled() {
        return enabled;
    }

    @Override
    public void configure(HttpSecurity http) {
        if (filter == null) {
            throw new IllegalStateException("05.108.010 the iam mechanism isn't enabled - it has no filter to add");
        }
        http.addFilterBefore(filter, UsernamePasswordAuthenticationFilter.class);
    }

    @Nullable IamAuthenticationFilter filter() {
        return filter;
    }
}
