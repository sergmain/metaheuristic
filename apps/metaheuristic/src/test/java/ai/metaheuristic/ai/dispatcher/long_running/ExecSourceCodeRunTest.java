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

package ai.metaheuristic.ai.dispatcher.long_running;

import ai.metaheuristic.ai.MhComplexTestConfig;
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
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

import static ai.metaheuristic.ai.dispatcher.long_running.LongRunningTestSupport.resource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 078 Phase 0: {@code mh.exec-source-code} run end to end - a parent ExecContext's Task runs a child ExecContext as
 * a long-running one, and the child's outputs come back to the Task. Each case pins the golden text of the whole tree
 * ({@link LongRunningTestSupport#describeTree}).
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecSourceCodeRunTest extends PreparingSourceCode {

    @Autowired private LongRunningTestSupport support;

    private static final String FACTORIAL_MAIN = "source_code/yaml/mh-factorial-main-1.8.yaml";
    private static final String FACTORIAL_RECURSION = "source_code/yaml/mh-factorial-recursion-1.17.yaml";

    /** The factorial pair's main with factorialOf = 0: the recursion stops at its first level. */
    private static final String FACTORIAL_OF_0_MAIN = """
            version: 3
            source:
              strictNaming: true
              uid: mh-factorial-main-of-0-078-1.0
              variables:
                globals:
                  - mh_int_0
                  - mh_int_1
                  - mh_int_zero
              processes:
                - code: mh.exec-source-code
                  name: mh.exec-source-code
                  function:
                    code: mh.exec-source-code
                    context: internal
                  inputs:
                    - name: mh_int_0
                    - name: mh_int_1
                    - name: mh_int_zero
                  outputs:
                    - name: resultOutput
                      ext: .txt
                  metas:
                    - source-code-uid: mh-factorial-recursion-1.17
            """;

    /**
     * 5! = 120 through six recursion levels. In every level but the last, {@code mh.evaluation0} is SKIPPED by its own
     * {@code when} and the {@code mh.nop} after it still runs - its own {@code when} decides (defect 1, plan 078 Phase 0:
     * a Task skipped by its condition is passed, not dead). Every child keeps the root of the tree, and its parent is the
     * level above it.
     */
    private static final String FACTORIAL_OF_5 = """
            ec0 FINISHED root=- parent=-
              mh.exec-source-code@1=OK resultOutput=120
              mh.finish@1=OK
            ec1 FINISHED root=ec0 parent=ec0
              mh.evaluation0@1=SKIPPED
              mh.evaluation1@1,2#0=OK index=1
              mh.evaluation2@1,2#0=OK
              mh.exec-source-code@1,2#0=OK subResult=120
              mh.finish@1=OK
              mh.multiply:1.2@1,2#0=OK result=1
              mh.nop@1=OK
            ec2 FINISHED root=ec0 parent=ec1
              mh.evaluation0@1=SKIPPED
              mh.evaluation1@1,2#0=OK index=2
              mh.evaluation2@1,2#0=OK
              mh.exec-source-code@1,2#0=OK subResult=120
              mh.finish@1=OK
              mh.multiply:1.2@1,2#0=OK result=2
              mh.nop@1=OK
            ec3 FINISHED root=ec0 parent=ec2
              mh.evaluation0@1=SKIPPED
              mh.evaluation1@1,2#0=OK index=3
              mh.evaluation2@1,2#0=OK
              mh.exec-source-code@1,2#0=OK subResult=120
              mh.finish@1=OK
              mh.multiply:1.2@1,2#0=OK result=6
              mh.nop@1=OK
            ec4 FINISHED root=ec0 parent=ec3
              mh.evaluation0@1=SKIPPED
              mh.evaluation1@1,2#0=OK index=4
              mh.evaluation2@1,2#0=OK
              mh.exec-source-code@1,2#0=OK subResult=120
              mh.finish@1=OK
              mh.multiply:1.2@1,2#0=OK result=24
              mh.nop@1=OK
            ec5 FINISHED root=ec0 parent=ec4
              mh.evaluation0@1=SKIPPED
              mh.evaluation1@1,2#0=OK index=5
              mh.evaluation2@1,2#0=OK
              mh.exec-source-code@1,2#0=OK subResult=120
              mh.finish@1=OK
              mh.multiply:1.2@1,2#0=OK result=120
              mh.nop@1=OK
            ec6 FINISHED root=ec0 parent=ec5
              mh.evaluation0@1=OK
              mh.finish@1=OK
              mh.nop@1=SKIPPED
            registrations=0""";

    /** 0! = 1: the first child's {@code mh.evaluation0} runs, the {@code mh.nop} after it is SKIPPED by its own {@code when}. */
    private static final String FACTORIAL_OF_0_OBSERVED = """
            ec0 FINISHED root=- parent=-
              mh.exec-source-code@1=OK resultOutput=1
              mh.finish@1=OK
            ec1 FINISHED root=ec0 parent=ec0
              mh.evaluation0@1=OK
              mh.finish@1=OK
              mh.nop@1=SKIPPED
            registrations=0""";

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        // every case brings its own SourceCodes (LongRunningTestSupport.sourceCode); the harness's is the smallest valid one
        return new SourceCodeUriAndLang("/source_code/yaml/for-testing-exec-source-code-correct-sub-source-code.yaml", EnumsApi.SourceCodeLang.yaml, null);
    }

    private ExecContextImpl runFactorial(String mainSource) {
        support.ensureFactorialInfra();
        support.ensureGlobalVariable("mh_int_zero", "0");
        support.sourceCode(resource(FACTORIAL_RECURSION), EnumsApi.SourceCodeLang.yaml);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(mainSource, EnumsApi.SourceCodeLang.yaml);
        final ExecContextImpl root = support.createAndStart(main, Map.of());
        setExecContextForTest(root);
        support.runTree(root.id, 300);
        return root;
    }

    @Test
    public void test_factorialOf5() {
        final ExecContextImpl root = runFactorial(resource(FACTORIAL_MAIN));
        final String actual = support.describeTree(root.id);
        System.out.println("=== factorialOf5 ===\n" + actual + "\n===");
        assertEquals(FACTORIAL_OF_5, actual, "the factorial pair with factorialOf = 5");
        // a three-level (here six-level) recursion keeps one root id - the stored column, not only the params' graph
        for (Long ecId : support.treeOf(root.id).subList(1, 7)) {
            assertEquals(root.id, support.rootExecContextIdOf(ecId), "ExecContext #" + ecId + " must keep the root of the tree");
        }
    }

    @Test
    public void test_factorialOf0() {
        final ExecContextImpl root = runFactorial(FACTORIAL_OF_0_MAIN);
        final String actual = support.describeTree(root.id);
        System.out.println("=== factorialOf0 ===\n" + actual + "\n===");
        assertEquals(FACTORIAL_OF_0_OBSERVED, actual, "the factorial pair with factorialOf = 0");
    }
}
