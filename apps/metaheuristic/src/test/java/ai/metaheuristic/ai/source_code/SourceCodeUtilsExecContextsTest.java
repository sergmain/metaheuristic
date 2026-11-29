/*
 * Metaheuristic, Copyright (C) 2017-2025, Innovation platforms, LLC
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

import ai.metaheuristic.ai.dispatcher.beans.SourceCodeImpl;
import ai.metaheuristic.ai.dispatcher.data.SourceCodeData;
import ai.metaheuristic.api.data.exec_context.ExecContextsListItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static ai.metaheuristic.ai.dispatcher.source_code.SourceCodeUtils.groupListItemsBySourceCodeId;
import static ai.metaheuristic.ai.dispatcher.source_code.SourceCodeUtils.pairSourceCodesWithExecContexts;
import static ai.metaheuristic.ai.dispatcher.source_code.SourceCodeUtils.startedExecContextsPageStates;
import static ai.metaheuristic.api.EnumsApi.ExecContextState.STARTED;
import static ai.metaheuristic.api.EnumsApi.ExecContextState.STOPPED;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The pure part of the 'Started ECs' page - grouping ExecContext rows by SourceCode and pairing them with SourceCodes
 */
@Execution(ExecutionMode.CONCURRENT)
public class SourceCodeUtilsExecContextsTest {

    // the shape of a row of ExecContextRepository.findAllListItemsWithSourceCodeIdByExecStates():
    // sourceCodeId, id, createdOn, valid, completedOn, state
    private static Object[] row(Long sourceCodeId, Long id, long createdOn, boolean valid, Long completedOn, int state) {
        return new Object[]{sourceCodeId, id, createdOn, valid, completedOn, state};
    }

    private static SourceCodeImpl sc(long id) {
        SourceCodeImpl sc = new SourceCodeImpl();
        sc.id = id;
        sc.uid = "sc-" + id;
        return sc;
    }

    private static ExecContextsListItem item(long id) {
        return new ExecContextsListItem(id, 0L, true, null, 3);
    }

    @Test
    public void test_groupListItemsBySourceCodeId_groupsAndKeepsOrderOfRows() {
        List<Object[]> rows = List.of(
                row(10L, 103L, 3000L, true, null, 3),
                row(20L, 201L, 2500L, false, null, 3),
                row(10L, 101L, 1000L, true, 1500L, 3)
        );

        Map<Long, List<ExecContextsListItem>> map = groupListItemsBySourceCodeId(rows);

        assertEquals(List.of(10L, 20L), new ArrayList<>(map.keySet()));
        assertEquals(List.of(103L, 101L), map.get(10L).stream().map(o -> o.id).toList());
        assertEquals(List.of(201L), map.get(20L).stream().map(o -> o.id).toList());
    }

    @Test
    public void test_groupListItemsBySourceCodeId_mapsEveryColumn() {
        List<Object[]> rows = new ArrayList<>();
        rows.add(row(10L, 101L, 1000L, true, 1500L, 3));
        rows.add(row(10L, 102L, 2000L, false, null, 3));

        List<ExecContextsListItem> items = groupListItemsBySourceCodeId(rows).get(10L);

        ExecContextsListItem first = items.get(0);
        assertEquals(101L, first.id);
        assertEquals(1000L, first.createdOn);
        assertTrue(first.valid);
        assertEquals(1500L, first.completedOn);
        assertEquals(3, first.state);
        assertEquals("STARTED", first.getExecState());

        ExecContextsListItem second = items.get(1);
        assertEquals(102L, second.id);
        assertFalse(second.valid);
        assertNull(second.completedOn);
    }

    @Test
    public void test_groupListItemsBySourceCodeId_acceptsOtherNumberTypes() {
        // a JDBC driver/dialect may hand back Integer/BigInteger instead of Long - only the value matters
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{10, 101, 1000, true, 1500, 3L});

        ExecContextsListItem item = groupListItemsBySourceCodeId(rows).get(10L).get(0);

