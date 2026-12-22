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

import org.jspecify.annotations.Nullable;

/**
 * What a {@link MhDispatcherCredentialProvider} gets from the Processor's dispatcher lookup for one request. The
 * lookup's REST username and password are used by the {@code basic} provider only; a provider that needs no secret
 * ignores them.
 *
 * <p>{@link #toString()} never prints the password.
 *
 * @param dispatcherUrl the Dispatcher's URL as the lookup names it
 * @param restUsername  the lookup's REST username, when it has one
 * @param restPassword  the lookup's REST password, when it has one
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
public record MhDispatcherCredentialRequest(String dispatcherUrl, @Nullable String restUsername, @Nullable String restPassword) {

    @Override
    public String toString() {
        return "MhDispatcherCredentialRequest[dispatcherUrl=" + dispatcherUrl + ", restUsername=" + restUsername +
               ", restPassword=" + (restPassword == null ? "null" : "***") + "]";
    }
}
