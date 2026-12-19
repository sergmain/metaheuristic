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

package ai.metaheuristic.ai.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;
import java.util.Set;

import static ai.metaheuristic.ai.Consts.COMM_JVM_PROFILE;
import static ai.metaheuristic.ai.Consts.COMM_REMOTE_PROFILE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 081, Phase 1 - rules for the comm profiles (comm-remote / comm-jvm).
 */
@Execution(ExecutionMode.CONCURRENT)
public class SpringHelpersUtilsCommProfileTest {

    @Test
    public void test_getProfiles_dispatcherAndProcessor_noUnknown() {
        assertEquals(List.of(), SpringHelpersUtils.getProfiles("dispatcher,processor"));
    }

    @Test
    public void test_getProfiles_commJvm_known() {
        assertEquals(List.of(), SpringHelpersUtils.getProfiles("dispatcher,processor," + COMM_JVM_PROFILE));
    }

    @Test
    public void test_getProfiles_commRemote_known() {
        assertEquals(List.of(), SpringHelpersUtils.getProfiles("processor, " + COMM_REMOTE_PROFILE));
    }

    @Test
    public void test_checkCommProfiles_processorDispatcherCommRemote() {
        List<String> errors = SpringHelpersUtils.checkCommProfiles(Set.of("processor", "dispatcher", COMM_REMOTE_PROFILE));
        assertEquals(1, errors.size(), "processor+dispatcher+comm-remote must be rejected: " + errors);
    }

    @Test
    public void test_checkCommProfiles_processorDispatcherCommJvm() {
        List<String> errors = SpringHelpersUtils.checkCommProfiles(Set.of("processor", "dispatcher", COMM_JVM_PROFILE));
        assertTrue(errors.isEmpty(), "processor+dispatcher+comm-jvm: " + errors);
    }

    @Test
    public void test_checkCommProfiles_processorCommRemote() {
        List<String> errors = SpringHelpersUtils.checkCommProfiles(Set.of("processor", COMM_REMOTE_PROFILE));
        assertTrue(errors.isEmpty(), "processor+comm-remote: " + errors);
    }

    @Test
    public void test_checkCommProfiles_processorCommJvm() {
        List<String> errors = SpringHelpersUtils.checkCommProfiles(Set.of("processor", COMM_JVM_PROFILE));
        assertEquals(1, errors.size(), "processor+comm-jvm without dispatcher must be rejected: " + errors);
    }

    @Test
    public void test_checkCommProfiles_bothCommProfiles() {
        List<String> errors = SpringHelpersUtils.checkCommProfiles(Set.of("processor", "dispatcher", COMM_REMOTE_PROFILE, COMM_JVM_PROFILE));
        assertFalse(errors.isEmpty(), "both comm profiles must be rejected");
        assertTrue(errors.stream().anyMatch(o -> o.contains(COMM_REMOTE_PROFILE) && o.contains(COMM_JVM_PROFILE) && o.contains("together")),
                "no message about both comm profiles: " + errors);
    }

    @Test
    public void test_checkCommProfiles_commJvmWithoutProcessor() {
        List<String> errors = SpringHelpersUtils.checkCommProfiles(Set.of("dispatcher", COMM_JVM_PROFILE));
        assertEquals(1, errors.size(), "comm-jvm without processor must be rejected: " + errors);
    }

    @Test
    public void test_checkCommProfiles_commRemoteWithoutProcessor() {
        List<String> errors = SpringHelpersUtils.checkCommProfiles(Set.of("dispatcher", COMM_REMOTE_PROFILE));
        assertEquals(1, errors.size(), "comm-remote without processor must be rejected: " + errors);
    }

    @Test
    public void test_checkCommProfiles_processorDispatcherNoCommProfile() {
        List<String> errors = SpringHelpersUtils.checkCommProfiles(Set.of("processor", "dispatcher"));
        assertTrue(errors.isEmpty(), "processor+dispatcher without a comm profile: " + errors);
    }

    @Test
    public void test_checkCommProfiles_processorNoCommProfile() {
        List<String> errors = SpringHelpersUtils.checkCommProfiles(Set.of("processor"));
        assertTrue(errors.isEmpty(), "processor without a comm profile: " + errors);
    }

    // plan 081, Phase 14 - the comm profile derived at startup

    @Test
    public void test_deriveCommProfile_dispatcherAndProcessor() {
        assertEquals(COMM_JVM_PROFILE, SpringHelpersUtils.deriveCommProfile(Set.of("dispatcher", "processor")));
    }

    @Test
    public void test_deriveCommProfile_processorOnly() {
        assertEquals(COMM_REMOTE_PROFILE, SpringHelpersUtils.deriveCommProfile(Set.of("processor")));
    }

    @Test
    public void test_deriveCommProfile_processorCommRemoteGiven() {
        assertNull(SpringHelpersUtils.deriveCommProfile(Set.of("processor", COMM_REMOTE_PROFILE)));
    }

    @Test
    public void test_deriveCommProfile_dispatcherProcessorCommJvmGiven() {
        assertNull(SpringHelpersUtils.deriveCommProfile(Set.of("dispatcher", "processor", COMM_JVM_PROFILE)));
    }

    @Test
    public void test_deriveCommProfile_dispatcherOnly() {
        assertNull(SpringHelpersUtils.deriveCommProfile(Set.of("dispatcher")));
    }
}
