/*
 * Metaheuristic, Copyright (C) 2017-2025, Innovation platforms, LLC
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

package ai.metaheuristic.ai.yaml.dispatcher_lookup;

import ai.metaheuristic.ai.processor.processor_environment.StandaloneDispatcherLookupExtendedParams;
import ai.metaheuristic.ai.sec.DispatcherCredentialService;
import ai.metaheuristic.ai.sec.PasswordDispatcherCredentialProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * @author Sergio Lissner
 * Date: 9/27/2023
 * Time: 1:01 AM
 */
@Execution(ExecutionMode.CONCURRENT)
public class DispatcherLookupExtendedParamsTest {

    @Test
    public void test_lookupExtendedMap_not_null() {
        StandaloneDispatcherLookupExtendedParams p = new StandaloneDispatcherLookupExtendedParams("123",
                new DispatcherCredentialService(List.of(new PasswordDispatcherCredentialProvider()))::authorizationHeader);
        assertNotNull(p.lookupExtendedMap);
    }
}
