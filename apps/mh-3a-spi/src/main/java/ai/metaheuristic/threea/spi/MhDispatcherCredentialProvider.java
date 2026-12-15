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
 * Processor side: the credential a Processor presents to a Dispatcher.
 *
 * <p>One provider per auth type of the Processor's dispatcher lookup ({@code EnumsApi.AuthType}): {@code basic} - the
 * lookup's REST username and password; {@code iam} - a request signed with the task's IAM role. The header is asked
 * for per request, because a credential may expire (a signed STS request does).
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
public interface MhDispatcherCredentialProvider {

    /** The name of the {@code EnumsApi.AuthType} this provider serves. */
    String authType();

    /** The value of the {@code Authorization} header of one request to the Dispatcher named in the request. */
    String authorizationHeader(MhDispatcherCredentialRequest request);
}
