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

package ai.metaheuristic.threea.emulator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * plan 079, 2026-12-17 - {@link EmulatedUsers}: q and qqq with 123 in their groups; a wrong name or password is
 * refused alike; a person is added once, with valid values only.
 *
 * @author Sergio Lissner
 * Date: 12/17/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class EmulatedUsersTest {

    @Test
    public void test_qAndQqqWith123() {
        final EmulatedUsers users = new EmulatedUsers();

        assertEquals(new EmulatedUsers.User("q", EmulatedUsers.MAIN_ADMINS_GROUP), users.authenticate("q", "123"));
        assertEquals(new EmulatedUsers.User("qqq", EmulatedUsers.COMPANY_2_ADMINS_GROUP), users.authenticate("qqq", "123"));
        assertEquals("q@mh-emulator.local", users.authenticate("q", "123").nameId());
    }

    @Test
    public void test_aWrongNameOrPasswordIsRefusedAlike() {
        final EmulatedUsers users = new EmulatedUsers();

        assertNull(users.authenticate("q", "1234"));
        assertNull(users.authenticate("q", ""));
        assertNull(users.authenticate("nobody", "123"));
        assertNull(users.authenticate(null, "123"));
        assertNull(users.authenticate("q", null));
    }

    @Test
    public void test_aPersonIsAddedOnce() {
        final EmulatedUsers users = new EmulatedUsers();

        final EmulatedUsers.User added = users.add("user3", "pw-3", EmulatedUsers.COMPANY_2_ADMINS_GROUP);

        assertEquals(added, users.authenticate("user3", "pw-3"));
        assertEquals(List.of("q", "qqq", "user3"), users.all().stream().map(EmulatedUsers.User::username).toList());
        final EmulatedUsers.Refused again = assertThrows(EmulatedUsers.Refused.class, () -> users.add("user3", "other", "g"));
        assertEquals(409, again.status);
        assertEquals(added, users.authenticate("user3", "pw-3"), "the first one stays");
        assertEquals(409, assertThrows(EmulatedUsers.Refused.class, () -> users.add("q", "x", "g")).status, "q can't be replaced");
    }

    @Test
    public void test_onlyValidValuesAreAdded() {
        final EmulatedUsers users = new EmulatedUsers();

        for (String[] values : new String[][]{
                {null, "pw", "g"}, {"", "pw", "g"}, {"User3", "pw", "g"}, {"user 3", "pw", "g"}, {"-user", "pw", "g"},
                {"user3", null, "g"}, {"user3", "", "g"}, {"user3", "x".repeat(101), "g"},
                {"user3", "pw", null}, {"user3", "pw", ""}, {"user3", "pw", "a group"}}) {
            final EmulatedUsers.Refused refused = assertThrows(EmulatedUsers.Refused.class, () -> users.add(values[0], values[1], values[2]),
                    String.join(",", java.util.Arrays.stream(values).map(String::valueOf).toList()));
            assertEquals(400, refused.status);
        }
        assertEquals(2, users.all().size());
    }
}
