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

package ai.metaheuristic.threea.sso;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 079, Phase 9 - {@link AllowedDomainsCheck}: the allowed domains of a provider and the domain of a NameID.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class AllowedDomainsCheckTest {

    @Test
    public void test_parseLowerCasesTrimsAndDropsBlanks() {
        assertEquals(Set.of("079.test", "sub.079.test"), AllowedDomainsCheck.parse(" 079.TEST ,, Sub.079.test , "));
    }

    @Test
    public void test_parseOfNothingIsEmpty() {
        assertEquals(Set.of(), AllowedDomainsCheck.parse(null));
        assertEquals(Set.of(), AllowedDomainsCheck.parse(""));
        assertEquals(Set.of(), AllowedDomainsCheck.parse(" , "));
    }

    @Test
    public void test_domainOfTakesThePartAfterTheLastAt() {
        assertEquals("079.test", AllowedDomainsCheck.domainOf("alice@079.test"));
        assertEquals("079.test", AllowedDomainsCheck.domainOf("Alice@079.TEST"));
        assertEquals("079.test", AllowedDomainsCheck.domainOf("\"a@b\"@079.test"));
    }

    @Test
    public void test_domainOfAMalformedNameIdIsNull() {
        assertNull(AllowedDomainsCheck.domainOf(null));
        assertNull(AllowedDomainsCheck.domainOf("alice"));
        assertNull(AllowedDomainsCheck.domainOf("@079.test"), "no local part");
        assertNull(AllowedDomainsCheck.domainOf("alice@"), "no domain");
        assertNull(AllowedDomainsCheck.domainOf("alice@  "), "no domain");
    }

    @Test
    public void test_isAllowedOnlyForAListedDomain() {
        assertTrue(AllowedDomainsCheck.isAllowed("alice@079.test", "079.test"));
        assertTrue(AllowedDomainsCheck.isAllowed("alice@sub.079.test", "079.test, sub.079.test"));
        assertFalse(AllowedDomainsCheck.isAllowed("alice@sub.079.test", "079.test"), "a subdomain is listed itself");
        assertFalse(AllowedDomainsCheck.isAllowed("alice@079.test.evil.example", "079.test"));
        assertFalse(AllowedDomainsCheck.isAllowed("alice@evil079.test", "079.test"));
        assertFalse(AllowedDomainsCheck.isAllowed("alice", "079.test"));
        assertFalse(AllowedDomainsCheck.isAllowed("alice@079.test", ""), "a provider with no domain signs in nobody");
        assertFalse(AllowedDomainsCheck.isAllowed("alice@079.test", null));
    }
}
