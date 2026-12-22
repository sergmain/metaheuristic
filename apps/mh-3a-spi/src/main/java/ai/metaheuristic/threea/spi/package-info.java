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

/**
 * The SPI of MH's 3A - authentication, authorization, audit.
 *
 * <p>The Dispatcher's security filter chain applies every enabled {@link ai.metaheuristic.threea.spi.MhAuthenticationMechanism}
 * after its common part (CORS, stateless sessions, headers, URL rules); several mechanisms may be active at once.
 * Every event of {@link ai.metaheuristic.threea.spi.MhAuditEventType} goes to the {@link ai.metaheuristic.threea.spi.MhAuditSink}
 * of the active implementation. A Processor takes the credential it presents to a Dispatcher from the
 * {@link ai.metaheuristic.threea.spi.MhDispatcherCredentialProvider} that serves the lookup's auth type.
 *
 * <p>Nothing of MH is a dependency of this package: an implementation lives in MH's own modules
 * ({@code srv} for the password one, {@code mh-3a-sso}, {@code mh-aws}).
 */
@NullMarked
package ai.metaheuristic.threea.spi;

import org.jspecify.annotations.NullMarked;
