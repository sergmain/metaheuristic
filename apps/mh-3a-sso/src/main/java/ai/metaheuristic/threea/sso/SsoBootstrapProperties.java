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

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

import java.util.List;
import java.util.Map;

/**
 * plan 079, item 18: the bootstrap values of the {@code sso} mechanism -
 * <pre>
 * mh.3a.bootstrap.sso.providers.&lt;key&gt;.metadata          XML, or base64 of it
 * mh.3a.bootstrap.sso.providers.&lt;key&gt;.display-name
 * mh.3a.bootstrap.sso.providers.&lt;key&gt;.allowed-domains   comma-separated
 * mh.3a.bootstrap.sso.providers.&lt;key&gt;.groups[i].value / .company / .roles
 * mh.3a.bootstrap.sso.providers.&lt;key&gt;.groups.&lt;name&gt;.value / .company / .roles
 * </pre>
 * Since 2026-12-17 the groups are named entries, as the providers are ({@code ..._GROUPS_ADMINS_VALUE}): a deployment
 * template may leave any of them out. A list with a gap stopped the Dispatcher's start, and a group under a name was
 * dropped without a word. An index is still read - as the name {@code "0"}, {@code "1"}, ... - so a JSON array of
 * groups binds as before.
 * from wherever Spring reads properties: environment variables
 * ({@code MH_3A_BOOTSTRAP_SSO_PROVIDERS_<KEY>_METADATA}, ...), {@code SPRING_APPLICATION_JSON}, a configuration tree.
 * Every value is bound as text, so a value of the wrong kind never stops the binding: {@link SsoBootstrap} checks each
 * provider and refuses only the one with the bad value.
 */
public record SsoBootstrapProperties(@Nullable Map<String, Provider> providers) {

    public static final String PREFIX = "mh.3a.bootstrap.sso";

    public record Provider(@Nullable String metadata, @Nullable String displayName, @Nullable String allowedDomains,
                           @Nullable Map<String, Group> groups) {}

    public record Group(@Nullable String value, @Nullable String company, @Nullable String roles) {}

    public static SsoBootstrapProperties bind(Environment environment) {
        return Binder.get(environment).bind(PREFIX, SsoBootstrapProperties.class).orElse(new SsoBootstrapProperties(Map.of()));
    }
}
