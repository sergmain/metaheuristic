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

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

import java.util.List;

/**
 * plan 079, item 20: the bootstrap values of the {@code iam} mechanism -
 * <pre>
 * mh.3a.bootstrap.iam.roles[i].arn       arn:aws:iam::&lt;account&gt;:role/&lt;name&gt; (a path is dropped)
 * mh.3a.bootstrap.iam.roles[i].company   the company's UNIQUE_ID
 * mh.3a.bootstrap.iam.roles[i].roles     comma-separated
 * </pre>
 * from wherever Spring reads properties - {@code SPRING_APPLICATION_JSON} in the AWS deployment. The Processors' role
 * is mapped to company 1 with {@code ROLE_SERVER_REST_ACCESS, ROLE_ASSET_REST_ACCESS}; an admin role to company 1 with
 * {@code ROLE_MAIN_ADMIN} is the break-glass path with no password. Every value is bound as text, so a value of the wrong
 * kind never stops the binding: {@link IamBootstrap} checks each role and refuses only the one with the bad value.
 */
public record IamBootstrapProperties(@Nullable List<Role> roles) {

    public static final String PREFIX = "mh.3a.bootstrap.iam";

    public record Role(@Nullable String arn, @Nullable String company, @Nullable String roles) {}

    public static IamBootstrapProperties bind(Environment environment) {
        return Binder.get(environment).bind(PREFIX, IamBootstrapProperties.class).orElse(new IamBootstrapProperties(List.of()));
    }
}
