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
 * Where the Dispatcher's 3A events go. The SPI defines the events ({@link MhAuditEventType}); each implementation
 * brings its own sink - the log category {@code mh.audit} for the password and SSO implementations, one JSON line on
 * stdout per event for the AWS one.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
public interface MhAuditSink {

    void record(MhAuditEvent event);
}
