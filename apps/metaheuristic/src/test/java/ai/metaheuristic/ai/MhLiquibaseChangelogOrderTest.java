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

package ai.metaheuristic.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.List;

import static ai.metaheuristic.ai.MhLiquibaseAutoConfiguration.LiquibaseChangelogRegistrar.MH_CHANGELOG;
import static ai.metaheuristic.ai.MhLiquibaseAutoConfiguration.LiquibaseChangelogRegistrar.mhChangelogFirst;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Plan 079, Phase 6 - MH's own changelog runs before every other one, whatever order the classpath lists them in.
 *
 * @author Sergio Lissner
 * Date: 12/15/2026
 */
@Execution(ExecutionMode.CONCURRENT)
public class MhLiquibaseChangelogOrderTest {

    private static final String SELF_HOSTED = "classpath:database/self-hosted/self-hosted-changelog.yaml";
    private static final String LEGAL = "classpath:database/legal/legal-changelog.yaml";
    private static final String NRVV = "classpath:database/nrvv/nrvv-changelog.yaml";

    @Test
    public void test_mhMovesToTheFront() {
        assertEquals(List.of(MH_CHANGELOG, SELF_HOSTED, LEGAL, NRVV), mhChangelogFirst(List.of(SELF_HOSTED, LEGAL, MH_CHANGELOG, NRVV)));
    }

    @Test
    public void test_mhAlreadyFirstKeepsTheOrder() {
        assertEquals(List.of(MH_CHANGELOG, LEGAL, NRVV), mhChangelogFirst(List.of(MH_CHANGELOG, LEGAL, NRVV)));
    }

    @Test
    public void test_withoutMhTheOrderIsKept() {
        assertEquals(List.of(LEGAL, NRVV, SELF_HOSTED), mhChangelogFirst(List.of(LEGAL, NRVV, SELF_HOSTED)));
    }
}
