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

import ai.metaheuristic.ai.Globals;
import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.MhSharedItTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.WebApplicationContext;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/**
 * Plan 079, Phase 22 - the security chain of an assembly without password sign-in ({@code mh.3a.local.enabled=false},
 * the AWS one): the anonymous paths stay open; a request with no usable credential - none, or HTTP Basic, which
 * nothing reads there - is refused as {@link ThreeACharacterizationTest} pins it with password sign-in on.
 *
 * <p>Real Spring context and real H2 of UT harness V3, its own context for the property. No doubles. Paths a rule lets
 * through are probed where no handler exists: 404 = let through, 401 = no authentication, 403 = denied.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@SpringBootTest(classes = MhComplexTestConfig.class, properties = "mh.3a.local.enabled=false")
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ThreeALocalOffTest extends MhSharedItTest {

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired private Globals globals;

    private MockMvc mockMvc;

    @BeforeEach
    public void setupMockMvc() {
        mockMvc = webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
    }

    @Test
    public void test_passwordSignInIsOff() {
        assertFalse(globals.threeALocalEnabled);
    }

    @Test
    public void test_anonymousPathsStayOpen() throws Exception {
        assertEquals("test-index", status(get("/test-index"), 200));
        assertEquals("Metaheuristic", status(get("/rest/v1/dispatcher/anon/ping"), 200));
    }

    @Test
    public void test_noCredentialIsRefused() throws Exception {
        status(get("/rest/v1/no-such-endpoint"), 401);
        status(get("/rest/v1/dispatcher/status/no-such-endpoint"), 401);
        status(get("/ws/no-such-endpoint"), 401);
        status(get("/no-such-path"), 401);
    }

    @Test
    public void test_basicIsNoCredential() throws Exception {
        status(get("/rest/v1/no-such-endpoint").with(httpBasic("q", "123")), 401);
        status(get("/rest/v1/no-such-endpoint").with(httpBasic("rest_user", "123")), 401);
    }

    // ---------------------------------------------------------------------------------------------------------

    private String status(MockHttpServletRequestBuilder request, int expected) throws Exception {
        final MvcResult result = mockMvc.perform(request).andReturn();
        assertEquals(expected, result.getResponse().getStatus(),
                "status of " + result.getRequest().getMethod() + " " + result.getRequest().getRequestURI());
        return result.getResponse().getContentAsString();
    }
}
