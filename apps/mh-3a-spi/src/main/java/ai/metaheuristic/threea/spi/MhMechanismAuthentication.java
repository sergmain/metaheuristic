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

/**
 * An {@code Authentication} that names the {@link MhAuthenticationMechanism} it comes from - the {@code mechanism} of
 * the {@link MhAuditEvent}s recorded for its requests. A mechanism whose authentication type says nothing about it
 * (a bearer token, an IAM-signed request) implements this on the {@code Authentication} it puts into the security
 * context.
 */
public interface MhMechanismAuthentication {

    /** {@link MhAuthenticationMechanism#code()} of the mechanism that authenticated the request. */
    String mechanism();
}
