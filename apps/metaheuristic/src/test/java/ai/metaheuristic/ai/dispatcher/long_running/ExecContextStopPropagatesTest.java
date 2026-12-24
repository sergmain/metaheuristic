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
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextFSM;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextSyncService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTopLevelService;
import ai.metaheuristic.ai.preparing.MhInternalTaskPipelineRunner;
import ai.metaheuristic.ai.preparing.PreparingData;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.OperationStatusRest;
import ai.metaheuristic.commons.account.UserContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Plan 078 Phase 4 (decision 8): STOPPED and STARTED of a parent ExecContext pass to every child ExecContext, down the tree -
 * a child is an ExecContext whose parent is that parent: one {@code mh.exec-source-code} started and registered as
 * long-running, or one created with its root and parent only, as NRVV's capability step creates its run's ExecContext.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class ExecContextStopPropagatesTest extends PreparingSourceCode {

    @Autowired private LongRunningTestSupport support;
    @Autowired private MhInternalTaskPipelineRunner pipelineRunner;
    @Autowired private ExecContextTopLevelService execContextTopLevelService;
    @Autowired private ExecContextFSM execContextFSM;

    /** A child that waits: its one Task runs an external Function, which no Processor runs - only the test's simulation. */
    private static final String WAIT_CHILD = """
            source "test-078-stop-wait-child-1.0" {
                variables {
                    <- in1
                    -> out1
                }
                mul := mh.test-078-wait_1.0 {
                    <- in1
                    -> out1
                }
            }
            """;

    /** A parent with one capability step: the waiting child. */
    private static final String ONE_CALL_PARENT = """
            source "test-078-stop-one-call-parent-1.0" {
                variables {
                    <- x
                }
                call := internal mh.exec-source-code {
                    <- x
                    -> y
                    meta source-code-uid = "test-078-stop-wait-child-1.0"
                }
            }
            """;

    /** A middle ExecContext: itself a child, its one Task starts the waiting child. */
    private static final String MIDDLE = """
            source "test-078-stop-middle-1.0" {
                variables {
                    <- in1
                    -> out1
                }
                call := internal mh.exec-source-code {
                    <- in1
                    -> out1
                    meta source-code-uid = "test-078-stop-wait-child-1.0"
                }
            }
            """;

    /** A parent whose child is the middle one: root -> middle -> waiting leaf. */
    private static final String TWO_LEVEL_PARENT = """
            source "test-078-stop-two-level-parent-1.0" {
                variables {
                    <- x
                }
                call := internal mh.exec-source-code {
                    <- x
                    -> y
                    meta source-code-uid = "test-078-stop-middle-1.0"
                }
            }
            """;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/source_code/yaml/for-testing-exec-source-code-correct-sub-source-code.yaml", EnumsApi.SourceCodeLang.yaml, null);
    }

    private UserContext userContext() {
        final Long companyId = getCompany().getUniqueId();
        return new UserContext() {
            public Long getAccountId() {
                return getAccount().getId();
            }
            public Long getCompanyId() {
                return companyId;
            }
            public String getUsername() {
                return getAccount().getUsername();
            }
        };
    }

    /**
     * The parent created and run until its tree holds {@code depth} child ExecContexts, each registered as long-running,
     * and the deepest one's Task waits for the test's simulation. Returns the tree, the root first.
     */
    private List<Long> startTree(String parent, int depth) {
        support.ensureExternalFunction(LongRunningTestSupport.WAIT_FUNCTION);
        support.sourceCode(WAIT_CHILD, EnumsApi.SourceCodeLang.mhsc);
        support.sourceCode(MIDDLE, EnumsApi.SourceCodeLang.mhsc);
        final PreparingData.PreparingSourceCodeData main = support.sourceCode(parent, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl root = support.createAndStart(main, Map.of("x", new ExecContextData.VariableValue("7")));
        setExecContextForTest(root);
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).until(() -> {
            // only the internal Tasks run here - the waiting leaf's external Task runs in runTreeAtMost
            final List<Long> tree = support.treeOf(root.id);
            for (int i = 0; i < Math.min(tree.size(), depth); i++) {
                pipelineRunner.runOnePass(tree.get(i));
            }
            return support.treeOf(root.id).size() == depth + 1 && support.registrationsOf(root.id).size() == depth;
        });
        final List<Long> tree = support.treeOf(root.id);
        tree.forEach(id -> assertEquals(EnumsApi.ExecContextState.STARTED, support.state(id), "FIXTURE: the tree runs"));
        return tree;
    }

    private String statesOf(List<Long> tree) {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < tree.size(); i++) {
            sb.append("ec").append(i).append(' ').append(support.state(tree.get(i))).append('\n');
        }
        return sb.toString();
    }

    /**
     * Plan 078 Phase 6 gap: a child ExecContext of {@code parentId} in the tree of {@code rootId} with its root and parent
     * only - not registered as long-running, as NRVV's capability step creates its run's ExecContext; its one Task waits.
     */
    private Long unregisteredChildOf(Long rootId, Long parentId) {
        final PreparingData.PreparingSourceCodeData child = support.sourceCode(WAIT_CHILD, EnumsApi.SourceCodeLang.mhsc);
        final ExecContextImpl ec = support.createAndStartChild(child, Map.of("in1", new ExecContextData.VariableValue("5")),
                rootId, parentId);
        assertEquals(EnumsApi.ExecContextState.STARTED, support.state(ec.id), "FIXTURE: the unregistered child runs");
        assertTrue(support.registrationsOf(rootId).stream().noneMatch(r -> r.execContextId.equals(ec.id)),
                "FIXTURE: the child isn't registered as long-running");
        return ec.id;
    }

    /** STOPPED on the parent stops its child too. */
    @Test
    public void test_stoppedParentStopsItsChild() {
        final List<Long> tree = startTree(ONE_CALL_PARENT, 1);
        final ExecContextImpl root = getExecContextForTest();
        final OperationStatusRest status = execContextTopLevelService.execContextTargetState(
                tree.getFirst(), EnumsApi.ExecContextState.STOPPED, root.companyId);
        assertEquals(EnumsApi.OperationStatus.OK, status.status, status.getErrorMessagesAsStr());
        assertEquals("ec0 STOPPED\nec1 STOPPED\n", statesOf(tree));
    }

    /**
     * The REST path on a middle ExecContext stops it and its child, not its parent.
     */
    @Test
    public void test_stoppedMiddleStopsItsChild_restPath() {
        final List<Long> tree = startTree(TWO_LEVEL_PARENT, 2);
        final OperationStatusRest status = execContextTopLevelService.changeExecContextState("STOPPED", tree.get(1), userContext());
        assertEquals(EnumsApi.OperationStatus.OK, status.status, status.getErrorMessagesAsStr());
        assertEquals("ec0 STARTED\nec1 STOPPED\nec2 STOPPED\n", statesOf(tree));
    }

    /** A stopped tree doesn't advance - the child's waiting Task isn't run; STARTED starts both again and the tree ends. */
    @Test
    public void test_startedAgain_runsBoth_theChildsEndCompletesTheParentsTask() {
        final List<Long> tree = startTree(ONE_CALL_PARENT, 1);
        final ExecContextImpl root = getExecContextForTest();
        execContextTopLevelService.execContextTargetState(tree.getFirst(), EnumsApi.ExecContextState.STOPPED, root.companyId);
        assertEquals("ec0 STOPPED\nec1 STOPPED\n", statesOf(tree));
        assertFalse(support.runTreeAtMost(tree.getFirst(), 3), "a stopped tree doesn't end");
        assertTrue(support.describeTree(tree.getFirst()).contains("mul@1=NONE"), "the child's Task didn't run: " + support.describeTree(tree.getFirst()));

        final OperationStatusRest started = execContextTopLevelService.execContextTargetState(
                tree.getFirst(), EnumsApi.ExecContextState.STARTED, root.companyId);
        assertEquals(EnumsApi.OperationStatus.OK, started.status, started.getErrorMessagesAsStr());
        assertEquals("ec0 STARTED\nec1 STARTED\n", statesOf(tree));
        final boolean ended = support.runTreeAtMost(tree.getFirst(), 30);
        final String actual = support.describeTree(tree.getFirst());
        System.out.println("=== startedAgain === ended " + ended + "\n" + actual + "\n===");
        assertTrue(ended, actual);
        assertEquals("""
                ec0 FINISHED root=- parent=-
                  call@1=OK y=7
                  mh.finish@1=OK
                ec1 FINISHED root=ec0 parent=ec0
                  mh.finish@1=OK
                  mul@1=OK out1=7
                registrations=0""", actual);
    }

    /** Two levels: STOPPED on the root stops the middle and the leaf; STARTED starts all three and the tree ends. */
    @Test
    public void test_twoLevels_stoppedAndStartedAgain() {
        final List<Long> tree = startTree(TWO_LEVEL_PARENT, 2);
        final ExecContextImpl root = getExecContextForTest();
        execContextTopLevelService.execContextTargetState(tree.getFirst(), EnumsApi.ExecContextState.STOPPED, root.companyId);
        assertEquals("ec0 STOPPED\nec1 STOPPED\nec2 STOPPED\n", statesOf(tree));

        execContextTopLevelService.execContextTargetState(tree.getFirst(), EnumsApi.ExecContextState.STARTED, root.companyId);
        assertEquals("ec0 STARTED\nec1 STARTED\nec2 STARTED\n", statesOf(tree));
        final boolean ended = support.runTreeAtMost(tree.getFirst(), 40);
        final String actual = support.describeTree(tree.getFirst());
        System.out.println("=== twoLevels === ended " + ended + "\n" + actual + "\n===");
        assertTrue(ended, actual);
        assertTrue(actual.startsWith("ec0 FINISHED"), actual);
        assertTrue(actual.contains("call@1=OK y=7"), actual);
        assertTrue(actual.endsWith("registrations=0"), actual);
    }

    /**
     * Plan 078 Phase 6 gap: the REST path on the middle ExecContext reaches a child of it that has its root and parent but
     * isn't registered as long-running.
     */
    @Test
    public void test_stoppedMiddleStopsItsUnregisteredChild_restPath() {
        final List<Long> tree = startTree(TWO_LEVEL_PARENT, 2);
        final Long extra = unregisteredChildOf(tree.getFirst(), tree.get(1));
        final OperationStatusRest status = execContextTopLevelService.changeExecContextState("STOPPED", tree.get(1), userContext());
        assertEquals(EnumsApi.OperationStatus.OK, status.status, status.getErrorMessagesAsStr());
        assertEquals("ec0 STARTED\nec1 STOPPED\nec2 STOPPED\nextra STOPPED\n", statesOf(tree) + "extra " + support.state(extra) + "\n");
    }

    /**
     * Plan 078 Phase 6 gap: STOPPED and STARTED of the root pass to a grandchild that has its root and parent but isn't
     * registered as long-running.
     */
    @Test
    public void test_stoppedAndStartedRoot_passToAnUnregisteredGrandchild() {
        final List<Long> tree = startTree(TWO_LEVEL_PARENT, 2);
        final Long extra = unregisteredChildOf(tree.getFirst(), tree.get(1));
        final ExecContextImpl root = getExecContextForTest();
        execContextTopLevelService.execContextTargetState(tree.getFirst(), EnumsApi.ExecContextState.STOPPED, root.companyId);
        assertEquals("ec0 STOPPED\nec1 STOPPED\nec2 STOPPED\nextra STOPPED\n", statesOf(tree) + "extra " + support.state(extra) + "\n");
        execContextTopLevelService.execContextTargetState(tree.getFirst(), EnumsApi.ExecContextState.STARTED, root.companyId);
        assertEquals("ec0 STARTED\nec1 STARTED\nec2 STARTED\nextra STARTED\n", statesOf(tree) + "extra " + support.state(extra) + "\n");
    }

    /**
     * A child that has finished, still registered (its finish not yet handled), keeps its state: the parent's STOPPED and
     * STARTED change only a child that is STARTED or STOPPED.
     */
    @Test
    public void test_finishedChild_isNotChanged() {
        final List<Long> tree = startTree(ONE_CALL_PARENT, 1);
        final ExecContextImpl root = getExecContextForTest();
        final Long childId = tree.get(1);
        // the child ends without its mh.finish - no finish event, the registration stays
        ExecContextSyncService.getWithSync(childId,
                () -> execContextFSM.changeExecContextStateWithTx(EnumsApi.ExecContextState.FINISHED, childId, root.companyId));
        assertEquals(1, support.registrationsOf(tree.getFirst()).size(), "FIXTURE: the finished child is still registered");

        execContextTopLevelService.execContextTargetState(tree.getFirst(), EnumsApi.ExecContextState.STOPPED, root.companyId);
        assertEquals("ec0 STOPPED\nec1 FINISHED\n", statesOf(tree));
        execContextTopLevelService.execContextTargetState(tree.getFirst(), EnumsApi.ExecContextState.STARTED, root.companyId);
        assertEquals("ec0 STARTED\nec1 FINISHED\n", statesOf(tree));
    }
}
