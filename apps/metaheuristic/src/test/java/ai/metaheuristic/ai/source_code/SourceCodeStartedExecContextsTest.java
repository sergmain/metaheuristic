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
import ai.metaheuristic.ai.dispatcher.beans.ExecContextImpl;
import ai.metaheuristic.ai.dispatcher.data.ExecContextData;
import ai.metaheuristic.ai.dispatcher.data.SourceCodeData;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextCreatorTopLevelService;
import ai.metaheuristic.ai.dispatcher.exec_context.ExecContextTopLevelService;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeTxService;
import ai.metaheuristic.ai.dispatcher.source_code.SourceCodeUtils;
import ai.metaheuristic.ai.preparing.PreparingSourceCode;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.data.exec_context.ExecContextsListItem;
import ai.metaheuristic.commons.account.UserContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The 'Started ECs' page on the real stack: ExecContextRepository.findAllListItemsWithSourceCodeIdByExecStates() (JPQL),
 * SourceCodeTxService.getSourceCodesWithExecContexts() and the pairing with the company's SourceCodes.
 */
@SpringBootTest(classes = MhComplexTestConfig.class)
@ActiveProfiles({"dispatcher", "h2", "test", "mh-test-lm"})
@Execution(ExecutionMode.SAME_THREAD)
@AutoConfigureCache
public class SourceCodeStartedExecContextsTest extends PreparingSourceCode {

    @Autowired private SourceCodeTxService sourceCodeTxService;
    @Autowired private ExecContextTopLevelService execContextTopLevelService;
    @Autowired private ExecContextCreatorTopLevelService execContextCreatorTopLevelService;

