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
 * The 3A events of the Dispatcher. A successful authentication of an ordinary request is not an event.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
public enum MhAuditEventType {
    /** An authentication attempt failed - wrong credential, unknown subject, refused assertion. */
    AUTH_FAILURE,
    /** An authenticated caller was refused - by a URL rule, or an SSO sign-in with no mapped group. */
    ACCESS_DENIED,
    /** A person signed in through the UI. */
    LOGIN,
    /** An external account was created on its first sign-in. */
    ACCOUNT_PROVISIONED,
    /** An account was created, enabled or disabled, or its roles or password changed. */
    ACCOUNT_CHANGED,
    /** The bootstrap inserted an SSO provider (or an IAM role mapping) from the environment. */
    SSO_BOOTSTRAPPED
}