        assertEquals(101L, item.id);
        assertEquals(1000L, item.createdOn);
        assertEquals(1500L, item.completedOn);
        assertEquals(3, item.state);
    }

    @Test
    public void test_groupListItemsBySourceCodeId_skipsRowWithoutSourceCodeId() {
        List<Object[]> rows = new ArrayList<>();
        rows.add(row(null, 999L, 1000L, true, null, 3));
        rows.add(row(10L, 101L, 1000L, true, null, 3));

        Map<Long, List<ExecContextsListItem>> map = groupListItemsBySourceCodeId(rows);

        assertEquals(Set.of(10L), map.keySet());
        assertEquals(1, map.get(10L).size());
    }

    @Test
    public void test_groupListItemsBySourceCodeId_empty() {
        assertTrue(groupListItemsBySourceCodeId(List.of()).isEmpty());
    }

    @Test
    public void test_pairSourceCodesWithExecContexts_keepsOrderOfSourceCodesAndSkipsOnesWithoutExecContexts() {
        Map<Long, SourceCodeImpl> sourceCodes = Map.of(30L, sc(30), 20L, sc(20), 10L, sc(10));
        Map<Long, List<ExecContextsListItem>> execContexts = new LinkedHashMap<>();
        execContexts.put(10L, List.of(item(101), item(102)));
        execContexts.put(30L, List.of(item(301)));

        List<SourceCodeData.SourceCodeWithExecContexts> result = pairSourceCodesWithExecContexts(
                List.of(30L, 20L, 10L), execContexts, sourceCodes::get, o -> true);

        assertEquals(List.of(30L, 10L), result.stream().map(o -> o.sourceCode.getId()).toList());
        assertEquals(List.of(301L), result.get(0).execContexts.stream().map(o -> o.id).toList());
        assertEquals(List.of(101L, 102L), result.get(1).execContexts.stream().map(o -> o.id).toList());
    }

    @Test
    public void test_pairSourceCodesWithExecContexts_skipsNotListedSourceCode() {
        Map<Long, SourceCodeImpl> sourceCodes = Map.of(20L, sc(20), 10L, sc(10));
        Map<Long, List<ExecContextsListItem>> execContexts = Map.of(10L, List.of(item(101)), 20L, List.of(item(201)));

        // 20 plays an archived SourceCode
        List<SourceCodeData.SourceCodeWithExecContexts> result = pairSourceCodesWithExecContexts(
                List.of(20L, 10L), execContexts, sourceCodes::get, o -> o.getId()!=20L);

        assertEquals(List.of(10L), result.stream().map(o -> o.sourceCode.getId()).toList());
    }

    @Test
    public void test_pairSourceCodesWithExecContexts_skipsSourceCodeWhichDoesNotExistAnymore() {
        Map<Long, SourceCodeImpl> sourceCodes = Map.of(10L, sc(10));
        Map<Long, List<ExecContextsListItem>> execContexts = Map.of(10L, List.of(item(101)), 20L, List.of(item(201)));

        List<SourceCodeData.SourceCodeWithExecContexts> result = pairSourceCodesWithExecContexts(
                List.of(20L, 10L), execContexts, sourceCodes::get, o -> true);

        assertEquals(List.of(10L), result.stream().map(o -> o.sourceCode.getId()).toList());
    }

    @Test
    public void test_pairSourceCodesWithExecContexts_ignoresExecContextsOfAnotherCompany() {
        // ExecContexts are read for all companies, the list of SourceCodes is the company's own -
        // an ExecContext of a SourceCode outside that list never reaches the page
        Map<Long, SourceCodeImpl> sourceCodes = Map.of(10L, sc(10), 99L, sc(99));
        Map<Long, List<ExecContextsListItem>> execContexts = Map.of(10L, List.of(item(101)), 99L, List.of(item(991)));

        List<SourceCodeData.SourceCodeWithExecContexts> result = pairSourceCodesWithExecContexts(
                List.of(10L), execContexts, sourceCodes::get, o -> true);

        assertEquals(List.of(10L), result.stream().map(o -> o.sourceCode.getId()).toList());
    }

    @Test
    public void test_pairSourceCodesWithExecContexts_skipsEmptyGroup() {
        Map<Long, SourceCodeImpl> sourceCodes = Map.of(10L, sc(10));
        Map<Long, List<ExecContextsListItem>> execContexts = Map.of(10L, List.of());

        assertTrue(pairSourceCodesWithExecContexts(List.of(10L), execContexts, sourceCodes::get, o -> true).isEmpty());
    }

    @Test
    public void test_startedExecContextsPageStates_onlyStartedByDefault() {
        assertEquals(List.of(STARTED), startedExecContextsPageStates(false));
    }

    @Test
    public void test_startedExecContextsPageStates_startedAndStoppedWithIncludeStopped() {
        assertEquals(List.of(STARTED, STOPPED), startedExecContextsPageStates(true));
    }

    @Test
    public void test_pairSourceCodesWithExecContexts_noExecContexts() {
        Map<Long, SourceCodeImpl> sourceCodes = Map.of(10L, sc(10));

        assertTrue(pairSourceCodesWithExecContexts(List.of(10L), Map.of(), sourceCodes::get, o -> true).isEmpty());
    }
}
