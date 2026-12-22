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

package ai.metaheuristic.threea.spi;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;

/**
 * One authentication mechanism of the Dispatcher - password, SSO, IAM. Several may be active at once.
 *
 * <p>The principal of every {@code Authentication} a mechanism produces is an
 * {@code ai.metaheuristic.ai.dispatcher.beans.Account} - the Dispatcher's controllers and its {@code UserContextService}
 * read the account and its company from it.
 *
 * <p>The Dispatcher's chain configures what is common to every mechanism (CORS, stateless sessions, headers, the URL
 * rules) and then calls {@link #configure(HttpSecurity)} of every mechanism whose {@link #enabled()} is true, in
 * bean order.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
public interface MhAuthenticationMechanism {

    /** The mechanism's code: {@code local}, {@code sso}, {@code iam}. */
    String code();

    boolean enabled();

    /** Adds this mechanism's authentication to the Dispatcher's filter chain. */
    void configure(HttpSecurity http);
}
