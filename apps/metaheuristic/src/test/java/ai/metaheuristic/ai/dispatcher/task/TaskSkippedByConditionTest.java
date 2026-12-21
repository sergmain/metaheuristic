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

package ai.metaheuristic.ai.dispatcher.task;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.long_running.LongRunningTestSupport;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.api.EnumsApi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A Task SKIPPED by its own {@code when} takes the Task after it in its sequence with it: that Task ends SKIPPED, its
 * own body never runs ({@code EnumsApi.SkipPolicy.normal} - "propagate SKIPPED state in current taskContext and in all
 * children"). The ExecContext still finishes: {@code mh.finish} always runs.
 *
 * <p>The negative assertion MH had none of: the tests with a {@code when} assert the gated Task itself is SKIPPED, the
 * gate wrapped so that nothing follows it in its sequence ({@code TestEvaluationOfConditionBoolean},
 * {@code TestDuplicateBranchAfterReset}).
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class TaskSkippedByConditionTest extends PreparingSourceCode {

    @Autowired private LongRunningTestSupport support;

    /** {@code gated} is skipped by its {@code when} ({@code flag} is false); {@code next} follows it. */
    private static final String STEP = """
            source "test-when-skips-next-step-1.0" {
                first := internal mh.evaluation {
                    -> flag: ext=".txt"
                    meta expression = "flag = false"
                }
                gated := internal mh.evaluation {
                    <- flag
                    -> a: ext=".txt"
                    when flag
                    meta expression = "a = 1"
                }
                next := internal mh.evaluation {
                    -> b: ext=".txt"
                    meta expression = "b = 2"
                }
            }
            """;

    /** The gate {@code mh.nop} with sub-processes is skipped by its {@code when}; {@code next} follows it. */
    private static final String GATE = """
            source "test-when-skips-next-gate-1.0" {
                first := internal mh.evaluation {
                    -> flag: ext=".txt"
                    meta expression = "flag = false"
                }
                gate := internal mh.nop {
                    <- flag
                    when flag
                    sequential {
                        inside := internal mh.evaluation {
                            -> a: ext=".txt"
                            meta expression = "a = 1"
                        }
                    }
                }
                next := internal mh.evaluation {
                    -> b: ext=".txt"
                    meta expression = "b = 2"
                }
            }
            """;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/source_code/yaml/for-testing-exec-source-code-correct-sub-source-code.yaml", EnumsApi.SourceCodeLang.yaml, null);
    }

    private EnumsApi.TaskExecState stateOf(Long execContextId, String processCode) {
        return EnumsApi.TaskExecState.from(support.task(execContextId, processCode, "1").execState);
    }

    @Test
    public void test_stepSkippedByItsWhen_theNextStepIsSkipped() {
        final PreparingData.PreparingSourceCodeData data = support.sourceCode(STEP, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl ec = support.createAndStart(data, Map.of());
        setExecContextForTest(ec);
        final boolean ended = support.runTreeAtMost(ec.id, 30);
        final String tree = support.describeTree(ec.id);
        System.out.println("=== step ===\n" + tree + "===");

        assertTrue(ended, tree);
        assertTrue(tree.startsWith("ec0 FINISHED"), tree);
        assertEquals(EnumsApi.TaskExecState.OK, stateOf(ec.id, "first"), tree);
        assertEquals(EnumsApi.TaskExecState.SKIPPED, stateOf(ec.id, "gated"), "skipped by its own when: " + tree);
        assertEquals(EnumsApi.TaskExecState.SKIPPED, stateOf(ec.id, "next"), "the Task after a Task skipped by its when: " + tree);
        assertFalse(tree.contains(" b="), "next's body never ran: " + tree);
        assertEquals(EnumsApi.TaskExecState.OK, stateOf(ec.id, "mh.finish"), tree);
    }

    @Test
    public void test_gateSkippedByItsWhen_theNextStepIsSkipped() {
        final PreparingData.PreparingSourceCodeData data = support.sourceCode(GATE, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl ec = support.createAndStart(data, Map.of());
        setExecContextForTest(ec);
        final boolean ended = support.runTreeAtMost(ec.id, 30);
        final String tree = support.describeTree(ec.id);
        System.out.println("=== gate ===\n" + tree + "===");

        assertTrue(ended, tree);
        assertTrue(tree.startsWith("ec0 FINISHED"), tree);
        assertEquals(EnumsApi.TaskExecState.SKIPPED, stateOf(ec.id, "gate"), "skipped by its own when: " + tree);
        assertFalse(tree.contains(" a="), "the gate's sub-process never ran: " + tree);
        assertEquals(EnumsApi.TaskExecState.SKIPPED, stateOf(ec.id, "next"), "the Task after a Task skipped by its when: " + tree);
        assertFalse(tree.contains(" b="), "next's body never ran: " + tree);
        assertEquals(EnumsApi.TaskExecState.OK, stateOf(ec.id, "mh.finish"), tree);
    }
}
