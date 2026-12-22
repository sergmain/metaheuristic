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

import java.io.IOException;

/**
 * plan 079, item 20: sends a machine's signed request to STS - {@link StsHttpGateway} in a Dispatcher, a fake STS in
 * the tests. {@link IamRequestVerifier} calls it only with a request for its configured endpoint.
 */
@FunctionalInterface
public interface StsGateway {

    /** STS's answer: the HTTP status and the body. */
    record Answer(int status, String body) {}

    Answer send(IamSignedRequest request) throws IOException;
}
