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

package ai.metaheuristic.ai.source_code;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeService;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.SourceCodeGraph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DSL v4 (plan 078 Phase 3): a stored source code returns the successor its {@code successors} block names for an
 * outcome. MH stores and returns successors; it starts nothing.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class SourceCodeSuccessorsTest extends PreparingSourceCode {

    @Autowired private SourceCodeService sourceCodeService;

    private static final String MHSC_SOURCE = """
            source "test-078-successors-1.0" {
                variables {
                    <- x
                }
                check := internal mh.nop {
                    <- x
                }
                successors {
                    on "VERIFIED" -> "nrvv-whole-line-1.0"
                    on "UNRESOLVED" -> "nrvv-requirement-repair-1.0" by person
                }
            }
            """;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("inline://test-078-successors", EnumsApi.SourceCodeLang.mhsc, MHSC_SOURCE);
    }

    private Long sourceCodeId() {
        return Objects.requireNonNull(preparingSourceCodeData.getSourceCode()).id;
    }

    @Test
    public void test_successorStartedOnItsOwn() {
        assertEquals(new SourceCodeGraph.Successor("VERIFIED", "nrvv-whole-line-1.0", false),
                sourceCodeService.successorOf(sourceCodeId(), "VERIFIED"));
    }

    @Test
    public void test_successorStartedByPerson() {
        assertEquals(new SourceCodeGraph.Successor("UNRESOLVED", "nrvv-requirement-repair-1.0", true),
                sourceCodeService.successorOf(sourceCodeId(), "UNRESOLVED"));
    }

    @Test
    public void test_outcomeTheBlockDoesNotName() {
        assertNull(sourceCodeService.successorOf(sourceCodeId(), "REJECTED"));
        assertNull(sourceCodeService.successorOf(sourceCodeId(), "verified"), "an outcome is matched exactly");
    }

    @Test
    public void test_sourceCodeThatDoesNotExist() {
        assertNull(sourceCodeService.successorOf(Long.MAX_VALUE, "VERIFIED"));
    }
}
