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

package ai.metaheuristic.ai.sec;

import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.threea.spi.MhDispatcherCredentialProvider;
import ai.metaheuristic.threea.spi.MhDispatcherCredentialRequest;
import org.springframework.http.HttpHeaders;

import java.nio.charset.StandardCharsets;

/**
 * Processor side of the {@code local} 3A mechanism (plan 079): HTTP Basic with the REST username and password of the
 * dispatcher lookup - the header {@code DispatcherLookupExtended} built itself before plan 079.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
public class PasswordDispatcherCredentialProvider implements MhDispatcherCredentialProvider {

    @Override
    public String authType() {
        return EnumsApi.AuthType.basic.name();
    }

    @Override
    public String authorizationHeader(MhDispatcherCredentialRequest request) {
        return "Basic " + HttpHeaders.encodeBasicAuth(request.restUsername(), request.restPassword(), StandardCharsets.US_ASCII);
    }
}