    @Override
    public SourceCodeUriAndLang getSourceCodeAndLang() {
        return new SourceCodeUriAndLang("/source_code/yaml/default-source-code-for-testing.yaml", EnumsApi.SourceCodeLang.yaml, null);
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

    private SourceCodeData.SourceCodesWithExecContextsResult started() {
        return sourceCodeTxService.getSourceCodesWithExecContexts(List.of(EnumsApi.ExecContextState.STARTED), userContext());
    }

    private static List<Long> execContextIds(SourceCodeData.SourceCodesWithExecContextsResult result) {
        return result.items.stream().flatMap(o -> o.execContexts.stream()).map(o -> o.id).toList();
    }

    @Test
    public void test_startedExecContextIsListedUnderItsSourceCode_andLeavesTheListWhenStopped() {
        step_0_0_produce_tasks_and_start();
        final ExecContextImpl ec = getExecContextForTest();
        assertEquals(EnumsApi.ExecContextState.STARTED.code, ec.getState());

        final SourceCodeData.SourceCodesWithExecContextsResult result = started();

        final SourceCodeData.SourceCodeWithExecContexts item = result.items.stream()
                .filter(o -> Objects.equals(o.sourceCode.getId(), getSourceCode().getId()))
                .findFirst().orElse(null);
        assertNotNull(item, "the SourceCode of a STARTED ExecContext must be listed");

        final ExecContextsListItem listed = item.execContexts.stream()
                .filter(o -> Objects.equals(o.id, ec.id))
                .findFirst().orElse(null);
        assertNotNull(listed, "ExecContext #" + ec.id + " must be listed under SourceCode #" + getSourceCode().getId());
        assertEquals(ec.createdOn, listed.createdOn);
        assertEquals(ec.valid, listed.valid);
        assertEquals("STARTED", listed.getExecState());

        for (SourceCodeData.SourceCodeWithExecContexts o : result.items) {
            assertFalse(o.execContexts.isEmpty(), "SourceCode #" + o.sourceCode.getId() + " is listed without an ExecContext");
            assertEquals(getCompany().getUniqueId(), o.sourceCode.getCompanyId(), "only the company's own SourceCodes are listed");
            for (ExecContextsListItem e : o.execContexts) {
                assertEquals(EnumsApi.ExecContextState.STARTED.code, e.state, "ExecContext #" + e.id + " isn't STARTED");
            }
        }
        assertNotNull(result.assetMode);
        assertNotNull(result.batches);
        assertNotNull(result.experiments);

        execContextTopLevelService.execContextTargetState(ec.id, EnumsApi.ExecContextState.STOPPED, ec.companyId);

        assertFalse(execContextIds(started()).contains(ec.id), "a STOPPED ExecContext must not be listed");
    }

    private SourceCodeData.SourceCodesWithExecContextsResult startedAndStopped() {
        return sourceCodeTxService.getSourceCodesWithExecContexts(SourceCodeUtils.startedExecContextsPageStates(true), userContext());
    }

    private static @org.jspecify.annotations.Nullable ExecContextsListItem find(SourceCodeData.SourceCodesWithExecContextsResult result, Long sourceCodeId, Long execContextId) {
        return result.items.stream()
                .filter(o -> Objects.equals(o.sourceCode.getId(), sourceCodeId))
                .flatMap(o -> o.execContexts.stream())
                .filter(o -> Objects.equals(o.id, execContextId))
                .findFirst().orElse(null);
    }

    @Test
    public void test_includeStopped_stoppedExecContextIsListedWithItsState() {
        step_0_0_produce_tasks_and_start();
        final ExecContextImpl ec = getExecContextForTest();

        // STARTED - listed either way, with its state
        final ExecContextsListItem whileStarted = find(startedAndStopped(), getSourceCode().getId(), ec.id);
        assertNotNull(whileStarted, "a STARTED ExecContext must be listed with 'include stopped' on");
        assertEquals("STARTED", whileStarted.getExecState());

        execContextTopLevelService.execContextTargetState(ec.id, EnumsApi.ExecContextState.STOPPED, ec.companyId);

        // STOPPED - listed only with 'include stopped' on, and its state says so
        final ExecContextsListItem whileStopped = find(startedAndStopped(), getSourceCode().getId(), ec.id);
        assertNotNull(whileStopped, "a STOPPED ExecContext must be listed with 'include stopped' on");
        assertEquals(EnumsApi.ExecContextState.STOPPED.code, whileStopped.state);
        assertEquals("STOPPED", whileStopped.getExecState());
        assertNull(find(started(), getSourceCode().getId(), ec.id), "a STOPPED ExecContext must not be listed with 'include stopped' off");

        for (SourceCodeData.SourceCodeWithExecContexts o : startedAndStopped().items) {
            for (ExecContextsListItem e : o.execContexts) {
                assertTrue(e.state == EnumsApi.ExecContextState.STARTED.code || e.state == EnumsApi.ExecContextState.STOPPED.code,
                        "ExecContext #" + e.id + " is " + e.getExecState());
            }
        }
    }

    /** a STARTED ExecContext of the test's SourceCode, created with a parent link, as mh.exec-source-code or NRVV's capability step create one */
    private ExecContextImpl startChild(Long rootId, Long parentId) {
        final ExecContextCreatorService.ExecContextCreationResult result = execContextCreatorTopLevelService.createExecContextAndStart(
                getSourceCode().getId(), new ExecContextApiData.UserExecContext(getAccount().getId(), getCompany().getUniqueId()), true,
                new ExecContextData.RootAndParent(rootId, parentId), new ExecContextData.ExecContextCreationInfo("Started ECs page, a child"));
        assertTrue(result.getErrorMessagesAsList().isEmpty(), "creating a child must not error, errors: " + result.getErrorMessagesAsStr());
        assertNotNull(result.execContext);
        return result.execContext;
    }

    @Test
    public void test_childAndGrandchildAreListedWithTheirParents_rootWithout() {
        step_0_0_produce_tasks_and_start();
        final ExecContextImpl root = getExecContextForTest();
        final ExecContextImpl child = startChild(root.id, root.id);
        final ExecContextImpl grandchild = startChild(root.id, child.id);

        final SourceCodeData.SourceCodesWithExecContextsResult whileStarted = startedAndStopped();

        final ExecContextsListItem listedChild = find(whileStarted, getSourceCode().getId(), child.id);
        assertNotNull(listedChild, "the child must be listed");
        assertNotNull(find(whileStarted, getSourceCode().getId(), grandchild.id), "the grandchild must be listed");
        assertNotNull(find(whileStarted, getSourceCode().getId(), root.id), "the root must be listed");

        assertFalse(whileStarted.parents.containsKey(root.id), "a root has no parent");
        assertEquals(new SourceCodeData.ParentExecContext(root.id, root.id, EnumsApi.ExecContextState.STARTED.code, "STARTED",
                getSourceCode().getId(), getSourceCode().getUid()), whileStarted.parents.get(child.id));
        // the grandchild's parent is the child - the state the page shows for the child's own row
        assertEquals(new SourceCodeData.ParentExecContext(child.id, root.id, listedChild.state, listedChild.getExecState(),
                getSourceCode().getId(), getSourceCode().getUid()), whileStarted.parents.get(grandchild.id));

        // a stop of the root passes down the tree, and the parents show it
        execContextTopLevelService.execContextTargetState(root.id, EnumsApi.ExecContextState.STOPPED, root.companyId);

        final SourceCodeData.SourceCodesWithExecContextsResult whileStopped = startedAndStopped();
        assertEquals("STOPPED", whileStopped.parents.get(child.id).execState());
        assertEquals("STOPPED", whileStopped.parents.get(grandchild.id).execState());
        assertFalse(whileStopped.parents.containsKey(root.id), "a root has no parent");

        // with 'include stopped' off nothing of the tree is listed, so it has no parents either
        final SourceCodeData.SourceCodesWithExecContextsResult onlyStarted = started();
        assertNull(find(onlyStarted, getSourceCode().getId(), child.id));
        assertFalse(onlyStarted.parents.containsKey(child.id), "a parent is sent only for a listed ExecContext");
        assertFalse(onlyStarted.parents.containsKey(grandchild.id), "a parent is sent only for a listed ExecContext");
    }

    @Test
    public void test_noStatesRequested_nothingListed() {
        final SourceCodeData.SourceCodesWithExecContextsResult result =
                sourceCodeTxService.getSourceCodesWithExecContexts(List.of(), userContext());

        assertTrue(result.items.isEmpty());
        assertTrue(result.parents.isEmpty());
        assertNotNull(result.assetMode);
    }
}
